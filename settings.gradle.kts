pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "tubehaus-app"
include(":android", ":desktop")
if (System.getProperty("os.name").startsWith("Mac") && file("ios/build.gradle.kts").exists()) include(":ios")
