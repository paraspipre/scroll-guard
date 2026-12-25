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
        versionCode = 14
        versionName = "2.7"
        // Real phones only. Keeps the APK much smaller for sharing.
        ndk {
            abiFilters += "arm64-v8a"
            if (project.hasProperty("emulator")) abiFilters += "x86_64"
        }
    }

    // The same file the app reads from GitHub also ships inside it.
    sourceSets["main"].assets.srcDir("../remote")

    testOptions { unitTests.isIncludeAndroidResources = true }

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
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // 0.17+ needs Kotlin 2.3 or newer. 0.16.1 works with Kotlin 2.2.
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.16.1")
    // Runs the picture check for adult content.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")

    // Finds text and things in photos, on the phone.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:image-labeling:17.0.9")
    // Listens for the wake phrase, on the phone.
    implementation("com.alphacephei:vosk-android:0.3.47@aar")
    implementation("net.java.dev.jna:jna:5.13.0@aar")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
}
