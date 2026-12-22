plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.sara.assistant"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.sara.assistant"
        minSdk = 26
        targetSdk = 34
        versionCode = 28
        versionName = "1.0.16"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    // Android ka org.json unit tests mein stub hota hai
    testImplementation("org.json:json:20240303")
    // asli SQLite JVM test ke liye (sirf test)
    testImplementation("org.xerial:sqlite-jdbc:3.45.3.0")
}
