plugins {
    id("com.android.application")
}

val releaseKeystorePath = System.getenv("PARTITA_KEYSTORE_PATH") ?: ""
val releaseKeystorePass = System.getenv("PARTITA_KEYSTORE_PASS") ?: ""
val releaseKeyAlias = System.getenv("PARTITA_KEY_ALIAS") ?: ""
val releaseKeyPass = System.getenv("PARTITA_KEY_PASS") ?: ""
val hasReleaseSigning = releaseKeystorePath.isNotEmpty()
    && releaseKeystorePass.isNotEmpty()
    && releaseKeyAlias.isNotEmpty()
    && releaseKeyPass.isNotEmpty()
    && file(releaseKeystorePath).exists()

val allowUnsignedRelease = project.findProperty("allowUnsignedRelease")?.toString() == "true"

gradle.taskGraph.whenReady {
    val buildingRelease = allTasks.any { it.project == project && it.name.contains("Release", ignoreCase = true) }
    if (buildingRelease && !hasReleaseSigning && !allowUnsignedRelease) {
        throw GradleException(
            "Missing release signing credentials (PARTITA_KEYSTORE_PATH/PASS, PARTITA_KEY_ALIAS/PASS). " +
                "Set them or pass -PallowUnsignedRelease=true for an unsigned local test build."
        )
    }
}

android {
    namespace = "com.partita.phone"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.partita.phone"
        minSdk = 26
        targetSdk = 35
        versionCode = 28
        versionName = "0.5.0"
        ndk {
            if (project.findProperty("partita.allAbis")?.toString() != "true") {
                abiFilters += listOf("arm64-v8a")
            }
        }
    }

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseKeystorePath)
                storePassword = releaseKeystorePass
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("androidx.activity:activity:1.10.1")
    implementation("androidx.core:core:1.15.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
}
