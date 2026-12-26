subprojects {
    val shadowImplementation by configurations.getting

    dependencies {
        shadowImplementation(project(":client"))
        shadowImplementation(project(":codec"))
    }

    tasks {
        shadowJar {
            configurations = listOf(project.configurations.shadow.get())
        }
    }
}

tasks {
    clean {
        delete("$projectDir/../build")
    }
}

dependencies {
    shadowImplementation(project(":codec"))

    shadowImplementation("org.apache.httpcomponents.client5:httpclient5:${Versions.httpclient5}")
    shadowImplementation("org.apache.httpcomponents.core5:httpcore5:${Versions.httpcore5}")
    shadowImplementation("org.apache.httpcomponents.core5:httpcore5-h2:${Versions.httpcore5_h2}")

    compileOnly("com.google.code.gson:gson:${Versions.gson}")
    compileOnly("org.lwjgl.lwjgl:lwjgl:2.9.3")
    // 编译基线必须与 1.7.10 实例实际加载的版本一致（libraries 下为 2.0-beta9-fixed），
    // 否则 2.x 专有的定长参数重载会在编译期通过、运行期抛 NoSuchMethodError
    compileOnly("org.apache.logging.log4j:log4j-core:2.0-beta9")

    testImplementation("junit:junit:4.13.2")
    testImplementation("io.netty:netty-all:4.1.109.Final")
    testImplementation("com.google.code.gson:gson:${Versions.gson}")
    testImplementation("org.lwjgl.lwjgl:lwjgl:2.9.3")
    testImplementation("org.apache.logging.log4j:log4j-core:2.0-beta9")
}

tasks.register("buildClient") {
    group = "build"
    // Task paths (not task objects) make configuration-on-demand evaluate each subproject's own script.
    dependsOn(rootProject.subprojects.filter { it.path.startsWith(":client:") }
        .map { "${it.path}:build" })
}
