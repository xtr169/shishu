plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    `java-library`
}
kotlin { jvmToolchain(17) }
dependencies {
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    api("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("org.xerial:sqlite-jdbc:3.46.1.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
tasks.test {
    maxHeapSize = "512m"
    val testTemp = layout.buildDirectory.dir("tmp/tests").get().asFile
    doFirst { testTemp.mkdirs() }
    systemProperty("java.io.tmpdir", testTemp.absolutePath)
}
tasks.register<JavaExec>("liveSmoke") {
    description = "Opt-in two-request protocol smoke; credentials only read from environment"
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("cn.shishu.core.LiveSmoke")
    maxHeapSize = "256m"
}

tasks.register<JavaExec>("performanceFixture") {
    description = "Create a clearly marked synthetic archive for opt-in native scroll testing"
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("cn.shishu.core.PerformanceFixture")
    maxHeapSize = "512m"
    systemProperty("java.awt.headless", "true")
}

tasks.register<JavaExec>("longReaderFixture") {
    description = "Render synthetic pages with the production reader for the offline DOM probe"
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("cn.shishu.core.LongReaderFixture")
    args(layout.buildDirectory.dir("tmp/long-reader-fixture").get().asFile.absolutePath)
    maxHeapSize = "256m"
}

tasks.register("renderStabilityClasspath") {
    description = "Prepare the offline synthetic viewport probe (no Android package)"
    dependsOn(tasks.testClasses)
    val classpath = sourceSets.test.get().runtimeClasspath
    val output = layout.buildDirectory.file("tmp/render-stability-classpath.txt")
    inputs.files(classpath); outputs.file(output)
    doLast { output.get().asFile.writeText(classpath.asPath) }
}

tasks.register<Jar>("startupProbeJar") {
    description = "Package only synthetic startup probe classes for controlled R8/JVM regression"
    dependsOn(tasks.testClasses)
    archiveClassifier.set("startup-probe")
    from(sourceSets.test.get().output) { include("cn/shishu/core/StartupProbe*.class") }
    doLast {
        layout.buildDirectory.file("startup-runtime-classpath.txt").get().asFile.writeText(
            sourceSets.main.get().runtimeClasspath.files.filter { it.isFile }.joinToString("\n") { it.absolutePath }
        )
    }
}
