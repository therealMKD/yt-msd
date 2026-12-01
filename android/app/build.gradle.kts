// The phone's window. It is thin by design: everything it says to a PC is in `:protocol`, and the checks
// that prove the exchange are run there. What is proved here is that the window drives it.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

// --- BUILD PERFORMANCE: redirect build output outside OneDrive ---
// The project tree is under OneDrive. OneDrive locks files, adds I/O latency, and
// corrupts file-system notifications for everything in `build/`. Redirecting the
// build directory to %LOCALAPPDATA% keeps intermediates, generated sources, Kotlin
// incremental state, and APK output out of OneDrive's reach. This is what makes
// incremental compilation, the build cache, and parallel execution safe.
// If %LOCALAPPDATA% changes, update here and in :protocol and :harness.
val buildRoot = File(System.getenv("LOCALAPPDATA")
    ?: error("LOCALAPPDATA not set — cannot redirect build output out of OneDrive"))
    .resolve("yt-msd-build/app")
layout.buildDirectory.set(buildRoot)

// --- DEVELOPMENT BUILD NUMBER ---
// The version is 3.5.<build>, where <build> is a zero-padded counter that rises by exactly 1 on every
// build. The counter lives outside OneDrive (beside the redirected build output, in `yt-msd-build/`, the
// parent of `app/`) so the build can read and rewrite it without OneDrive locking it. The configuration
// phase only reads it - configuration runs several times per invocation, so a write here would jump the
// number by more than 1. The single write is the `bumpBuildNumber` task below, registered to run once at
// the end of the build. The name a person reads on the Settings page is this name.
val buildNumberFile = buildRoot.parentFile.resolve("build_number.txt")
val buildNumber = if (buildNumberFile.exists()) {
    (buildNumberFile.readText().trim().toIntOrNull() ?: 1)
} else {
    1
}
val devVersionName = "3.5.%03d".format(buildNumber)

// The one place the counter is advanced. It is a task (which runs once, in the execution phase, not the
// multi-run configuration phase) and is wired to run after the debug APK is assembled, so every build of
// the debug APK leaves the file one past the number that build baked in.
tasks.register("bumpBuildNumber") {
    notCompatibleWithConfigurationCache("advances the build counter; must run every build")
    doLast {
        buildNumberFile.parentFile.mkdirs()
        buildNumberFile.writeText((buildNumber + 1).toString())
    }
}
// The Android plugin creates `assembleDebug` late, after this script is evaluated, so the wiring is
// done in afterEvaluate, by which time the task exists. The bump runs after each debug assembly.
afterEvaluate {
    tasks.named("assembleDebug") { finalizedBy("bumpBuildNumber") }
}

// The acceptance contract is the recording the desktop suite already keeps. Its path is a property so a
// machine that keeps the suite elsewhere can point at it without editing a build file.
val phoneSessionFixture: String =
    (findProperty("ytmsd.fixture") as String?)
        ?: rootProject.projectDir.parentFile
            .resolve("GUI Source Code/GUI Test Suite/fixtures/protocol/phone_session.json")
            .absolutePath

android {
    namespace = "dev.ytmsd.phone"
    // API 36, with build-tools 36.0.0 installed: the API level this toolchain compiles end to end - AGP 8.13
    // compiles it, and Robolectric 4.15.1, which runs the app's own checks on this desktop's JVM, ships an
    // Android 16 (`sdk 36`) image, which is what a `compileSdk = 36` unit check needs to exist in.
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.ytmsd.phone"
        // The lowest Android this app is written for. 26 is where the Java time and file APIs the protocol
        // layer uses exist on a phone, so no compatibility shim is needed between the two copies of it.
        minSdk = 26
        targetSdk = 36
        versionCode = 3
        versionName = devVersionName
        // The header shows the version a person is reading, so the build's `3.5.<build>` name is handed
        // to the code as a field; BuildConfig is generated for the app (see buildFeatures below).
        buildConfigField("String", "DEV_VERSION", "\"$devVersionName\"")
    }

    // AGP 8 stopped generating BuildConfig by default. The header needs the version string the build
    // computed, so the generated file is switched on here.
    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        // Media3 marks its player plumbing - `Renderer`, `DefaultRenderersFactory`, `DefaultAudioSink` and
        // the rest - `@UnstableApi`, and this app opts in to it with Kotlin's `@OptIn(UnstableApi::class)` on
        // the two classes that touch that plumbing. The Kotlin compiler accepts that, and the build compiles;
        // AGP's lint does not read a `@RequiresOptIn` marker defined in Java when it is opted in from Kotlin,
        // and reports every use of an opted-in declaration as unopted-in - one error per call, over the whole
        // file. This turns that one check off. It is not a way of ignoring a real problem: lint's own advice
        // in the message is `@OptIn(markerClass = UnstableApi.class)`, which is what the code already says.
        disable += "UnsafeOptInUsageError"
    }



    testOptions {
        unitTests {
            // Robolectric needs the app's own resources, and it runs the app's classes on this desktop's
            // JVM - no emulator, no phone.
            isIncludeAndroidResources = true
            // The recorded Python session and the chain it names, in the system properties the `:protocol`
            // test fixtures read them from - the same acceptance contract, on the phone's own side.
            all { test ->
                test.systemProperty("ytmsd.fixture", phoneSessionFixture)
                test.systemProperty("ytmsd.chain", findProperty("ytmsd.chain")?.toString() ?: "7301")
                // The checks run in several JVMs at once. A Robolectric fork costs a few seconds to warm,
                // and a hundred checks in one serial JVM is a suite that takes minutes; in forks it is a
                // fraction of that. Forks cannot collide: the scripted hosts bind port 0, the fixtures
                // live in temp directories, and no check reads another check's state.
                test.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 8).coerceIn(1, 4)
                test.maxHeapSize = "1280m"
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":protocol"))
    implementation(libs.kotlinx.serialization.json)
    // The view model asks for an index, a file, and a scan, all off the main thread.
    implementation(libs.kotlinx.coroutines.core)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.common)
    implementation(libs.media3.ui)

    // The YouTube extractor engine: the volatile InnerTube request shape is a replaceable script
    // (`assets/extractor.js`), run by this interpreter engine, so a key rotation is an `adb push`.
    implementation(libs.quickjs)

    testImplementation(libs.junit)
    // The extractor engine on the check's classpath: the whole search-and-resolve pipeline runs offline
    // against a named bridge, the same seam a check names a scripted host and a fixed clock. Robolectric
    // runs these checks on this desktop's JVM, so it needs the JVM flavor of quickjs-kt (desktop native),
    // not the android AAR whose .so a host JVM cannot load.
    testImplementation(libs.quickjs.jvm)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.core)
    // The recorded Python session, the scripted host and the fixture files, from `:protocol`.
    testImplementation(testFixtures(project(":protocol")))
}

// Robolectric runs the app's own checks on this desktop's JVM, so the unit-test classpath must carry the
// JVM flavor of quickjs-kt (added above as `libs.quickjs.jvm`) and NOT the android AAR - whose per-ABI .so
// a host JVM cannot load. Drop the android flavor from every unit-test classpath; the app build (the
// non-unit classpaths) keeps it.
configurations.configureEach {
    if (name.contains("UnitTest")) exclude(group = "io.github.dokar3", module = "quickjs-kt-android")
}

description = "The yt-msd phone client: scan, pair, list, pull, play - on top of :protocol"
