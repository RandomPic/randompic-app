plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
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
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The transport contract suite (issue #74) lives in shared's commonTest, which other modules
    // cannot see: compile its folder as a unit test source here, for NearbyContractTest.
    sourceSets.getByName("test").kotlin.directories += "../shared/src/commonTest/kotlin/com/randompic/transport/contract"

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
            isMinifyEnabled = false
        }
    }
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
tasks.configureEach {
    if (name == "connectedDebugAndroidTest") finalizedBy(printConnectedTestFailures)
}
