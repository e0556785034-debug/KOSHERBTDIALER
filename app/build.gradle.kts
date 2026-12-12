plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.kosher.btdialer"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.kosher.btdialer"
        minSdk = 23          // רוב מערכות המולטימדיה ברכב / נגנים: אנדרואיד 6 ומעלה
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // לחתימת release – הגדר signingConfig משלך
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    // גישה ל־API הפנימי של בלוטות' (HFP Client) באנדרואיד 9+
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:4.3")
}
