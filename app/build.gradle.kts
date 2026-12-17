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
                // 先關掉 R8：開啟時 release 版一點小工具就當掉（debug 版正常）。查出原因、補好保留規則前維持關閉。
                enable = false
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