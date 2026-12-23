plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ao.sampaio.vpn"
    compileSdk = 36

    defaultConfig {
        applicationId = "ao.sampaio.vpn"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "2.0"
        // Só os processadores de telemóveis: APK bem mais pequeno
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    val key = file("debug.keystore")
    if (key.exists()) {
        signingConfigs.getByName("debug") { storeFile = key }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources.excludes += "META-INF/**" }
}

dependencies {
    implementation(files("libs/libv2ray.aar"))
    implementation("com.github.mwiede:jsch:2.28.9")
    implementation("org.bouncycastle:bcprov-jdk18on:1.80")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
