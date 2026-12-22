import java.text.SimpleDateFormat
import java.util.Date

plugins {
    id("com.android.application")
}

val buildTime = System.currentTimeMillis()
val versionCodeValue = (buildTime / 1000L).toInt()
val versionNameValue = "1.0." + SimpleDateFormat("MMdd.HHmmss").format(Date(buildTime))

android {
    namespace = "com.floatmon.monitor"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.floatmon.monitor"
        minSdk = 26
        targetSdk = 35
        versionCode = versionCodeValue
        versionName = versionNameValue
        resourceConfigurations += listOf("zh", "en")
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(fileTree("libs") { include("*.aar", "*.jar") })
}
