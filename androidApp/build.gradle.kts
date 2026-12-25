import com.android.build.api.artifact.SingleArtifact
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedArtifactResult
import java.util.TreeSet
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.aboutlibraries.android)
}

// The open source licenses screen (issue #142). The AboutLibraries plugin lists, at build time,
// every library of the variant from its Maven POM, into res/raw/aboutlibraries.json; nothing goes
// on the network (offline mode) and nothing of the plugin ships in the app. A library under a
// license that is not allowed below fails the build. The model, which is no Maven library, is
// declared in licenses/libraries.
aboutLibraries {
    offlineMode = true
    collect {
        configPath = file("licenses")
        fetchRemoteLicense = false
        fetchRemoteFunding = false
    }
    export {
        excludeFields.addAll("developers", "funding", "scm", "description")
    }
    license {
        strictMode = com.mikepenz.aboutlibraries.plugin.StrictMode.FAIL
        allowedLicenses.addAll("Apache-2.0")
        // The Play services libraries (Nearby), under Google's terms, which allow shipping them.
        allowedLicensesMap = mapOf("ASDKL" to listOf("com.google.android.gms"))
    }
}

android {
    namespace = "com.randompic.android"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        // Decision D7: the application id is com.randompic.
        applicationId = "com.randompic"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // The bug report (issue #53, decision D4). The relay's host name and app key are never in
        // the repository: whoever builds a version that can send reports gives both, for example
        // `-PreportRelayHost=… -PreportRelayKey=…`. Without them the app offers no bug report.
        val relayHost = providers.gradleProperty("reportRelayHost").getOrElse("")
        val relayKey = providers.gradleProperty("reportRelayKey").getOrElse("")
        require(relayHost.isEmpty() == relayKey.isEmpty()) { "Give both reportRelayHost and reportRelayKey, or neither." }
        // The host goes in https://<host>/report: an address would silently turn the report off.
        require(relayHost.isEmpty() || Regex("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+").matches(relayHost)) {
            "reportRelayHost is a host name alone, such as reports.example.com."
        }
        buildConfigField("String", "REPORT_RELAY_HOST", "\"$relayHost\"")
        buildConfigField("String", "REPORT_RELAY_KEY", "\"$relayKey\"")
        // Which commit a report comes from: `-PgitSha=$(git rev-parse --short HEAD)`.
        buildConfigField("String", "GIT_SHA", "\"${providers.gradleProperty("gitSha").getOrElse("unknown")}\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The transport contract suite (issue #74) lives in shared's commonTest, which other modules
    // cannot see: compile its folder as a unit test source here, for NearbyContractTest.
    sourceSets.getByName("test").kotlin.directories += "../shared/src/commonTest/kotlin/com/randompic/transport/contract"

    // The classifier report on the test corpus (issue #79): its arithmetic is unit tested, and the
    // instrumented test runs the phone's model on the corpus, packed into the test APK only.
    sourceSets.getByName("test").kotlin.directories += "src/testShared/kotlin"
    sourceSets.getByName("androidTest").kotlin.directories += "src/testShared/kotlin"
    sourceSets.getByName("androidTest").assets.directories += "../testdata"
    // The protocol vectors (issue #12), replayed on the device; on the minified build too (#82).
    sourceSets.getByName("androidTest").assets.directories += "../protocol"

    // Decision D1: `-PpickerOnly` builds the app without any gallery permission, in case Google
    // Play refuses READ_MEDIA_IMAGES; the import then uses the system picker alone.
    if (providers.gradleProperty("pickerOnly").isPresent) {
        listOf("debug", "release").forEach { sourceSets.getByName(it).manifest.srcFile("src/pickerOnly/AndroidManifest.xml") }
    }

    testOptions {
        // Robolectric renders the screens with the app's real resources (issue #75).
        unitTests.isIncludeAndroidResources = true
    }

    buildTypes {
        release {
            // R8 shrinks and obfuscates the release build (issue #82). It also drops the code
            // that nothing in release uses, such as the fake transport of shared/.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // The release build, signed with the debug key so that the CI emulators can install it
        // and start it (issue #82, scripts/smoke-test-minified.sh). Never published.
        create("minified") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
            // Keeps the codec entry points that the instrumented tests call (see the file).
            proguardFile("proguard-minified-tests.pro")
        }
    }

    // `-PandroidTestBuildType=minified` runs the instrumented tests against the minified build,
    // to catch what R8 breaks at run time (issue #82). Debug otherwise.
    testBuildType = providers.gradleProperty("androidTestBuildType").getOrElse("debug")

    // Same code as release: the release twins of the debug-only files.
    sourceSets.getByName("minified").kotlin.directories += "src/release/kotlin"
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.core)
    // Nearby Connections, the Android radio transport (issue #17). Talks only to nearby phones.
    implementation(libs.play.services.nearby)
    // Runs the embedded photo classifier on the phone, without any network use (issue #36).
    implementation(libs.litert) {
        // Model downloads through Google Play (AI packs), which the app never uses: it embeds its
        // model. Without this, it brings Play Asset Delivery and WorkManager, which start with the
        // app and add the WAKE_LOCK and RECEIVE_BOOT_COMPLETED permissions. Only litert-api's
        // AiPackModelProvider refers to it.
        exclude(group = "com.google.android.play", module = "ai-delivery")
    }
    debugImplementation(libs.androidx.compose.ui.tooling)
    // Hosts the activity that the Compose UI tests render screens in (debug builds only).
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    // Maps kotlin.test.Test to JUnit 4 for the transport contract suite compiled from shared.
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // Compose UI and screenshot tests on the JVM (issue #75): Robolectric runs the screens,
    // Roborazzi compares their captures with the references in src/test/screenshots.
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.kotlin.test)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    // Compose UI tests of the game screens, on the CI emulators (issue #18).
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
}

