import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest

// Shared Kotlin Multiplatform module (decision D3): game model, engine, modes,
// network protocol, session controllers and diagnostics. No platform API here:
// platform services are declared as interfaces and implemented by each app.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    // The default source set tree, plus jvmAndAndroidMain: the JDK socket and crypto code of the
    // local TCP transport (issue #44), shared by the JVM test peer and the Android app.
    applyDefaultHierarchyTemplate {
        common {
            group("jvmAndAndroid") {
                withJvm()
                // withAndroidTarget() misses the target of the Android KMP library plugin.
                withCompilations { it.target.platformType == KotlinPlatformType.androidJvm }
            }
        }
    }

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    android {
        namespace = "com.randompic.shared"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        // Run commonTest on the JVM host for the Android target as well.
        withHostTest {}
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    // iOS (issue #40): iPhones, and the simulator on Apple Silicon Macs. Kotlin/Native builds
    // Apple targets only on macOS; on Linux, Gradle skips their tasks with a warning.
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

// The tests read files outside this module: the protocol vectors (issue #12), the game
// transcripts (issue #84) and the test photo corpus (issue #77). Declare them as inputs, so that a change there runs the tests
// again instead of reusing an up-to-date or cached result. AbstractTestTask covers the JVM,
// Android host and iOS test tasks.
tasks.withType<AbstractTestTask>().configureEach {
    inputs.dir(rootProject.layout.projectDirectory.dir("protocol"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
        .withPropertyName("protocolFiles")
    inputs.files(rootProject.layout.projectDirectory.files("testdata").asFileTree)
        .withPathSensitivity(PathSensitivity.RELATIVE)
        .withPropertyName("testData")
}

// The iOS tests find protocol/vectors through this variable (ProtocolVectorFiles.native.kt).
// `simctl spawn` passes a variable to the simulator only with the SIMCTL_CHILD_ prefix.
tasks.withType<KotlinNativeTest>().configureEach {
    val repositoryRoot = rootProject.layout.projectDirectory.asFile.absolutePath
    environment("RANDOMPIC_REPO_ROOT", repositoryRoot)
    environment("SIMCTL_CHILD_RANDOMPIC_REPO_ROOT", repositoryRoot)
}

// The JVM peer of the iOS cross-platform test (issue #44). scripts/test-ios.sh runs it with
// `java` while xcodebuild runs: a second Gradle build in parallel would wait on the first.
tasks.register("writeLanPeerClasspath") {
    val main = kotlin.jvm().compilations.getByName("main")
    dependsOn(main.compileTaskProvider)
    val classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
    val output = layout.buildDirectory.file("lan-peer.classpath")
    inputs.files(classpath)
    outputs.file(output)
    doLast {
        output.get().asFile.writeText(classpath.files.joinToString(File.pathSeparator))
    }
}

/**
 * Writes what the licenses screen of the iOS app shows (issue #142), in the format of the Android
 * one: `libraries.json` as the AboutLibraries plugin writes it, `notices.json` for the code that
 * libraries embed, and a text per license. The Kotlin libraries are those the iOS framework links;
 * the Swift packages are those of Package.resolved, described in iosApp/licenses/libraries.json.
 * The task fails on a library whose license that file does not give, and on a Swift package that
 * it describes at another revision than the one Xcode pins: the description must be checked again.
 */
abstract class WriteIosLicenses : DefaultTask() {
    /** `group:module:version` of each Kotlin library of the framework. */
    @get:Input
    abstract val kotlinLibraries: ListProperty<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val libraryFile: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val libraryTexts: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val packageResolved: RegularFileProperty

    /** The repository's LICENSES directory. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val licenseTexts: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @Suppress("UNCHECKED_CAST")
    @TaskAction
    fun write() {
        val json = groovy.json.JsonSlurper()
        val described = json.parse(libraryFile.get().asFile) as Map<String, Any?>
        val groups = (described["kotlin"] as List<Map<String, Any?>>).associateBy { it["group"] as String }
        val packages = (described["swiftPackages"] as List<Map<String, Any?>>).associateBy { it["identity"] as String }
        val pins = ((json.parse(packageResolved.get().asFile) as Map<String, Any?>)["pins"] as List<Map<String, Any?>>)
        val problems = mutableListOf<String>()

        val libraries = mutableListOf<Map<String, Any?>>()
        kotlinLibraries.get().forEach { coordinates ->
            val (group, module, version) = coordinates.split(":")
            val known = groups[group]
            if (known == null) {
                problems += "the iOS framework links $coordinates: give the license of $group"
                return@forEach
            }
            libraries += mapOf(
                "uniqueId" to "$group:$module", "artifactVersion" to version, "name" to module,
                "website" to known["website"], "organization" to mapOf("name" to known["organization"]),
                "licenses" to known["licenses"],
            )
        }
        pins.forEach { pin ->
            val identity = pin["identity"] as String
            val state = pin["state"] as Map<String, Any?>
            val known = packages[identity]
            when {
                known == null -> problems += "Package.resolved pins $identity: describe it, its license and the code it embeds"
                known["revision"] != state["revision"] -> problems +=
                    "Package.resolved pins $identity at ${state["revision"]}, described at ${known["revision"]}: check its license and the code it embeds again"
                else -> libraries += mapOf(
                    "uniqueId" to identity,
                    "artifactVersion" to (state["version"] ?: state["branch"] ?: (state["revision"] as String).take(7)),
                    "name" to known["name"], "website" to known["website"],
                    "organization" to mapOf("name" to known["organization"]), "licenses" to known["licenses"],
                )
            }
        }
        packages.keys.filter { identity -> pins.none { it["identity"] == identity } }.forEach {
            problems += "$it is described but Package.resolved does not pin it"
        }

        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        val licenses = described["licenses"] as Map<String, Map<String, Any?>>
        fun licenseText(id: String): File? = listOf(
            licenseTexts.get().asFile.resolve("$id.txt"),
            libraryTexts.get().asFile.resolve("texts/$id.txt"),
        ).firstOrNull { it.isFile }
        libraries.flatMap { it["licenses"] as List<String> }.distinct().forEach { id ->
            val text = licenseText(id)
            when {
                id !in licenses -> problems += "the license $id has no name in iosApp/licenses/libraries.json"
                text == null -> problems += "the license $id has no text in LICENSES/ or iosApp/licenses/texts/"
                else -> text.copyTo(out.resolve("$id.txt"))
            }
        }

        val notices = (described["notices"] as List<Map<String, Any?>>).mapNotNull { notice ->
            val file = (notice["file"] as String?)?.let { libraryTexts.get().asFile.resolve(it) }
                ?: (notice["license"] as String?)?.let(::licenseText)
            if (file?.isFile != true) {
                problems += "the notice ${notice["name"]} has no text"
                return@mapNotNull null
            }
            Triple(notice["name"] as String, notice["libraries"] as List<String>, file.readText().trim())
        }
        if (problems.isNotEmpty()) throw GradleException("iOS licenses (issue #142):\n- " + problems.joinToString("\n- "))

        val texts = notices.map { it.third }.distinct()
        out.resolve("libraries.json").writeText(
            groovy.json.JsonOutput.toJson(mapOf("libraries" to libraries, "licenses" to licenses.filterKeys { id -> libraries.any { id in (it["licenses"] as List<*>) } }))
        )
        out.resolve("notices.json").writeText(
            groovy.json.JsonOutput.toJson(mapOf(
                "notices" to notices.map { (name, libraries, text) -> mapOf("name" to name, "libraries" to libraries, "text" to texts.indexOf(text)) },
                "texts" to texts,
            ))
        )
    }
}

// The Xcode build copies the output into the app (Compile Kotlin Framework phase).
tasks.register<WriteIosLicenses>("writeIosLicenses") {
    group = "build"
    description = "Writes the data of the iOS licenses screen (issue #142)."
    kotlinLibraries.set(
        configurations.named("iosArm64CompileKlibraries")
            .flatMap { it.incoming.resolutionResult.rootComponent }
            .map { root ->
                // group:module -> version; a platform artifact (`-iosarm64`) counts as its library.
                val found = sortedMapOf<String, String>()
                val seen = mutableSetOf<ResolvedComponentResult>()
                fun walk(component: ResolvedComponentResult) {
                    if (!seen.add(component)) return
                    val id = component.id
                    if (id is ModuleComponentIdentifier) found["${id.group}:${id.module.removeSuffix("-iosarm64")}"] = id.version
                    component.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { walk(it.selected) }
                }
                walk(root)
                found.map { (library, version) -> "$library:$version" }
            }
    )
    val licenses = rootProject.layout.projectDirectory.dir("iosApp/licenses")
    libraryFile.set(licenses.file("libraries.json"))
    libraryTexts.set(licenses)
    packageResolved.set(rootProject.layout.projectDirectory.file("iosApp/iosApp.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved"))
    licenseTexts.set(rootProject.layout.projectDirectory.dir("LICENSES"))
    outputDir.set(layout.buildDirectory.dir("licenses/ios"))
}
