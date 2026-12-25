plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
val ciVersionCode = project.findProperty("appVersionCode")?.toString()?.toIntOrNull()
val ciVersionName = project.findProperty("appVersionName")?.toString()?.takeIf { it.isNotBlank() }

android {
    namespace = "com.sara.assistant"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.sara.assistant"
        minSdk = 26
        targetSdk = 34
        versionCode = ciVersionCode ?: 26
        versionName = ciVersionName ?: "1.0.14"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debugConfig")
        }
    }
}
dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
