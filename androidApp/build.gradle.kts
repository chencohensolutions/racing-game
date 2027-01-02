plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.racinggame.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.racinggame.app"
        minSdk = 26
        targetSdk = 36
        // A merge into the release branch is released as this version, or as the one after the latest release when that is higher.
        // The code is major * 1000 + minor.
        versionName = providers.gradleProperty("versionName").getOrElse("0.37")
        versionCode = versionName!!.split(".").let { (major, minor) -> major.toInt() * 1000 + minor.toInt() }
        // Phones. Add x86_64 with -PwithEmulator to run on an emulator.
        ndk {
            abiFilters += "arm64-v8a"
            if (providers.gradleProperty("withEmulator").isPresent) abiFilters += "x86_64"
        }
    }

    // The GitHub release workflow names the owner's key here. Everywhere else it is ~/.android/debug.keystore.
    providers.environmentVariable("RACING_KEYSTORE").orNull?.let { signingConfigs.getByName("debug").storeFile = file(it) }

    // The upload key for Google Play. Play signs the game that players get with its own key.
    val uploadKey = providers.environmentVariable("PLAY_UPLOAD_KEYSTORE").orNull?.let { path ->
        signingConfigs.create("upload") {
            storeFile = file(path)
            storePassword = providers.environmentVariable("PLAY_UPLOAD_PASSWORD").get()
            keyAlias = "upload"
            keyPassword = storePassword
        }
    }

    // The same game from two places. Play's has its own id, so both fit on one phone. They can race each other.
    flavorDimensions += "store"
    productFlavors {
        create("github") {
            dimension = "store"
            isDefault = true
        }
        create("play") {
            dimension = "store"
            applicationId = "com.scootovergames.racing"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // GitHub's version is signed with the debug key, like the game on the phones. Without the upload key, so is Play's.
            productFlavors.getByName("github").signingConfig = signingConfigs.getByName("debug")
            productFlavors.getByName("play").signingConfig = uploadKey ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures { compose = true }

    // Models, sky and materials live at the top of the repository, for both phones.
    sourceSets.getByName("main").assets.directories.add("../assets")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources { noCompress += listOf("glb", "ktx", "filamat") }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.filament.android)
    implementation(libs.filament.gltfio)
    implementation(libs.filament.utils)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.activity.compose)
    implementation(libs.play.services.nearby)
    "playImplementation"(libs.play.billing)
}
