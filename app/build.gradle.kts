import java.util.Properties

buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
        // Keep vulnerable transitive build tools off the plugin classpath.
        constraints {
            classpath("com.google.guava:guava:33.8.0-jre")
            classpath("org.apache.commons:commons-lang3:3.20.0")
            classpath("org.bitbucket.b_c:jose4j:0.9.7")
            classpath("org.bouncycastle:bcpkix-jdk18on:1.87")
            classpath("org.bouncycastle:bcprov-jdk18on:1.87")
            classpath("org.bouncycastle:bcutil-jdk18on:1.87")
            classpath("org.jdom:jdom2:2.0.6.1")
        }
    }
}

plugins {
    id("com.android.application") version "9.1.1"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
}

// Keep generated DEX files out of the OneDrive-synced project folder.
providers.environmentVariable("LOCALAPPDATA").orNull?.let { local ->
    layout.buildDirectory.set(file("$local/Android/OrbitBuild/app"))
}

val localFirebaseHome = providers.environmentVariable("LOCALAPPDATA").orNull + "/Android/Kloot"
android {
    sourceSets.getByName("main").java.srcDir("../shared/src/main/java")
    namespace = "dev.bavon.orbit"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.bavon.orbit"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
    buildFeatures { compose = true; resValues = true }
    // Machine-local Firebase registration. Required for message delivery.
    val registration = file("$localFirebaseHome/firebase.properties")
    if (registration.isFile) {
        val cfg = Properties().apply { registration.inputStream().use { load(it) } }
        defaultConfig {
            for (key in listOf("google_app_id", "google_api_key", "project_id", "gcm_defaultSenderId")) {
                resValue("string", key, requireNotNull(cfg.getProperty(key)))
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}


dependencies {
    implementation("com.google.guava:guava:33.8.0-android")
    implementation(platform("com.google.firebase:firebase-bom:33.16.0"))
    implementation("com.google.firebase:firebase-messaging")
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.wear.compose:compose-material:1.4.1")
    implementation("androidx.compose.ui:ui:1.7.8")
}
