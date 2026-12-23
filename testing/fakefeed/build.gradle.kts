import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "fakefeed"
    compileSdk = 36
    defaultConfig { minSdk = 31; targetSdk = 35; versionCode = 2100000000; versionName = "1" }
    flavorDimensions += "app"
    // The guard looks for these package names, so the stand-ins use them inside the emulator only.
    productFlavors {
        create("instagram") { dimension = "app"; applicationId = "com.instagram.android" }
        create("youtube") { dimension = "app"; applicationId = "com.google.android.youtube" }
        create("browser") { dimension = "app"; applicationId = "com.brave.browser" }
        create("whatsapp") { dimension = "app"; applicationId = "com.whatsapp" }
        create("x") { dimension = "app"; applicationId = "com.twitter.android" }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies { implementation("androidx.recyclerview:recyclerview:1.4.0") }
