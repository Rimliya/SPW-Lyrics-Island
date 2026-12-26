import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.gradle.internal.os.OperatingSystem

plugins {
    kotlin("jvm") version "2.4.20"
    kotlin("plugin.serialization") version "2.4.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20"
    id("org.jetbrains.compose") version "1.13.0-rc01"
    id("com.xuncorp.spw.workshop") version "0.1.0-dev24"
    `java-library`
}

group = "io.github.solitaire"
version = providers.gradleProperty("version").get()

java { toolchain { languageVersion.set(JavaLanguageVersion.of(25)) } }
kotlin {
    jvmToolchain(25)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_25)
        freeCompilerArgs.add("-jvm-default=no-compatibility")
        optIn.add("com.xuncorp.spw.workshop.api.UnstableSpwWorkshopApi")
        optIn.add("androidx.compose.ui.ExperimentalComposeUiApi")
    }
    sourceSets {
        main {
            kotlin.srcDirs(
                "src/main/kotlin",
                "modules/combined/src/main/kotlin",
                "modules/island/src/main/kotlin",
                "modules/lyrics/src/main/kotlin",
                "modules/tag-workbench/src/main/kotlin",
            )
            kotlin.exclude(
                "**/spwtagworkbench/MainPlugin.kt",
                "**/spwtagworkbench/ui/HostPassthrough.kt",
                "**/spwtagworkbench/extension/PlaybackExt.kt",
                "**/spwtagworkbench/backend/host/TitlebarDiscovery.kt",
                "**/spwtagworkbench/ui/titlebar/**",
            )
        }
        test {
            kotlin.srcDirs("modules/island/src/test/kotlin", "modules/lyrics/src/test/kotlin", "modules/combined/src/test/kotlin")
        }
    }
}

sourceSets {
    test { java.srcDir("api") }
    main {
        java.srcDirs(
            "modules/combined/src/main/java",
            "modules/island/src/main/java",
            "modules/lyrics/src/main/java",
        )
    }
}

val workshop = "com.github.Moriafly.spw-workshop-api:spw-workshop-api:0.1.0-dev24"
val projectUrl = providers.gradleProperty("projectUrl")
val currentOs = OperatingSystem.current()
val isWindows = currentOs.isWindows
val metadataSources = configurations.create("metadataSources") { isTransitive = false }
val skikoVersion = "0.156.1"

