import com.android.build.api.artifact.SingleArtifact
import groovy.json.JsonOutput
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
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
        versionCode = 12
        versionName = "0.8.1"
    }
    signingConfigs {
        val preset = getByName("debug")
        create("projectLocal") {
            storeFile = rootProject.file(".toolchain/debug.keystore")
            storePassword = preset.storePassword
            keyAlias = preset.keyAlias
            keyPassword = preset.keyPassword
        }
    }
    buildTypes {
        getByName("debug") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("projectLocal")
        }
        getByName("release") {
            isDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("projectLocal")
        }
        create("optimized") {
            initWith(getByName("release"))
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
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
}

val verifyProjectSigning = tasks.register("verifyProjectSigning") {
    doLast {
        check(JavaVersion.current() == JavaVersion.VERSION_17) { "Pinned delivery toolchain requires JDK 17" }
        check(listOf("store.file", "store.password", "key.alias", "key.password", "store.type").none {
            providers.gradleProperty("android.injected.signing.$it").isPresent
        }) {
            "External signing overrides are not allowed"
        }
        val config = android.signingConfigs.getByName("projectLocal")
        val store = config.storeFile!!
        check(store == rootProject.file(".toolchain/debug.keystore") && store.isFile &&
            !Files.isSymbolicLink(store.toPath()) && !Files.isSymbolicLink(store.parentFile.toPath())) {
            "Missing project signing identity; no fallback is permitted"
        }
        val fingerprint = runCatching {
            val keys = KeyStore.getInstance(store, config.storePassword!!.toCharArray())
            check(keys.isKeyEntry(config.keyAlias))
            MessageDigest.getInstance("SHA-256").digest(keys.getCertificate(config.keyAlias).encoded)
                .joinToString("") { "%02x".format(it) }
        }.getOrNull()
        check(fingerprint == "d195de18bc1483fa98a523269fc7ed56118ec5bda2ee2eba18466911c1b910ae") {
            "Invalid project signing identity; signing refused"
        }
    }
}
tasks.matching { it.name in setOf("validateSigningDebug", "validateSigningRelease", "validateSigningOptimized",
    "packageDebug", "packageRelease", "packageOptimized") }.configureEach { dependsOn(verifyProjectSigning) }

abstract class WriteBuildOrigin : DefaultTask() {
    @get:Input abstract val sourceCommit: Property<String>
    @get:Input abstract val sourceDigest: Property<String>
    @get:Input abstract val variantName: Property<String>
    @get:Input abstract val appId: Property<String>
    @get:Input abstract val code: Property<Int>
    @get:Input abstract val version: Property<String>
    @get:OutputDirectory abstract val assetsDirectory: DirectoryProperty

    @TaskAction fun writeMarker() {
        val file = assetsDirectory.file("shishu-build.json").get().asFile
        file.parentFile.mkdirs()
        file.writeText(JsonOutput.toJson(mapOf("variant" to variantName.get(), "sourceCommit" to sourceCommit.get(),
            "trackedBuildSourceSha256" to sourceDigest.get(), "applicationId" to appId.get(),
            "versionCode" to code.get(), "versionName" to version.get())) + "\n")
    }
}

val sourceIdentity = providers.exec {
    workingDir(rootDir)
    commandLine("python3", "tools/build_origin.py", "source")
}.standardOutput.asText.map { it.trim().split(' ') }
androidComponents.onVariants { variant ->
    if (variant.name in listOf("debug", "release")) {
        val title = variant.name.replaceFirstChar { it.uppercaseChar() }
        val output = variant.outputs.single()
        val origin = tasks.register<WriteBuildOrigin>("write${title}BuildOrigin") {
            sourceCommit.set(sourceIdentity.map { it.first() })
            sourceDigest.set(sourceIdentity.map { it.last() })
            variantName.set(variant.name)
            appId.set(variant.applicationId)
            code.set(output.versionCode)
            version.set(output.versionName)
        }
        variant.sources.assets!!.addGeneratedSourceDirectory(origin, WriteBuildOrigin::assetsDirectory)
        val runtime = configurations.named("${variant.name}RuntimeClasspath")
        val classpathGuard = tasks.register("verify${title}DeliveryClasspath") {
            doLast {
                val modules = runtime.get().incoming.resolutionResult.allComponents.mapNotNull { it.moduleVersion }
                val tooling = modules.any { it.group == "androidx.compose.ui" && it.name in setOf("ui-tooling", "ui-tooling-android") }
                check(tooling == (variant.name == "debug")) { "Wrong Compose tooling for ${variant.name}" }
                check(modules.none { it.name == "mockwebserver" || it.name == "sqlite-jdbc" || it.group == "junit" ||
                    it.group.startsWith("org.junit") || it.group.startsWith("androidx.test") }) { "Test dependency on runtime classpath" }
            }
        }
        tasks.matching { it.name == "package$title" }.configureEach {
            dependsOn(classpathGuard)
        }
        val receipt = tasks.register<Exec>("record${title}BuildReceipt") {
            outputs.upToDateWhen { false }
            inputs.dir(variant.artifacts.get(SingleArtifact.APK))
            inputs.property("sourceIdentity", sourceIdentity)
            outputs.file(layout.buildDirectory.file("outputs/shishu/${variant.name}.json"))
            workingDir(rootDir)
            commandLine("python3", "tools/build_origin.py", "receipt", variant.name)
        }
        tasks.matching { it.name == "assemble$title" }.configureEach { dependsOn(receipt) }
    }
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
    testImplementation(project(path = ":core", configuration = "readerFixtures"))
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
