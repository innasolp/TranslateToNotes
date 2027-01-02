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

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        managedDevices {
            localDevices {
                create("pixel6api34") {
                    device = "Pixel 6"
                    apiLevel = 34
                    systemImageSource = "aosp-atd"
                }
            }
        }
        unitTests.isReturnDefaultValues = true
    }

    dependencies {
        // Unit-тесты (JVM)
        testImplementation("junit:junit:4.13.2")
        testImplementation("org.json:json:20240303")

        // Инструментальные Android-тесты (устройство / эмулятор)
        androidTestImplementation("androidx.test:core:1.6.1")
        androidTestImplementation("androidx.test:runner:1.6.2")
        androidTestImplementation("androidx.test:rules:1.6.1")
        androidTestImplementation("androidx.test.ext:junit:1.2.1")
        androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
        androidTestImplementation("androidx.test.espresso:espresso-intents:3.6.1")
    }
}
