plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.translatetonotes"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.translatetonotes"
        minSdk = 24
        targetSdk = 35

        // CI передаёт эти значения через -PversionName / -PversionCode.
        // Локально используем валидные значения по умолчанию.
        val requestedVersionName = (project.findProperty("versionName") as? String)?.trim()
        versionName = if (!requestedVersionName.isNullOrEmpty()) requestedVersionName else "1.0"

        val requestedVersionCode = (project.findProperty("versionCode") as? String)?.trim()?.toIntOrNull()
        versionCode = if (requestedVersionCode != null && requestedVersionCode > 0) requestedVersionCode else 1
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}
