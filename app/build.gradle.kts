plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "lab"
    compileSdk = 36
    defaultConfig { applicationId = "lab.app"; minSdk = 31; targetSdk = 35; ndk { abiFilters += "x86_64" } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies { implementation("com.google.ai.edge.litertlm:litertlm-android:0.16.1") }
