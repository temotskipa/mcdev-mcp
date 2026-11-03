import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `kotlin-dsl`
}

// Build logic runs inside the Gradle daemon, on whichever JDK launched it. Left
// alone, Java targets that JDK while Kotlin falls back to the newest target it
// knows, so the two disagree on JDKs newer than the bundled Kotlin. Pin both to
// the oldest JVM Gradle 9 runs on.
java {
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_25
    }
}

dependencies {
    implementation("org.gradlex.extra-java-module-info:org.gradlex.extra-java-module-info.gradle.plugin:1.14.2")
}