dependencies {
    compileOnly(kotlin("stdlib"))
    compileOnly(workshop) { isTransitive = false }
    compileOnly("org.pf4j:pf4j:3.12.0")

    compileOnly("net.java.dev.jna:jna:5.17.0")
    compileOnly("net.java.dev.jna:jna-platform:5.17.0")
    implementation("net.jthink:jaudiotagger:3.0.1")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    compileOnly("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("com.github.houbb:opencc4j:1.14.0")
    compileOnly("io.github.moriafly:salt-ui:3.1.0-alpha02")
    compileOnly("org.jetbrains.compose.desktop:desktop:1.13.0-rc01")
    implementation("org.jetbrains.skiko:skiko-awt:$skikoVersion")
    runtimeOnly("org.jetbrains.skiko:skiko-awt-runtime-windows-x64:$skikoVersion")

    metadataSources("net.jthink:jaudiotagger:3.0.1:sources")
    testImplementation(kotlin("stdlib"))
    testImplementation(kotlin("test"))
    testImplementation("io.github.moriafly:salt-ui:3.1.0-alpha02")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation(workshop) { isTransitive = false }
    testImplementation("org.pf4j:pf4j:3.12.0")
    testImplementation("org.jetbrains.compose.desktop:desktop:1.13.0-rc01")
    testImplementation("net.java.dev.jna:jna:5.17.0")
    testImplementation("net.java.dev.jna:jna-platform:5.17.0")
}

configurations.runtimeClasspath {
    exclude(group = "org.jetbrains.kotlin")
    exclude(group = "org.jetbrains.compose.desktop")
    listOf("animation", "foundation", "material", "material3", "runtime", "ui", "components")
        .forEach { exclude(group = "org.jetbrains.compose.$it") }
    listOf("animation", "foundation", "material", "material3", "runtime", "ui")
        .forEach { exclude(group = "androidx.compose.$it") }
    exclude(group = "androidx.lifecycle")
    exclude(group = "org.jetbrains.androidx.lifecycle")
    exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-coroutines-core")
    exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-coroutines-core-jvm")
}

val preferenceSources = listOf(
    layout.projectDirectory.file("modules/island/src/main/resources/preference_config.json"),
    layout.projectDirectory.file("modules/lyrics/src/main/resources/preference_config.json"),
    layout.projectDirectory.file("modules/tag-workbench/src/main/resources/preference_config.json"),
)
val mergedPreferenceConfig = layout.buildDirectory.file("generated/resources/preference_config.json")
val mergePreferences = tasks.register("mergePreferences") {
    inputs.files(preferenceSources)
    outputs.file(mergedPreferenceConfig)
    doLast {
        val configs = preferenceSources.flatMap { source ->
            @Suppress("UNCHECKED_CAST")
            val root = groovy.json.JsonSlurper().parse(source.asFile) as Map<*, *>
            root["configs"] as List<Any?>
        }
        val json = groovy.json.JsonOutput.prettyPrint(
            groovy.json.JsonOutput.toJson(linkedMapOf("configs" to configs)),
        )
        val readable = Regex("""\\u([0-9a-fA-F]{4})""").replace(json) { match ->
            match.groupValues[1].toInt(16).toChar().toString()
        }
        val target = mergedPreferenceConfig.get().asFile
        target.parentFile.mkdirs()
        target.writeText(readable, Charsets.UTF_8)
    }
}

tasks.processResources {
    dependsOn(mergePreferences)
    doFirst { check(isWindows) { "Build the Windows-only plugin on Windows with the native toolchains installed" } }
    from(mergedPreferenceConfig)
    from("modules/island/obs") { into("obs"); include("SPW-Spout-Scene.lua", "README.md") }
    from("modules/lyrics/src/main/resources") { include("syllables/en-us.txt.gz") }
    from("modules/island/native/shared-fonts/PingFang.ttc") { into("fonts") }
    from("modules/tag-workbench/src/main/resources/i18n") { into("i18n") }
    from("modules/tag-workbench/src/main/resources/native") { into("native") }
    from("modules/tag-workbench/src/main/resources/META-INF/LICENSE") {
        into("licenses/tag-workbench"); rename { "LICENSE" }
    }
    from("modules/tag-workbench/THIRD_PARTY_NOTICES.md") {
        into("licenses/tag-workbench")
    }
    from("modules/tag-workbench/native/COPYING") {
        into("licenses/tag-workbench"); rename { "libebur128-COPYING.txt" }
    }
    dependsOn("buildWindowsEngine", "buildWindowsTray", "buildWindowsGlass", "buildSpout")
    from(layout.buildDirectory.file("native/spw-island-engine.dll")) { into("native") }
    from(layout.buildDirectory.file("native/spw-island-tray.exe")) { into("native") }
    from(layout.buildDirectory.file("native/spw-spout.dll")) { into("native") }
    from(layout.buildDirectory.file("native/spw-island-glass.dll")) { into("native") }
    from({
        zipTree(configurations.runtimeClasspath.get().single {
            it.name.startsWith("skiko-awt-runtime-windows-x64-")
        })
    }) {
        into("native/compose")
        include("skiko-windows-x64.dll", "icudtl.dat")
    }
    inputs.property("projectUrl", projectUrl)
    filesMatching("project.properties") { expand("projectUrl" to projectUrl.get()) }
}

tasks.test {
    useJUnitPlatform()
    // Keep native test libraries, queue fixtures and JUnit temporary files inside this build.
    systemProperty("java.io.tmpdir", temporaryDir.absolutePath)
    // The island verification programs are JavaExec entry points, not JUnit tests.
    failOnNoDiscoveredTests = false
}

tasks.register<JavaExec>("islandDesktopChecks") {
    dependsOn("testClasses")
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.solitaire.spwisland.ui.NativeDesktopChecks")
    args(providers.gradleProperty("islandCheck").getOrElse("glyphs"))
}

tasks.register<JavaExec>("bassSmoke") {
    dependsOn("compileTestKotlin")
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.solitaire.spwlyricsisland.BassTimingSmokeKt")
    val bassDir = providers.gradleProperty("bassDir").orNull ?: error("Set -PbassDir=<directory containing bass.dll>")
    val audioFiles = providers.gradleProperty("audioFiles").orNull ?: error("Set -PaudioFiles=<file|file|...>")
    args(listOf(bassDir) + audioFiles.split('|'))
}
tasks.register<JavaExec>("combinedChecks") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.solitaire.spwlyricsisland.CombinedChecksKt")
    jvmArgs("-Djava.awt.headless=true")
}
tasks.register<JavaExec>("spoutChecks") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.solitaire.spwisland.ui.SpoutChecksKt")
    jvmArgs("-Djava.awt.headless=true")
}
tasks.register<JavaExec>("spoutSoak") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.solitaire.spwisland.ui.SpoutSoak")
    args(providers.gradleProperty("soakSeconds").orElse("660").get())
}
tasks.register<JavaExec>("spoutBenchmark") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.solitaire.spwisland.ui.SpoutBenchmark")
    jvmArgs("-Djava.awt.headless=true", "--enable-native-access=ALL-UNNAMED", "-Xmx512m")
    args(providers.gradleProperty("benchCanvas").orElse("1280x512").get(),
        providers.gradleProperty("benchHz").orElse("120").get(),
        providers.gradleProperty("benchSeconds").orElse("32").get())
}
tasks.register<JavaExec>("spoutLifecycle") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.solitaire.spwisland.ui.SpoutLifecycle")
}

