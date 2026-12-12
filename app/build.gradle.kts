import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}
android {
    namespace = "cn.shishu.study"
    compileSdk = 34
    buildToolsVersion = "34.0.0"
    defaultConfig {
        applicationId = "cn.shishu.study"
        minSdk = 26
        targetSdk = 34
        versionCode = 10
        versionName = "0.7.0"
    }
    buildTypes {
        create("optimized") {
            initWith(getByName("release"))
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            matchingFallbacks += "release"
        }
    }
    buildFeatures { compose = true }
    testOptions.unitTests.isReturnDefaultValues = true
    testOptions.unitTests.all {
        val temp = layout.buildDirectory.dir("tmp/reader-tests").get().asFile
        it.doFirst { temp.mkdirs() }
        it.systemProperty("java.io.tmpdir", temp.absolutePath)
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions { jvmTarget = "1.8" }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    signingConfigs.getByName("debug") { storeFile = rootProject.file(".toolchain/debug.keystore") }
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
val verifyAndroidLibraryModel = tasks.register("verifyAndroidLibraryModel") {
    doLast {
        val platform = android.bootClasspath.first { it.name == "android.jar" }
        ZipFile(platform).use { sdk ->
            check(sdk.getEntry("java/lang/ClassValue.class") != null) { "SDK34 Java model is incomplete; see docs/BUILD.md" }
            check(sdk.getEntry("android/app/ActivityThread.class") == null) { "Use official public SDK stubs, not a runtime framework JAR" }
        }
    }
}
tasks.named("preBuild").configure { dependsOn(verifyAndroidLibraryModel) }
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.xerial:sqlite-jdbc:3.46.1.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    implementation(project(":core"))
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("io.coil-kt:coil-compose:2.6.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
