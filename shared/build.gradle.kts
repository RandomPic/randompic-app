import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Shared Kotlin Multiplatform module (decision D3): game model, engine, modes,
// network protocol, session controllers and diagnostics. No platform API here:
// platform services are declared as interfaces and implemented by each app.
// iOS targets are added in M2.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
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

// The tests read files outside this module: the protocol vectors (issue #12) and the test
// photo corpus (issue #77). Declare them as inputs, so that a change there runs the tests
// again instead of reusing an up-to-date or cached result.
tasks.withType<Test>().configureEach {
    inputs.dir(rootProject.layout.projectDirectory.dir("protocol/vectors"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
        .withPropertyName("protocolVectors")
    inputs.files(rootProject.layout.projectDirectory.files("testdata").asFileTree)
        .withPathSensitivity(PathSensitivity.RELATIVE)
        .withPropertyName("testData")
}