// Screenshot tests (issue #75): by default the unit tests compare each capture with its reference
// in src/test/screenshots and fail on a difference. `-PrecordScreenshots` writes the references
// instead. Set here rather than through Roborazzi's Gradle plugin, which would be a third plugin.
val recordScreenshots = providers.gradleProperty("recordScreenshots").isPresent
tasks.withType<Test>().configureEach {
    systemProperty("roborazzi.test.record", recordScreenshots.toString())
    systemProperty("roborazzi.test.verify", (!recordScreenshots).toString())
    // A changed reference must run the tests again, never reuse a cached result.
    // A file tree, not inputs.dir: the folder does not exist before the first recording.
    inputs.files(fileTree("src/test/screenshots")).withPropertyName("screenshotReferences")
    // Files outside this module that tests read: the store listings, their screenshots and the Play
    // Store icon (StoreListingTest, StoreScreenshotsTest, LauncherIconTest, issue #54), the iOS icon
    // (LauncherIconTest) and the iOS palette (PaletteContrastTest). Without them, a change there
    // reuses old results.
    inputs.files(fileTree("../store") { include("**/*.txt", "**/*.png", "**/*.jpg") }).withPropertyName("storeListings")
    inputs.files("../iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png").withPropertyName("iosIcon")
    inputs.files("../iosApp/iosApp/Screens/Theme.swift").withPropertyName("iosPalette")
    // Agent sessions cannot download the CI test reports: print each failure's full message,
    // which for a screenshot says how much of the image changed.
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

// The CI keeps the instrumented test reports as artifacts, which agent sessions cannot download.
// Print each failure in the build log, where they can read it.
val printConnectedTestFailures = tasks.register("printConnectedTestFailures") {
    val results = layout.buildDirectory.dir("outputs/androidTest-results/connected")
    doLast {
        val failure = Regex("""<testcase name="([^"]+)" classname="([^"]+)"[^>]*>\s*<failure[^>]*>([\s\S]*?)</failure>""")
        results.get().asFile.walkTopDown()
            .filter { it.isFile && it.name.startsWith("TEST-") && it.extension == "xml" }
            .forEach { file ->
                failure.findAll(file.readText()).forEach { match ->
                    val (test, testClass, trace) = match.destructured
                    logger.lifecycle("FAILED ${file.parentFile.name} $testClass.$test\n${trace.take(4000)}")
                }
            }
    }
}
// The classifier report on the corpus (issue #79) is logged by ClassifierCorpusReportTest; the
// test run keeps each test's logcat. Rebuild it, one Markdown and one JSON file per device.
val printClassifierReport = tasks.register("printClassifierReport") {
    val results = layout.buildDirectory.dir("outputs/androidTest-results/connected")
    val reports = layout.buildDirectory.dir("reports/classifier")
    doLast {
        val line = Regex("""ClassifierReport: (md|json)(?: (.*))?$""")
        results.get().asFile.walkTopDown()
            .filter { it.isFile && it.name.startsWith("logcat-") && "ClassifierCorpusReportTest" in it.name }
            .forEach { file ->
                val parts = file.readLines().mapNotNull { line.find(it)?.destructured }
                val markdown = parts.filter { it.component1() == "md" }.joinToString("\n") { it.component2() }
                val json = parts.filter { it.component1() == "json" }.joinToString("") { it.component2() }
                val device = file.parentFile.name
                reports.get().asFile.mkdirs()
                reports.get().file("$device.md").asFile.writeText(markdown)
                reports.get().file("$device.json").asFile.writeText(json)
                logger.lifecycle("BEGIN-CLASSIFIER-REPORT $device\n$markdown\nEND-CLASSIFIER-REPORT")
            }
    }
}
tasks.configureEach {
    if (name == "connectedDebugAndroidTest") finalizedBy(printConnectedTestFailures, printClassifierReport)
    if (name == "connectedMinifiedAndroidTest") finalizedBy(printConnectedTestFailures)
}

// Release checks (issue #82), run by every assembleRelease, so by the CI on each pull request:
// - the permissions of the merged release manifest are exactly those of release-permissions.txt,
//   so a permission that a library adds on its own fails the build;
// - the R8 mapping lists no class of the debug-only packages (fake transport, simulated games).
abstract class VerifyReleaseBuild : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mapping: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val expectedPermissions: RegularFileProperty

    @get:Input
    abstract val forbiddenPackages: ListProperty<String>

    /** Release twins of debug files, which share their package (src/release). */
    @get:Input
    abstract val allowedClasses: ListProperty<String>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun verify() {
        val declared = declaredPermissions()
        val expected = expectedPermissions.get().asFile.readLines()
            .map { it.substringBefore('#').trim().replace(Regex("\\s+"), " ") }
            .filter { it.isNotEmpty() }
            .toSortedSet()
        val problems = mutableListOf<String>()
        (declared - expected).forEach { problems += "Permission not in release-permissions.txt: $it" }
        (expected - declared).forEach { problems += "Permission of release-permissions.txt missing from the manifest: $it" }

        val classes = mapping.get().asFile.useLines { lines ->
            lines.filter { !it.startsWith(" ") && !it.startsWith("#") && " -> " in it }
                .map { it.substringBefore(" -> ") }
                .toList()
        }
        if (classes.none { it.startsWith("com.randompic.") }) {
            problems += "The R8 mapping lists no RandomPic class: is minification on?"
        }
        for (pkg in forbiddenPackages.get()) {
            classes.filter { it.startsWith("$pkg.") && it !in allowedClasses.get() }.forEach { problems += "Debug-only class in the release build: $it" }
        }

        report.get().asFile.writeText(
            (listOf("Permissions:") + declared.map { "  $it" } + listOf("Problems:") + problems.map { "  $it" })
                .joinToString("\n", postfix = "\n"),
        )
        if (problems.isNotEmpty()) {
            throw GradleException("Release checks failed (issue #82):\n" + problems.joinToString("\n") { "- $it" })
        }
    }

    /** "name" or "name maxSdkVersion=N", for each uses-permission of the merged manifest. */
    private fun declaredPermissions(): Set<String> {
        val androidNs = "http://schemas.android.com/apk/res/android"
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val document = factory.newDocumentBuilder().parse(mergedManifest.get().asFile)
        return listOf("uses-permission", "uses-permission-sdk-23").flatMap { tag ->
            val nodes = document.getElementsByTagName(tag)
            (0 until nodes.length).map { index ->
                val element = nodes.item(index) as org.w3c.dom.Element
                val name = element.getAttributeNS(androidNs, "name")
                val maxSdk = element.getAttributeNS(androidNs, "maxSdkVersion")
                val suffix = if (tag == "uses-permission-sdk-23") " sdk23" else ""
                if (maxSdk.isEmpty()) "$name$suffix" else "$name$suffix maxSdkVersion=$maxSdk"
            }
        }.toSortedSet()
    }
}

