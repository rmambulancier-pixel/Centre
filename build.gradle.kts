// AGP 9 compile Kotlin lui-même (plus de greffon kotlin.android) ; la version de Kotlin reste fixée ici.
buildscript {
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.2.21") }
}
plugins {
    id("com.android.application") version "9.5.3" apply false
}