val jdkHome = javaToolchains.launcherFor(java.toolchain).map { it.metadata.installationPath }
for (component in listOf("glass", "engine", "tray")) {
    tasks.register<Exec>("buildWindows" + component.replaceFirstChar { it.uppercase() }) {
        val extension = if (component == "tray") "exe" else "dll"
        val output = layout.buildDirectory.file("native/spw-island-$component.$extension")
        inputs.files(fileTree("modules/island/native/$component") { include("*.cpp", "*.h") })
        inputs.file("modules/island/tools/build-native.ps1")
        outputs.file(output)
        onlyIf { isWindows }
        executable = "powershell.exe"
        args("-NoProfile", "-File", file("modules/island/tools/build-native.ps1").absolutePath,
            "-Component", component, "-Output", output.get().asFile.absolutePath)
        if (component == "engine") {
            inputs.files(jdkHome.map { it.file("include/jni.h") }, jdkHome.map { it.file("include/win32/jni_md.h") })
            args("-JavaHome", jdkHome.get().asFile.absolutePath)
        }
    }
}

tasks.register<Exec>("configureSpout") {
    onlyIf { isWindows }
    inputs.files(fileTree("modules/island/native/spout"))
    outputs.file(layout.buildDirectory.file("spout/CMakeCache.txt"))
    commandLine("cmake", "-S", "modules/island/native/spout", "-B", "build/spout", "-A", "x64")
}
tasks.register<Exec>("buildSpout") {
    dependsOn("configureSpout")
    onlyIf { isWindows }
    inputs.files(fileTree("modules/island/native/spout"))
    outputs.file(layout.buildDirectory.file("native/spw-spout.dll"))
    commandLine("cmake", "--build", "build/spout", "--config", "Release", "--parallel", "4")
    doLast {
        copy { from("build/spout/Release/spw-spout.dll"); into("build/native") }
    }
}

spmod {
    PluginClass = "io.github.solitaire.spwlyricsisland.SPWLyricsIslandPlugin"
    PluginId = "io.github.solitaire.spwlyricsisland"
    PluginName = "SPW Lyrics Island"
    PluginVersion = project.version.toString()
    PluginProvider = "solitaire + 大肥鱼（感谢原作者 GaBoron、univers629 / salt-workshop contributors）"
    PluginDescription = "Lyrics island, multi-source lyrics, music tag workbench and host-BASS timing analysis for Salt Player for Windows; Windows x64 with OBS Spout2 output."
    PluginHasConfig = true
    PluginOpenSourceUrl = projectUrl.get()
    PluginPermissions = listOf(
        com.xuncorp.spw.workshop.gradle.PluginPermission.LIBRARY_READ,
        com.xuncorp.spw.workshop.gradle.PluginPermission.LIBRARY_WRITE,
        com.xuncorp.spw.workshop.gradle.PluginPermission.KEY_BINDINGS,
        com.xuncorp.spw.workshop.gradle.PluginPermission.CLASS_TRANSFORM,
    )
}

tasks.register<Zip>("sourceArchive") {
    archiveFileName.set("spw-lyrics-island-${project.version}-source.zip")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    from("src") { into("src") }
    from("modules/combined") { into("modules/combined") }
    from("modules/island") {
        into("modules/island")
        exclude("**/build/**", "**/.gradle/**", "**/.kotlin/**", "**/__pycache__/**", "**/*.pyc")
    }
    from("modules/lyrics") {
        into("modules/lyrics")
        exclude("**/build/**", "**/.gradle/**", "**/.kotlin/**", "**/__pycache__/**", "**/*.pyc")
    }
    from("modules/tag-workbench") {
        into("modules/tag-workbench")
        exclude("**/build/**", "**/.gradle/**", "**/.kotlin/**", "**/__pycache__/**", "**/*.pyc")
    }
    from("gradle") { into("gradle") }
    from("scripts") { into("scripts") }
    from("docs") { into("docs") }
    from("api") { into("api") }
    from("licenses") { into("licenses") }
    from(
        "build.gradle.kts", "settings.gradle.kts", "gradle.properties", "gradlew", "gradlew.bat",
        "README.md", "LICENSE", "NOTICE", "THIRD_PARTY_NOTICES.md", ".gitignore",
    )
}

tasks.named<Zip>("plugin") {
    val libraryNames by lazy {
        val artifacts = configurations.runtimeClasspath.get().resolvedConfiguration.resolvedArtifacts
        val duplicates = artifacts.groupBy { it.file.name }.filterValues { it.size > 1 }.keys
        artifacts.associate { artifact ->
            artifact.file.canonicalPath to if (artifact.file.name in duplicates) {
                "${artifact.moduleVersion.id.group}-${artifact.file.name}"
            } else artifact.file.name
        }
    }
    dependsOn(tasks.jar, "sourceArchive", "spoutChecks", "combinedChecks")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    archiveFileName.set("spw-lyrics-island-${project.version}.spmod")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    eachFile {
        if (path.startsWith("lib/")) {
            name = libraryNames[file.canonicalPath] ?: name
        }
    }
    into("licenses") { from("licenses") }
    from("LICENSE", "NOTICE", "THIRD_PARTY_NOTICES.md", "README.md")
    exclude("**/kotlin-stdlib-*.jar", "**/annotations-*.jar")
}
