plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val playStore = providers.gradleProperty("playStore").orNull == "true"
if (playStore) {
    layout.buildDirectory.set(layout.projectDirectory.dir("build/play"))
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
        exclude("**/AppUpdates.kt", "**/UpdateActivity.kt", "**/ReleaseClient.kt")
        exclude("**/ReleasePolicyTest.kt")
    }
}

android {
    namespace = "com.studioyebisu.haasandroid"
    compileSdk = if (playStore) 36 else 35

    defaultConfig {
        applicationId = "com.studioyebisu.haasandroid"
        minSdk = 26
        targetSdk = if (playStore) 36 else 35
        versionCode = 36
        versionName = "0.3.6"
        buildConfigField("boolean", "PLAY_STORE", playStore.toString())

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
        if (playStore) {
            getByName("main").java.srcDir("src/play/java")
            getByName("main").assets.srcDir("src/play/assets")
            getByName("release").manifest.srcFile("src/play/AndroidManifest.xml")
            getByName("debug").manifest.srcFile("src/play/AndroidManifest.xml")
        }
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
    if (playStore) implementation("com.android.billingclient:billing:8.3.0")
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("com.google.android.material:material:1.12.0")
}
