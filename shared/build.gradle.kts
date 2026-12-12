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
