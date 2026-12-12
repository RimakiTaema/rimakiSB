plugins {
    id("net.fabricmc.fabric-loom") version "1.18.2"
    id("java")
}

group = "net.rimaki.rimakisb"
version = "1.0.0"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

repositories {
    mavenCentral()
    maven { url = uri("https://maven.maxhenkel.de/repository/public") }
    maven { url = uri("https://repo.plasmoverse.com/releases") }
    maven { url = uri("https://api.modrinth.com/maven") }
    maven { url = uri("https://jitpack.io") }
    maven { url = uri("https://maven.fabricmc.net/") }
}

dependencies {
    // Minecraft + Fabric (26.2 unobfuscated)
    minecraft("com.mojang:minecraft:26.2")
    implementation("net.fabricmc:fabric-loader:0.19.5")
    // Fabric API fat jar (nested jars) - used for runtime mod metadata; module APIs added below for compile
    implementation("net.fabricmc.fabric-api:fabric-api:0.161.1+26.2")
    // Fabric key mapping API (renamed from key-binding-api-v1 in 26.x)
    compileOnly("net.fabricmc.fabric-api:fabric-key-mapping-api-v1:2.0.5+e2bdee789e")

    // Development-only live reload harness. Never included in the published mod jar.
    localRuntime("maven.modrinth:6CCeZxnF:paAs3M7m")

    // Audio decoding
    // OGG: Minecraft's internal STB Vorbis (net.minecraft.client.sound.OggAudioStream)
    // WAV: javax.sound.sampled (JDK built-in)
    // MP3: small, dependency-free pure Java Layer III decoder.
    implementation("io.github.akivanno:minimp3-java:0.1.0")
    include("io.github.akivanno:minimp3-java:0.1.0")

    // Needed only to unpack official Linux FFmpeg .tar.xz releases.
    implementation("org.tukaani:xz:1.8")
    include("org.tukaani:xz:1.8")

    // Voice chat APIs (compileOnly — soft dependencies)
    compileOnly("de.maxhenkel.voicechat:voicechat-api:2.6.27")
    compileOnly("su.plo.voice.api:client:2.2.0")

    // Mod Menu (optional) - integration is reflection-based, no compile dep needed

    // JSON config
    implementation("com.google.code.gson:gson:2.11.0")

    // Testing
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.10.2")
}

// Bundle runtime dependencies into the mod jar
tasks.withType<Jar> {
    manifest {
        attributes["Main-Class"] = "net.rimaki.rimakisb.RimakiSB"
    }
}

tasks.named<JavaCompile>("compileJava") {
    options.encoding = "UTF-8"
    options.release = 25
    options.compilerArgs.addAll(listOf("-Xlint:unchecked", "-Xlint:deprecation"))
}

tasks.test {
    useJUnitPlatform()
}

// Hotwire developer mode: class/schema changes from builds can be reloaded in-game.
tasks.named<JavaExec>("runClient") {
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(JavaLanguageVersion.of(25))
        vendor.set(JvmVendorSpec.JETBRAINS)
    })
    jvmArgs("-XX:+AllowEnhancedClassRedefinition")
}

// Loom configuration for 26.2 (no mappings / unobfuscated)
loom {
    // 26.2 is unobfuscated; no remapping needed
    noIntermediateMappings()
}
