pluginManagement {
    repositories {
        google()
        // Зеркало Maven Central у Google: сам склад отвечает общим машинам GitHub «слишком много запросов».
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Зеркало Maven Central у Google: сам склад отвечает общим машинам GitHub «слишком много запросов».
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}

rootProject.name = "Cheki"
include(":app")
