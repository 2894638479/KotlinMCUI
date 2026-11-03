import java.util.zip.ZipFile

plugins {
    kotlin("jvm")
    `java-library`
    id("org.jetbrains.kotlin.plugin.serialization")
    id("me.modmuss50.mod-publish-plugin") version "2.2.1"
}

/** Reads a value from `gradle.properties`, failing the build when it is missing. */
fun gradleProperty(name: String) = providers.gradleProperty(name).get()

val maven_group = gradleProperty("maven_group")
val archives_base_name = gradleProperty("archives_base_name")
val license = gradleProperty("license")
val mod_version = gradleProperty("mod_version")
val mod_id = gradleProperty("mod_id")
val mod_name = gradleProperty("mod_name")
val mod_description = gradleProperty("mod_description")
val mod_authors = gradleProperty("mod_authors")
val mod_github = gradleProperty("mod_github")
val mod_issues = gradleProperty("mod_issues")
val mod_mcmod = gradleProperty("mod_mcmod")
val mod_modrinth = gradleProperty("mod_modrinth")
val mod_cuseforge = gradleProperty("mod_cuseforge")
val icon = gradleProperty("icon")

group = maven_group
version = mod_version


repositories {
    mavenCentral()
}

// Pinned to the floor the supported game versions ship (Minecraft 1.20.1 has slf4j 2.0.1 and
// fastutil 8.5.9): compiling against anything newer risks using an API the runtime lacks.
val slf4j = "org.slf4j:slf4j-api:2.0.1"
val fastutil = "it.unimi.dsi:fastutil:8.5.9"
val serializationCore = "org.jetbrains.kotlinx:kotlinx-serialization-core:1.11.0"
val serializationJson = "org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0"
val coroutines = "org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0"

dependencies {
    // The platform supplies every runtime dependency of this library: Minecraft ships slf4j and
    // fastutil, and a mod loader's Kotlin provider (Fabric Language Kotlin, and its equivalents)
    // bundles the Kotlin runtime, coroutines and serialization. The library must neither bundle them
    // (there is no fat jar) nor hand them to consumers: `compileOnlyApi` keeps a dependency on the
    // consumer's COMPILE classpath, where the public API needs it, and out of the published runtime
    // metadata, where a second copy would collide with the one the platform already put there.
    compileOnlyApi(slf4j)
    compileOnlyApi(serializationCore)
    compileOnlyApi(coroutines)
    compileOnly(fastutil)
    compileOnly(serializationJson)
    // Only the preview session reads Kotlin reflection, and only to tell which page parameters have
    // defaults. It is compile-time only: the published jar must not carry the 3 MB runtime, and the
    // platforms that can run a preview ship it already (Fabric's language loader bundles it).
    compileOnly(kotlin("reflect"))
    // compileOnly dependencies are absent from the test classpath, and the tests exercise all of them.
    testImplementation(kotlin("test"))
    testImplementation(kotlin("reflect"))
    testImplementation(slf4j)
    testImplementation(fastutil)
    testImplementation(serializationCore)
    testImplementation(serializationJson)
    testImplementation(coroutines)
}

// The examples are an optional artifact, not core classes. One extra source set keeps the build a
// single project; nothing in the core source set depends on it.
val demo = sourceSets.create("demo") {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += output + sourceSets.main.get().output
}

configurations.named(demo.compileOnlyConfigurationName) {
    extendsFrom(configurations.compileOnlyApi.get(), configurations.compileOnly.get())
}

// Tests may exercise example pages, so they see the demo classes and its entry registry explicitly.
sourceSets.test {
    compileClasspath += demo.output
    runtimeClasspath += demo.output
}

tasks.test {
    useJUnitPlatform()
}

kotlin {
    // Demo helpers such as the debug overlay legitimately read internal diagnostics. Same-project
    // compilation association is the supported friend mechanism; the core API is not widened for it.
    target.compilations.getByName("demo").associateWith(target.compilations.getByName("main"))
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8)
        // Link against the JDK 8 API surface rather than the toolchain's. The library has
        // to load on old Minecraft versions, and a JDK 9+ call would compile happily here
        // only to fail with NoSuchMethodError on the game's older runtime.
        freeCompilerArgs.add("-Xjdk-release=1.8")
    }
}

