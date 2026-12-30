import java.util.Properties
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
val signingFile = rootProject.file("signing/signing.properties")
android {
    namespace = "de.hoerspielmerker"
    compileSdk = 36
    defaultConfig {
        applicationId = "de.hoerspielmerker"
        minSdk = 26
        // Ab 31 erzwingt Android einen Rahmen um eigene Benachrichtigungen; mit 30 füllt unsere die ganze Karte.
        targetSdk = 30
        versionCode = 21
        versionName = "1.20"
    }
    signingConfigs {
        if (signingFile.exists()) create("release") {
            val p = Properties().apply { signingFile.inputStream().use { load(it) } }
            storeFile = rootProject.file("signing/release.p12")
            storePassword = p.getProperty("password")
            keyAlias = "merker"
            keyPassword = p.getProperty("password")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
    }
    // Gilt nur für den Play Store; die App wird direkt installiert.
    lint { disable += "ExpiredTargetSdkVersion" }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    testOptions { unitTests { isIncludeAndroidResources = true; all { it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2") } } }
}
kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.09.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("io.coil-kt:coil-compose:2.7.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation(platform("androidx.compose:compose-bom:2025.09.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
