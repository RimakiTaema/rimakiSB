pluginManagement {
    repositories {
        gradlePluginPortal()
        maven { url = uri("https://maven.fabricmc.net/") }
    }
    plugins {
        id("net.fabricmc.fabric-loom") version "1.17.17"
    }
}

rootProject.name = "RimakiSoundBoard"