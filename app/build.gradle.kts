plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "io.github.dadanny1122.ezsee"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "io.github.dadanny1122.ezsee"
        minSdk = 36
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                // 開啟 R8 縮減以縮小 APK（約 11 MB → 2 MB）。保留規則在 src/main/keepRules/rules.keep：不混淆，並保留本 App 所有類別。
                enable = true
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}