// The texts the licenses screen shows besides the list (issue #142), as assets under licenses/:
// - the license texts of LICENSES/ at the root of the repository;
// - notices.json, the notices that libraries carry inside their AAR for the code they embed: the
//   Play services index them in third_party_licenses.json and .txt, LiteRT gives one
//   THIRD_PARTY_NOTICE.txt for its native code. Each notice is kept once, with the libraries that
//   carry it, and each text once.
abstract class CollectLicenseAssets : DefaultTask() {
    @get:Internal
    abstract val artifacts: SetProperty<ResolvedArtifactResult>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val artifactFiles: ConfigurableFileCollection

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val licenseTexts: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun collect() {
        val out = outputDir.get().asFile.resolve("licenses")
        out.deleteRecursively()
        out.mkdirs()
        licenseTexts.get().asFile.listFiles { file -> file.extension == "txt" }!!.forEach { it.copyTo(out.resolve(it.name)) }

        // name -> (text -> libraries that carry it), in a stable order.
        val notices = sortedMapOf<String, LinkedHashMap<String, TreeSet<String>>>()
        fun add(name: String, text: String, library: String) {
            notices.getOrPut(name) { LinkedHashMap() }.getOrPut(text.trim()) { TreeSet() }.add(library)
        }
        artifacts.get().sortedBy { it.id.componentIdentifier.displayName }.forEach { artifact ->
            val id = artifact.id.componentIdentifier
            val library = if (id is ModuleComponentIdentifier) "${id.group}:${id.module}" else return@forEach
            ZipFile(artifact.file).use { zip ->
                val index = zip.getEntry("third_party_licenses.json")
                val texts = zip.getEntry("third_party_licenses.txt")
                if (index != null && texts != null) {
                    val bytes = zip.getInputStream(texts).readBytes()
                    @Suppress("UNCHECKED_CAST")
                    val ranges = groovy.json.JsonSlurper().parse(zip.getInputStream(index)) as Map<String, Map<String, Int>>
                    ranges.forEach { (name, range) ->
                        val start = range.getValue("start")
                        add(name, String(bytes, start, range.getValue("length"), Charsets.UTF_8), library)
                    }
                }
                // One notice for the libraries of a group: LiteRT gives the same in each of its two.
                zip.getEntry("THIRD_PARTY_NOTICE.txt")?.let { add(id.group, zip.getInputStream(it).readBytes().toString(Charsets.UTF_8), library) }
            }
        }
        // Each text once: most notices are the same Apache license.
        val texts = notices.values.flatMap { it.keys }.distinct()
        val list = notices.flatMap { (name, byText) ->
            byText.map { (text, libraries) -> mapOf("name" to name, "libraries" to libraries.toList(), "text" to texts.indexOf(text)) }
        }
        out.resolve("notices.json").writeText(groovy.json.JsonOutput.toJson(mapOf("notices" to list, "texts" to texts)))
    }
}

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar(Char::uppercase)
        val aars = variant.runtimeConfiguration.incoming.artifactView {
            attributes { attribute(Attribute.of("artifactType", String::class.java), "aar") }
            // Only the AARs: a JAR library has no AAR to give, and is left out of this view.
            lenient(true)
        }.artifacts
        val collect = tasks.register<CollectLicenseAssets>("collect${name}LicenseAssets") {
            artifacts.set(aars.resolvedArtifacts)
            artifactFiles.from(aars.artifactFiles)
            licenseTexts.set(rootProject.layout.projectDirectory.dir("LICENSES"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(collect, CollectLicenseAssets::outputDir)
    }
    onVariants(selector().withBuildType("release")) { variant ->
        val verify = tasks.register<VerifyReleaseBuild>("verifyReleaseBuild") {
            group = "verification"
            description = "Checks the permissions and the absence of debug code in the release build (issue #82)."
            mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
            mapping.set(variant.artifacts.get(SingleArtifact.OBFUSCATION_MAPPING_FILE))
            expectedPermissions.set(layout.projectDirectory.file("release-permissions.txt"))
            forbiddenPackages.set(listOf("com.randompic.transport.fake", "com.randompic.android.simulation", "com.randompic.app.simulation"))
            allowedClasses.set(listOf("com.randompic.android.simulation.SimulatedGamesFactoryKt"))
            report.set(layout.buildDirectory.file("reports/release-checks.txt"))
        }
        tasks.matching { it.name == "assemble${variant.name.replaceFirstChar(Char::uppercase)}" }
            .configureEach { dependsOn(verify) }
    }
}
