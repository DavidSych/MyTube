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
        // NewPipeExtractor (the library that fetches YouTube data) is published on JitPack
        maven(url = "https://jitpack.io")
    }
}

rootProject.name = "MyTube"
include(":app")
