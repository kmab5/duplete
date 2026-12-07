import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val iteration = providers.exec {
    workingDir(rootProject.projectDir)
    commandLine("git", "rev-list", "--count", "--first-parent", "HEAD")
}.standardOutput.asText.get().trim().toInt()

val signingDirectory = File(System.getProperty("user.home"), ".duplete")
val credentials = Properties().apply {
    signingDirectory.resolve("signing.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
fun credential(name: String) = providers.environmentVariable(name).orNull ?: credentials.getProperty(name)

android {
    namespace = "com.kmab.duplete"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "com.kmab.duplete"
        minSdk = 30
        targetSdk = 36
        versionCode = iteration
        versionName = "${providers.gradleProperty("duplete.version").get()}-$iteration"
    }
    buildFeatures { compose = true }
    // Tagged releases publish one APK per ABI beside the universal one. Phone handoffs stay a single universal APK.
    if (providers.gradleProperty("duplete.abiSplits").orNull == "true") splits.abi {
        isEnable = true
        reset()
        include("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
        isUniversalApk = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    signingConfigs {
        create("distribution") {
            storeFile = credential("DUPLETE_KEYSTORE")?.let(::File) ?: signingDirectory.resolve("duplete.p12")
            storePassword = credential("DUPLETE_PASSWORD")
            keyAlias = "duplete"
            keyPassword = storePassword
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("distribution")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}
kotlin { jvmToolchain(17) }

// Screen render tests draw the real fonts, icons and themes on the JVM.
android.testOptions.unitTests.isIncludeAndroidResources = true

// Local phone handoff. Keep previously tested versions available in the workspace.
tasks.register("phoneApk") {
    dependsOn("assembleRelease")
    val apk = layout.buildDirectory.file("outputs/apk/release/app-release.apk")
    val destination = rootProject.file("Duplete-v${android.defaultConfig.versionName}.apk")
    inputs.file(apk)
    outputs.file(destination)
    doLast { apk.get().asFile.copyTo(destination, overwrite = true) }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16.1")
    implementation(platform("androidx.compose:compose-bom:2025.10.00"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.4")
    implementation("androidx.media3:media3-exoplayer:1.10.0")
}
