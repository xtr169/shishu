pluginManagement {
    repositories {
        mavenCentral()
        if (providers.gradleProperty("useMirror").orNull == "true") {
            maven("https://maven.aliyun.com/repository/google")
            maven("https://maven.aliyun.com/repository/gradle-plugin")
        } else { google(); gradlePluginPortal() }
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        if (providers.gradleProperty("useMirror").orNull == "true") {
            maven("https://maven.aliyun.com/repository/google")
        } else google()
    }
}
rootProject.name = "MathStudyApp"
include(":core", ":app")
