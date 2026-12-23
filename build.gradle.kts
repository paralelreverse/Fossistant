buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        // LiteRT-LM 0.21.0 is compiled for Java 25, which the D8/R8 inside Android Gradle Plugin 8.7.2 can't read.
        // Drop this once the plugin brings a D8 of its own that can (9.0 or later).
        classpath("com.android.tools:r8:9.2.41")
    }
}

plugins {
    id("com.android.application") version "8.7.2" apply false
    id("org.jetbrains.kotlin.android") version "2.1.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.0" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.1.0" apply false
}
