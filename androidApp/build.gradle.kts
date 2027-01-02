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
        // A push to main is released as this version, or as the one after the latest release when that is higher.
        // The code is major * 1000 + minor.
        versionName = providers.gradleProperty("versionName").getOrElse("0.23")
        versionCode = versionName!!.split(".").let { (major, minor) -> major.toInt() * 1000 + minor.toInt() }
        // Phones. Add x86_64 with -PwithEmulator to run on an emulator.
        ndk {
            abiFilters += "arm64-v8a"
            if (providers.gradleProperty("withEmulator").isPresent) abiFilters += "x86_64"
        }
    }

    // The GitHub release workflow names the owner's key here. Everywhere else it is ~/.android/debug.keystore.
    providers.environmentVariable("RACING_KEYSTORE").orNull?.let { signingConfigs.getByName("debug").storeFile = file(it) }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Signed with the debug key so a fast build can be installed by hand. A store release needs its own key.
            signingConfig = signingConfigs.getByName("debug")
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
}
