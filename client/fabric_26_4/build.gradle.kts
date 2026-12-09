plugins {
    id("net.fabricmc.fabric-loom") version Versions.fabricLoom
}

java.sourceCompatibility = JavaVersion.VERSION_25
java.targetCompatibility = JavaVersion.VERSION_25

dependencies {
    minecraft("com.mojang:minecraft:26.4")
    implementation("net.fabricmc:fabric-loader:0.20.1")

    implementation("net.fabricmc.fabric-api:fabric-api:0.169.2+26.4")

    compileOnly("de.maxhenkel.voicechat:voicechat-api:2.6.0")
}

tasks {
    processResources {
        val modVersion = project.version.toString()
        inputs.property("modVersion", modVersion)
        filesMatching("fabric.mod.json") {
            expand(
                "version" to modVersion
            )
        }
    }

    shadowJar {
        archiveFileName.set("[fabric-26.4]AllMusic_Client-${project.version}.jar")
        destinationDirectory.set(file("${parent!!.projectDir}/../build"))
    }

    build {
        dependsOn(shadowJar)
    }
}