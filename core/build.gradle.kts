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

val readerTestKit = tasks.register<Jar>("readerTestKit") {
    archiveClassifier.set("reader-test-kit")
    from(sourceSets.test.get().output) { include("cn/shishu/core/Desktop*.class") }
}
configurations.create("readerFixtures") { isCanBeConsumed = true; isCanBeResolved = false }
artifacts.add("readerFixtures", readerTestKit)

tasks.register<JavaExec>("verifyInlineReader") {
    description = "Exercise the production line and math pipeline with offline desktop fonts"
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("cn.shishu.core.InlineReaderProbe")
    maxHeapSize = "256m"
    systemProperty("java.awt.headless", "true")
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
