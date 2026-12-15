buildscript {
    // Newer than the one the Android plugin brings, as Google's Home SDK needs it. Keep it the same as the one below.
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.0") }
}
plugins {
    id("com.android.application") version "9.0.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.0" apply false
}
