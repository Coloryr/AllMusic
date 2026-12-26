subprojects {
    val shadowImplementation by configurations.getting

    dependencies {
        shadowImplementation(project(":server"))
        shadowImplementation(project(":codec"))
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

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.google.code.gson:gson:${Versions.gson}")
    testImplementation("net.kyori:adventure-text-minimessage:${Versions.minimessage}")
}

tasks.register("buildServer") {
    group = "build"
    // Task paths (not task objects) make configuration-on-demand evaluate each subproject's own script.
    dependsOn(rootProject.subprojects.filter { it.path.startsWith(":server:") }
        .map { "${it.path}:build" })
}

tasks {
    clean {
        delete("$projectDir/../build")
    }
}
