plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
val ciVersionCode = project.findProperty("appVersionCode")?.toString()?.toIntOrNull()
val ciVersionName = project.findProperty("appVersionName")?.toString()?.takeIf { it.isNotBlank() }
val ciReleaseLabel = project.findProperty("appReleaseLabel")?.toString()?.takeIf { it.isNotBlank() }

android {
    namespace = "com.sara.assistant"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.sara.assistant"
        minSdk = 26
        targetSdk = 34
        versionCode = ciVersionCode ?: 42
        versionName = ciVersionName ?: "1.0.23"
        resValue("string", "release_label", ciReleaseLabel ?: "Version 9")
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
        release {
            isMinifyEnabled = false
            val ksPath = System.getenv("ULTRON_KEYSTORE_FILE")?.takeIf { it.isNotBlank() }
            if (ksPath != null && file(ksPath).exists()) {
                signingConfig = signingConfigs.create("release") {
                    storeFile = file(ksPath)
                    storePassword = System.getenv("ULTRON_KEYSTORE_PASSWORD").orEmpty()
                    keyAlias = System.getenv("ULTRON_KEY_ALIAS").orEmpty()
                    keyPassword = System.getenv("ULTRON_KEY_PASSWORD").orEmpty()
                }
            }
        }
    }
}
dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
