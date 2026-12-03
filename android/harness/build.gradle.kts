import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd desktop system (dev.ytmsd.desktop).
//
// The build of the harness that runs the tests a desktop can run.
//
// `java` and not `kotlin-jvm` on purpose: `application` is a `java`-plugin plugin, and the jar task the
// `application` plugin creates is a `java`-plugin task. A `kotlin-jvm` module has no `jar` task of its own
// - it has `jar` as a Kotlin `Libraries` task, and a build script that names `tasks["jar"]` gets the
// Kotlin task, which has no `mainClass` to set.
//
// The Kotlin version and the target come from the same catalog as `:protocol` and `:app` - Kotlin 2.0.21
// compiling for JVM 17 - and no toolchain is declared. A toolchain asks Gradle to find a JDK 17 on a machine
// that has only the JDK 21 `JAVA_HOME` names, and answers "No matching toolchains found" for a module that
// compiles fine when it runs on the JDK the build itself runs on, exactly as `:protocol` does.
// No `repositories` block: `settings.gradle.kts` sets `FAIL_ON_PROJECT_REPOS`, which is the rule that keeps
// a module from resolving a dependency somewhere the desktop has not agreed to. `:protocol` and `:app`
// declare no repositories either; the ones in `settings.gradle.kts` - google() and mavenCentral() - are the
// build's, and mavenCentral() in it is where kotlinx-serialization resolves.
plugins {
    id("java")
    id("application")
    alias(libs.plugins.kotlin.jvm)
}

// --- BUILD PERFORMANCE: redirect build output outside OneDrive ---
// See the note in app/build.gradle.kts.
val buildRoot = File(System.getenv("LOCALAPPDATA")
    ?: error("LOCALAPPDATA not set — cannot redirect build output out of OneDrive"))
    .resolve("yt-msd-build/harness")
layout.buildDirectory.set(buildRoot)

// The sources are in `src/main/kotlin`, the same layout `:protocol` and `:app` use. The harness that was
// lost kept them in the module folder, which asks a build script to point the source set at `.` - and `.`
// is where Gradle writes `build/`, where Kotlin 2.0 writes its incremental-compile `.kotlin/` folder, and
// where this very `build.gradle.kts` sits. Pointed at `.`, the module hands its own build output and its own
// build script to the compiler as source files, which is what the wall of UTF-8 decoding errors naming a
// class file as a source, and the K2 warning "Scripts are not yet supported with K2 in LightTree mode", were
// both answering. A module whose sources are a normal source tree needs no exclusion list to compile itself.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Only for reading the emulator record back - see `JsonObject` in `Emulator.kt`. The harness reads the
    // same JSON the desktop's fixture is written in, so it reads it with the same library `:protocol` uses.
    implementation(libs.kotlinx.serialization.json)
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

application {
    // `mainClass.get()` is Java `ApplicationPlugin`'s property: Kotlin's `mainClass` extension takes no
    // argument on the `java` plugin, so this is the property the `run` task and the manifest read.
    mainClass.set("dev.ytmsd.harness.MainKt")
}

tasks.withType<Jar>().configureEach {
    destinationDirectory = file("out")
}

/**
 * `gradlew :harness:run --args="doctor"` runs a command; `--args="emulator"` starts the AVD.
 *
 * The harness answers on stdout and a caller reads the `RESULT:` line, so the run task is told not to buffer
 * it, and `installDist` is what makes a copy a scheduled task can run with no Gradle in front of it.
 */
tasks.named<JavaExec>("run") {
    standardInput = System.`in`
    jvmArgs("-Dfile.encoding=UTF-8")
}

description = "The harness: the commands a desktop run of the phone client goes through - doctor, avd, " +
    "wire, sync, check, desktop, emulator, phone-scratch, push"

