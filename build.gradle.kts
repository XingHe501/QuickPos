plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.10" apply false
    id("com.google.devtools.ksp") version "2.3.6" apply false
}

check(JavaVersion.current() >= JavaVersion.VERSION_21) {
    "QuickPOS requires JDK 21 or newer. Set JAVA_HOME or choose a JDK 21+ Gradle JDK in Android Studio. Current: ${JavaVersion.current()}"
}
