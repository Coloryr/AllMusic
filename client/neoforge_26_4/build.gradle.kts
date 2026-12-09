plugins {
    id("dev.architectury.loom-no-remap") version Versions.architecturyLoom
//    id("architectury-plugin") version "3.5-SNAPSHOT"
}

java.sourceCompatibility = JavaVersion.VERSION_25
java.targetCompatibility = JavaVersion.VERSION_25

//architectury {
//  platformSetupLoomIde()
//  neoForge()
//}

repositories {
    maven("https://maven.neoforged.net/releases/")
}

dependencies {
    minecraft("com.mojang:minecraft:26.4")
    neoForge("net.neoforged:neoforge:26.4.0.0-beta")

    compileOnly("de.maxhenkel.voicechat:voicechat-api:2.6.0")
}

tasks {
    processResources {
        val modVersion = project.version.toString()
        inputs.property("modVersion", modVersion)
        filesMatching("META-INF/neoforge.mods.toml") {
            expand("version" to modVersion)
        }
    }

    shadowJar {
        archiveFileName.set("[neoforge-26.4]AllMusic_Client-${project.version}.jar")
        destinationDirectory.set(file("${parent!!.projectDir}/../build"))
    }

    build {
        dependsOn(shadowJar)
    }
}