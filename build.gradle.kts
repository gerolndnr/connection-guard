import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import org.gradle.api.tasks.bundling.AbstractArchiveTask
import java.security.MessageDigest
import java.util.Base64

plugins {
    `java-library`
    id("com.github.johnrengelman.shadow").version("8.1.1")
    id("xyz.jpenilla.run-paper").version("2.3.0")
}

version = "0.7.0-SNAPSHOT"

allprojects {
    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
}

repositories {
    mavenCentral()
    maven("https://repo.alessiodp.com/releases/") {
        content {
            includeGroup("net.byteflux")
        }
    }
}

dependencies {
    // Libby loads only the named adapter; its Maven transitives are not loaded.
    implementation("org.bstats:bstats-base:3.0.2")
    implementation(project(":core"))
    implementation(project(":spigot"))
    implementation(project(":bungeecord"))
    implementation(project(":velocity"))
}

tasks {
    shadowJar {
        archiveVersion.set(project.version.toString())
        // Keep the HTTP client and its transitive dependencies self-contained.
        relocate("okhttp3", "com.github.gerolndnr.connectionguard.libs.okhttp3")
        relocate("okio", "com.github.gerolndnr.connectionguard.libs.okio")
        relocate("kotlin", "com.github.gerolndnr.connectionguard.libs.kotlin")
        relocate("org.jetbrains.annotations", "com.github.gerolndnr.connectionguard.libs.org.jetbrains.annotations")
        relocate("com.alessiodp.libby", "com.github.gerolndnr.connectionguard.libs.com.alessiodp.libby")
        relocate("com.google.gson", "com.github.gerolndnr.connectionguard.libs.com.google.gson")
        relocate("org.yaml.snakeyaml", "com.github.gerolndnr.connectionguard.libs.org.yaml.snakeyaml")
        relocate("dev.dejvokep.boostedyaml", "com.github.gerolndnr.connectionguard.libs.dev.dejvokep.boostedyaml")
        relocate("org.bstats", "com.github.gerolndnr.connectionguard.libs.org.bstats")
    }

    runServer {
            minecraftVersion("1.8.8")
    }
}

// Split the same shaded bytes so both distributions use identical dependency versions and relocations.
val shadedFiles = tasks.named<ShadowJar>("shadowJar").flatMap { it.archiveFile }.map { zipTree(it.asFile) }
val relocatedLibraries = "com/github/gerolndnr/connectionguard/libs"
val runtimeEntries = listOf(
    "$relocatedLibraries/**",
    "com/google/errorprone/annotations/**",
    "org/intellij/lang/annotations/**",
    "META-INF/maven/**",
    "META-INF/*.kotlin_module",
    "META-INF/proguard/**",
    "META-INF/versions/**"
)
val runtimeLibrariesJar by tasks.registering(Jar::class) {
    archiveClassifier.set("libraries")
    includeEmptyDirs = false
    from(shadedFiles) {
        include(runtimeEntries + "META-INF/connection-guard/**")
    }
}

val runtimeManifest = layout.buildDirectory.file("generated/runtime-pack/runtime-libraries.properties")
val releaseVersion = version.toString()
val runtimeLibraryMetadata by tasks.registering {
    val pack = runtimeLibrariesJar.flatMap { it.archiveFile }
    inputs.file(pack)
    inputs.property("releaseVersion", releaseVersion)
    outputs.file(runtimeManifest)
    doLast {
        val archive = pack.get().asFile
        val checksum = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(archive.readBytes()))
        // Only a stable release (X.Y.Z) has a GitHub release to download from; snapshots and release candidates are
        // preinstalled.
        val url = if (!Regex("[0-9]+\\.[0-9]+\\.[0-9]+").matches(releaseVersion)) "" else
            "https://github.com/gerolndnr/connection-guard/releases/download/$releaseVersion/${archive.name}"
        val manifest = runtimeManifest.get().asFile
        manifest.parentFile.mkdirs()
        manifest.writeText("file=${archive.name}\nsize=${archive.length()}\nsha256=$checksum\nurl=$url\n")
    }
}

val thinJar by tasks.registering(Jar::class) {
    archiveClassifier.set("thin")
    includeEmptyDirs = false
    from(shadedFiles) {
        exclude(runtimeEntries + "META-INF/MANIFEST.MF")
    }
    from(runtimeLibraryMetadata) { into("META-INF/connection-guard") }
}
tasks.assemble { dependsOn(thinJar) }
