plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Clé de signature : jamais dans le dépôt. Chemin et mot de passe viennent de l'environnement.
val keystore: String? = System.getenv("CENTRE_KEYSTORE")

android {
    namespace = "fr.centre.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "fr.centre.app"
        minSdk = 31
        targetSdk = 36
        versionCode = 7
        versionName = "0.4.1"
    }
    signingConfigs {
        if (keystore != null) create("centre") {
            storeFile = file(keystore)
            storePassword = System.getenv("CENTRE_KEYSTORE_PASSWORD")
            keyAlias = "centre"
            keyPassword = System.getenv("CENTRE_KEYSTORE_PASSWORD")
        }
    }
    buildTypes {
        release { signingConfig = signingConfigs.findByName("centre") }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Tout chiffre ou nom de dossier publié par une source reste sur le téléphone : pas de métadonnées envoyées.
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    testOptions { unitTests.isIncludeAndroidResources = true; unitTests.all { it.systemProperty("centre.icones", System.getenv("CENTRE_ICONES") ?: ""); it.systemProperty("centre.police", System.getenv("CENTRE_POLICE") ?: "") } }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
}
