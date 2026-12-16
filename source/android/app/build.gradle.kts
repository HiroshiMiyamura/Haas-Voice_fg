plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.studioyebisu.haasandroid"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.studioyebisu.haasandroid"
        minSdk = 26
        targetSdk = 35
        versionCode = 34
        versionName = "0.3.4"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    val hasQa = file("src/qa/AndroidManifest.xml").isFile
    buildTypes {
        if (hasQa) create("qa") {
            initWith(getByName("debug"))
            matchingFallbacks.add("debug")
            versionNameSuffix = "-qa"
        }
        release {
            isMinifyEnabled = false
        }
    }

    sourceSets {
        getByName("main").assets.srcDir(rootProject.file("../notices"))
        getByName("debug").java.srcDir("src/live/java")
        getByName("release").java.srcDir("src/live/java")
        if (hasQa) getByName("qa").assets.srcDir(layout.buildDirectory.dir("voice-fixtures"))
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("com.google.android.material:material:1.12.0")
}
