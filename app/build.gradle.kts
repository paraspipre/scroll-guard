import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.paras.scrollguard"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.paras.scrollguard"
        minSdk = 31
        targetSdk = 35
        versionCode = 5
        versionName = "1.4"
        // Real phones only. Keeps the APK much smaller for sharing.
        ndk { abiFilters += "arm64-v8a" }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // 0.17+ needs Kotlin 2.3 or newer. 0.16.1 works with Kotlin 2.2.
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.16.1")
}