java {
    withSourcesJar()
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

val sourcesJar = tasks.named<org.gradle.jvm.tasks.Jar>("sourcesJar").get()
sourcesJar.exclude("fabric.mod.json")
sourcesJar.exclude("META-INF/mods.toml")
sourcesJar.exclude("META-INF/neoforge.mods.toml")
// A sources jar carries sources. Shipping the entry registry in it makes a build that puts both jars on
// one classpath see every entry twice - a failure that looks like a code defect and is a packaging one.
sourcesJar.exclude("META-INF/kotlinmcui/**")
sourcesJar.from("LICENSE")

tasks.jar {
    from("LICENSE")
}

// The demo jar carries only the example source set: no core classes are duplicated, and no core
// platform metadata is copied. The registry is the demo entry declaration, not the core anchor.
val demoJar = tasks.register<org.gradle.jvm.tasks.Jar>("demoJar") {
    group = "build"
    description = "Packages the optional example pages and their entry registry."
    from(demo.output)
    from("LICENSE")
    archiveClassifier.set("demo")
}

val demoSourcesJar = tasks.register<org.gradle.jvm.tasks.Jar>("demoSourcesJar") {
    group = "build"
    description = "Sources for the optional demo artifact."
    from(demo.allSource)
    exclude("META-INF/kotlinmcui/**")
    from("LICENSE")
    archiveClassifier.set("demo-sources")
}

tasks.assemble {
    dependsOn(demoJar, demoSourcesJar)
}

val verifyDemoPackaging = tasks.register("verifyDemoPackaging") {
    group = "verification"
    description = "Checks that examples stay out of the core jar and form a self-contained demo jar."
    dependsOn(tasks.jar, demoJar)

    fun names(file: java.io.File): Set<String> = ZipFile(file).use { zip ->
        zip.entries().toList().map { it.name }.toSet()
    }

    fun text(file: java.io.File, entry: String): String = ZipFile(file).use { zip ->
        val found = zip.getEntry(entry) ?: error("$file has no $entry")
        zip.getInputStream(found).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    doLast {
        val core = tasks.jar.get().archiveFile.get().asFile
        val demoArtifact = demoJar.get().archiveFile.get().asFile
        val demoClasses = "io/github/u2894638479/kotlinmcui/test/"

        val coreNames = names(core)
        check(coreNames.none { it.startsWith(demoClasses) && it.endsWith(".class") }) {
            "the core jar still contains example classes: ${coreNames.filter { it.startsWith(demoClasses) && it.endsWith(".class") }}"
        }
        val coreRegistry = text(core, "META-INF/kotlinmcui/entries")
        check(!coreRegistry.contains("TestEntry")) {
            "the core registry still declares example entries:\n$coreRegistry"
        }

        val demoNames = names(demoArtifact)
        check(demoNames.contains("${demoClasses}TestEntry.class")) {
            "the demo jar is missing TestEntry: ${demoNames.filter { it.startsWith(demoClasses) }}"
        }
        check(demoNames.contains("${demoClasses}TestPageKt.class")) {
            "the demo jar is missing an example page"
        }
        val unexpectedDemoClasses = demoNames.filter {
            it.startsWith("io/github/u2894638479/kotlinmcui/") &&
                it.endsWith(".class") &&
                !it.startsWith(demoClasses)
        }
        check(unexpectedDemoClasses.isEmpty()) {
            "the demo jar duplicates core classes: $unexpectedDemoClasses"
        }
        val demoRegistry = text(demoArtifact, "META-INF/kotlinmcui/entries")
        check(demoRegistry.contains("TestEntry\$TestPage") && demoRegistry.contains("TestEntry\$DebugOverlay")) {
            "the demo registry must declare both example entries:\n$demoRegistry"
        }
    }
}

tasks.named("check") {
    dependsOn(verifyDemoPackaging)
}

tasks.processResources {
    val map = mapOf(
        "license" to license,
        "mod_version" to mod_version,
        "mod_id" to mod_id,
        "mod_name" to mod_name,
        "mod_description" to mod_description,
        "mod_authors" to mod_authors,
        "mod_github" to mod_github,
        "mod_issues" to mod_issues,
        "mod_mcmod" to mod_mcmod,
        "mod_modrinth" to mod_modrinth,
        "mod_cuseforge" to mod_cuseforge,
        "icon" to icon,
    )
    inputs.properties(map)
    filesMatching("fabric.mod.json") { expand(map) }
    filesMatching("META-INF/mods.toml") { expand(map) }
    filesMatching("META-INF/neoforge.mods.toml") { expand(map) }
    filesMatching("pack.mcmeta") { expand(map) }
}


// The tag this build publishes under. A tag build takes it from the ref; a local build only needs a
// name, because the release workflow is the only publisher now - nothing publishes from a branch push.
val versionTag = "v$mod_version"
val releaseTag = providers.environmentVariable("GITHUB_REF_NAME").orNull?.takeIf { it.isNotBlank() }
    ?: versionTag

tasks.register("assertReleaseTag") {
    group = "publishing"
    description = "Fails unless the tag being built is the version in gradle.properties."
    doLast {
        val ref = providers.environmentVariable("GITHUB_REF_NAME").orNull
            ?: error("GITHUB_REF_NAME is not set: this task runs in the release workflow, on a tag")
        // Against the version, not against releaseTag: releaseTag is read from this same variable, so
        // comparing the two would only prove the variable equals itself.
        check(ref == versionTag) {
            "the tag '$ref' does not match '$versionTag', which is the version in gradle.properties"
        }
    }
}

val changelogText = layout.projectDirectory.file("CHANGELOG.md").asFile
    .takeIf { it.isFile }?.readText()?.trim().orEmpty()
    .ifEmpty { "no changelog." }

publishMods {
    file = tasks.jar.get().archiveFile
    additionalFiles.from(sourcesJar.archiveFile)
    additionalFiles.from(demoJar.flatMap { it.archiveFile })
    additionalFiles.from(demoSourcesJar.flatMap { it.archiveFile })
    changelog = changelogText
    type = when {
        mod_version.contains("SNAPSHOT",true) -> ALPHA
        mod_version.contains("alpha",true) -> ALPHA
        mod_version.contains("beta",true) -> BETA
        else -> STABLE
    }
    displayName = "KotlinMCUI $mod_version"
    modLoaders.addAll("fabric","forge","neoforge")

    modrinth {
        accessToken = providers.environmentVariable("MODRINTH_TOKEN")
        projectId = "q8Q5ZFT7"
        requires("kotlinmcui-backend")
        minecraftVersionRange {
            start = "1.14"
            end = "latest"
        }
    }
    curseforge {
        accessToken = providers.environmentVariable("CURSEFORGE_TOKEN")
        projectId = "1460598"
        requires("kotlinmcui-backend")
        client = true
        server = false
        minecraftVersionRange {
            start = "1.14"
            end = "latest"
        }
    }
    github {
        accessToken = providers.environmentVariable("GITHUB_TOKEN")
        repository = "2894638479/KotlinMCUI"
        commitish = providers.environmentVariable("GITHUB_SHA").orNull ?: "master"
        tagName = releaseTag
    }
}
