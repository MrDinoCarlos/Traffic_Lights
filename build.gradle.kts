plugins {
    id("java-library")
    id("xyz.jpenilla.run-paper") version "3.1.0"
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.263-stable")
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

val pluginVersion = version.toString()
val pluginDescription = description.orEmpty()

val resourcePack = tasks.register<Zip>("resourcePack") {
    from("src/main/resource-pack")
    archiveFileName = "traffic-lights-pack.zip"
    destinationDirectory = layout.buildDirectory.dir("generated/resource-pack")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

fun ProcessResources.expandDescriptor(apiVersion: String) {
    val metadata = mapOf(
        "version" to pluginVersion,
        "description" to pluginDescription,
        "apiVersion" to apiVersion,
    )
    inputs.properties(metadata)
    filteringCharset = "UTF-8"
    filesMatching("paper-plugin.yml") {
        expand(metadata)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 25
}

tasks.processResources {
    from(resourcePack)
    expandDescriptor("26.3")
}

tasks.jar {
    archiveFileName = "traffic_lights-v.$pluginVersion+mc.26.3.jar"
}

tasks.runServer {
    minecraftVersion("26.3")
    jvmArgs("-Xms2G", "-Xmx2G")
}

fun registerPaperJar(taskSuffix: String, versionGroup: String, apiVersion: String, paperBuild: String) {
    val paperApi = configurations.dependencyScope("paper${taskSuffix}Api")
    dependencies.add(paperApi.name, "io.papermc.paper:paper-api:$paperBuild")
    val classpath = configurations.resolvable("paper${taskSuffix}CompileClasspath") {
        extendsFrom(paperApi.get())
        attributes {
            attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_API))
        }
    }
    val main = sourceSets.main.get()
    val compile = tasks.register<JavaCompile>("compilePaper$taskSuffix") {
        source(main.java)
        this.classpath = classpath.get()
        javaCompiler = javaToolchains.compilerFor(java.toolchain)
        destinationDirectory = layout.buildDirectory.dir("classes/java/paper$taskSuffix")
    }
    val resources = tasks.register<ProcessResources>("processPaper${taskSuffix}Resources") {
        from(main.resources)
        from(resourcePack)
        into(layout.buildDirectory.dir("resources/paper$taskSuffix"))
        expandDescriptor(apiVersion)
    }
    val jar = tasks.register<Jar>("jarPaper$taskSuffix") {
        archiveFileName = "traffic_lights-v.$pluginVersion+mc.$versionGroup.jar"
        destinationDirectory = layout.buildDirectory.dir("libs")
        from(compile.flatMap { it.destinationDirectory })
        from(resources)
    }
    tasks.assemble {
        dependsOn(jar)
    }
}

// Modrinth uses the descriptor's API version as a prefix when inferring Minecraft versions.
registerPaperJar("261", "26.1.X", "26.1", "26.1.1.build.29-alpha")
registerPaperJar("262", "26.2", "26.2", "26.2.build.135-stable")
