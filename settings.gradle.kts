pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        mavenCentral()
        // LiveKit Android SDK 的 audioswitch 依赖发布在 JitPack。
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "WeaveChat"
include(":app")
