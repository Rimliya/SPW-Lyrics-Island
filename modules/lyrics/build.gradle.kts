import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import com.xuncorp.spw.workshop.gradle.PluginPermission

plugins {
    kotlin("jvm") version "2.4.20"
    kotlin("plugin.serialization") version "2.4.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20"
    id("org.jetbrains.compose") version "1.13.0-rc01"
    id("com.xuncorp.spw.workshop") version "0.1.0-dev24"
}

group = "io.github.solitaire.spwlyrics"
version = "3.1.0-f.1"

java {
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}

kotlin {
    jvmToolchain(25)
    // Shared transaction and container code has no dependency on either editor's UI.
    sourceSets.named("main") { kotlin.srcDir("../combined/src/main/kotlin/io/github/solitaire/spwlyricsisland/audio") }

    compilerOptions {
        jvmTarget = JvmTarget.JVM_25
        freeCompilerArgs.add("-jvm-default=no-compatibility")
    }
}

dependencies {
    compileOnly(kotlin("stdlib"))
    compileOnly("com.github.Moriafly.spw-workshop-api:spw-workshop-api:0.1.0-dev24") {
        isTransitive = false
    }
    compileOnly("org.pf4j:pf4j:3.12.0")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("com.github.houbb:opencc4j:1.14.0")
    implementation("net.jthink:jaudiotagger:3.0.1")
    // The host renders plugin pages with its Compose classes and platform-native Skiko.
    compileOnly("org.jetbrains.compose.desktop:desktop:1.13.0-rc01")
    // JNA stays host-provided. Timing analysis attaches to the host's already initialized BASS.
    compileOnly("net.java.dev.jna:jna-platform:5.18.1")
    compileOnly("io.github.moriafly:salt-ui:3.1.0-alpha02")
    testImplementation("net.java.dev.jna:jna-platform:5.18.1")
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testImplementation("org.jetbrains.compose.desktop:desktop:1.13.0-rc01")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test { useJUnitPlatform() }

// UI components are packaged; shared runtimes and the native dispatcher belong to SPW.
configurations.runtimeClasspath {
    exclude(group = "org.jetbrains.kotlin")
    exclude(group = "org.jetbrains.skiko")
    // JNA's native resource cache keeps a plugin-owned JAR locked after unload on Windows.
    exclude(group = "net.java.dev.jna")
    exclude(group = "androidx.lifecycle")
    exclude(group = "org.jetbrains.androidx.lifecycle")
    exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-coroutines-core")
    exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-coroutines-core-jvm")
    listOf("animation", "foundation", "material", "material3", "runtime", "ui", "desktop", "components")
        .forEach { exclude(group = "org.jetbrains.compose.$it") }
    listOf("animation", "foundation", "material", "material3", "runtime", "ui")
        .forEach { exclude(group = "androidx.compose.$it") }
}

tasks.jar {
    // Ignore Windows-only resources left in the output directory by earlier builds.
    exclude("native/compose/**")
}

spmod {
    PluginClass = "io.github.solitaire.spwlyrics.integration.SpwLyricsPlugin"
    PluginId = "io.github.solitaire.spwlyrics"
    PluginName = "SPW Lyrics"
    PluginProvider = "solitaire + 大肥鱼（感谢原作者 GaBoron）"
    PluginVersion = project.version.toString()
    PluginDescription = "为 Salt Player for Windows 自动搜索、匹配并加载多来源歌词。"
    PluginOpenSourceUrl = "https://github.com/Rimliya/SPW-Lyrics"
    PluginHasConfig = true
    PluginPermissions = listOf(PluginPermission.LIBRARY_READ, PluginPermission.CLASS_TRANSFORM)
}
tasks.named<Zip>("plugin") {
    archiveFileName.set("spw-lyrics-${project.version}.spmod")
    // SPW provides these; avoid bundling an older transitive Kotlin runtime.
    exclude("**/kotlin-stdlib-*.jar", "**/annotations-*.jar")
}
