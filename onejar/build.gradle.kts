subprojects {
    val shadowImplementation by configurations.getting

    dependencies {
        shadowImplementation(project(":client"))
        shadowImplementation(project(":codec"))
        shadowImplementation(project(":server"))
    }

    tasks {
        shadowJar {
            configurations = listOf(project.configurations.shadow.get())
        }
    }
}

dependencies {
    shadowImplementation(project(":codec"))

    shadowImplementation("org.apache.httpcomponents.client5:httpclient5:${Versions.httpclient5}")
    shadowImplementation("org.apache.httpcomponents.core5:httpcore5:${Versions.httpcore5}")
    shadowImplementation("org.apache.httpcomponents.core5:httpcore5-h2:${Versions.httpcore5_h2}")

    compileOnly("com.google.code.gson:gson:${Versions.gson}")
    compileOnly("net.kyori:adventure-text-minimessage:${Versions.minimessage}")
    compileOnly("org.lwjgl.lwjgl:lwjgl:2.9.3")
    compileOnly("org.apache.logging.log4j:log4j-core:2.0-beta9")
}

tasks.register("buildOneJar") {
    group = "build"
    // Task paths (not task objects) make configuration-on-demand evaluate each subproject's own script.
    dependsOn(rootProject.subprojects.filter { it.path.startsWith(":onejar:") }
        .map { "${it.path}:build" })
}

tasks {
    clean {
        delete("$projectDir/../build")
    }
}