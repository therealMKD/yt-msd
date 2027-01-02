// The phone's window. It is thin by design: everything it says to a PC is in `:protocol`, and the checks
// that prove the exchange are run there. What is proved here is that the window drives it.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.chaquopy)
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
// The version is 4.1.<build>, where <build> is a zero-padded counter that rises by exactly 1 on every
// build. The counter lives outside OneDrive (beside the redirected build output, in `yt-msd-build/`, the
// parent of `app/`) so the build can read and rewrite it without OneDrive locking it. The configuration
// phase only reads it - configuration runs several times per invocation, so a write here would jump the
// number by more than 1. The single write is the `bumpBuildNumber` task below, registered to run once at
// the end of the build. The name a person reads on the Settings page is this name. The 4.1 in front of it
// is the app's own major.minor: it moved to 4.0 when the app's own id moved to `mkd.ytmsd.phone`, because
// a phone that gets the app under a new id gets a new app, whatever the code inside says, and it moved to
// 4.1 on 28 Dec 2026, for the release line whose signed APK a person sideloads from the releases page.
val buildNumberFile = buildRoot.parentFile.resolve("build_number.txt")
val buildNumber = if (buildNumberFile.exists()) {
    (buildNumberFile.readText().trim().toIntOrNull() ?: 1)
} else {
    1
}
val devVersionName = "4.1.%03d".format(buildNumber)

// --- RELEASE SIGNING ---
// The release APK a person sideloads is signed with this app's own key, and the key is not in the repository:
// a signing key committed to a public tree is a key anybody can publish an upgrade with, and an upgrade is
// the one thing a signature is there to vouch for. The key lives beside the redirected build output, out of
// OneDrive's reach and out of git, and its location and passphrase can be named from the environment
// (`YTMSD_KEYSTORE`, `YTMSD_KEYSTORE_PASSWORD`) so another machine needs no code change - the passphrase is
// otherwise read from the text file kept beside the key, which is where this machine keeps it.
//
// A machine that does not have the key still builds: the release is left unsigned, which says so on the
// archive's own name, rather than failing a build that came to check something else.
val releaseKeystore = System.getenv("YTMSD_KEYSTORE")?.let { File(it) }
    ?: buildRoot.parentFile.resolve("keys").resolve("yt-msd-release.jks")
val releaseKeyPass: String? = System.getenv("YTMSD_KEYSTORE_PASSWORD")
    ?: runCatching { File("${releaseKeystore.path}.txt").readText().trim() }
        .getOrNull()?.takeIf { it.isNotEmpty() }
// The one key inside the store, named at the store's making.
val RELEASE_KEY_ALIAS = "yt-msd"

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
    // The app's name in the phone's terms, and the id it installs under: `mkd.ytmsd.phone`, named under the
    // same prefix the author's winget package is, so the phone, the archive and the source tree all call this
    // app the same thing. `:protocol` keeps its own `dev.ytmsd.protocol`: it is shared with the desktop, and
    // its name is a contract and not a label.
    namespace = "mkd.ytmsd.phone"
    // API 36, with build-tools 36.0.0 installed: the API level this toolchain compiles end to end - AGP 8.13
    // compiles it, and Robolectric 4.15.1, which runs the app's own checks on this desktop's JVM, ships an
    // Android 16 (`sdk 36`) image, which is what a `compileSdk = 36` unit check needs to exist in.
    compileSdk = 36

    defaultConfig {
        applicationId = "mkd.ytmsd.phone"
        // The lowest Android this app is written for. 26 is where the Java time and file APIs the protocol
        // layer uses exist on a phone, so no compatibility shim is needed between the two copies of it.
        minSdk = 26
        targetSdk = 36
        // The number the phone installs by. It is the app's major: it rose to 4 with the 4.0 name, and a
        // move from 4.0 to 4.1 in the name does not move it. It is the same number the debug build carries:
        // the two archives are the same app, and one is not an upgrade of the other.
        versionCode = 4
        versionName = devVersionName
        // Chaquopy's CPython is a native component: name the ABIs to bundle. arm64-v8a for phones, x86_64
        // for the current emulator. (armeabi-v7a / x86 only carry Python 3.11-and-older; 3.8 runs on all.)
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        // The header shows the version a person is reading, so the build's `4.1.<build>` name is handed
        // to the code as a field; BuildConfig is generated for the app (see buildFeatures below).
        buildConfigField("String", "DEV_VERSION", "\"$devVersionName\"")
    }

    // AGP 8 stopped generating BuildConfig by default. The header needs the version string the build
    // computed, so the generated file is switched on here.
    buildFeatures {
        buildConfig = true
    }

    // Made only when this machine has the key: `signingConfigs` entries that point at a file that is not there
    // are a build that cannot be configured at all, and a machine that came to run the checks should be able
    // to run them. See the release signing block above the `android` block.
    if (releaseKeystore.exists() && releaseKeyPass != null) {
        signingConfigs {
            create("release") {
                storeFile = releaseKeystore
                storePassword = releaseKeyPass
                keyAlias = RELEASE_KEY_ALIAS
                keyPassword = releaseKeyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // The archive a person sideloads is signed with this app's own key when this machine holds it.
            // Without the key the release is still assembled, and AGP says `unsigned` on its name.
            signingConfig = signingConfigs.findByName("release")
        }
    }

    // --- 16 KB PAGE ALIGNMENT ---
    // A native library stored uncompressed and page-aligned in the archive is mmapped straight out of it,
    // which is how a phone whose pages are 16 KB loads one. `useLegacyPackaging = false` is the switch that
    // keeps them that way: with it the `.so` entries stay stored and aligned, without it they are deflated
    // into the app's private directory at install, where their alignment is the filesystem's and not the
    // archive's. AGP 8.5.1 and newer write the 16 KB alignment a 16 KB-page device asks for, so this is the
    // rule the toolchain already applies, written down as this app's own so a future default cannot quietly
    // undo it. `zipalign -c -P 16 4` on the built APK is the check that says it held.
    packaging {
        jniLibs {
            useLegacyPackaging = false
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

// The YouTube engine is yt-dlp, run by CPython embedded by Chaquopy. The host interpreter is pinned to the
// 3.12 Chaquopy supports (3.15 on PATH is too new), and Chaquopy requires host and app to name the same
// major and minor version. `pip install yt-dlp` pulls yt-dlp and its wheels
// (pure-Python plus Chaquopy's Android wheels for brotli/pycryptodomex/websockets) into the APK per ABI.
chaquopy {
    defaultConfig {
        buildPython("C:/Users/mason/AppData/Local/Programs/Python/Python312/python.exe")
        version = "3.12"
        pip {
            install("yt-dlp")
        }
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
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.common)
    implementation(libs.media3.ui)
    // The phone's own play bar for the sound - the notification, the lock screen, a headset button, an
    // assistant - and the session the app's foreground service is built on. See PlaybackService.
    implementation(libs.media3.session)

    // Reading the code a desktop's Sync Manager puts on its screen. The camera is the phone's own
    // Camera2; this is only the part that turns a frame's brightness grid into characters (see
    // `QrScanner.kt`).
    implementation(libs.zxing.core)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.core)
    // The recorded Python session, the scripted host and the fixture files, from `:protocol`.
    testImplementation(testFixtures(project(":protocol")))
}

description = "The yt-msd phone client: scan, pair, list, pull, play - on top of :protocol"
