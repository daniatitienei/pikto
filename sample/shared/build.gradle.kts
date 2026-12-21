import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

/**
 * The published version, read from `gradle.properties` so this file cannot drift from the
 * artifacts it documents.
 *
 * The Pikto dependencies below are the real Maven coordinates, exactly as anyone else would write
 * them, so this module can be lifted out of the repo and built on its own. Inside the repo,
 * `settings.gradle.kts` substitutes the local projects for them, so CI compiles the sample against
 * source and any API change that breaks it fails the build immediately.
 */
val piktoVersion: String = providers.gradleProperty("VERSION_NAME").get()

kotlin {
    android {
        namespace = "pikto.sample.shared"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()

        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
    }

    // One framework holding the whole Compose UI. `iosApp` links against it and calls
    // MainViewController(); there is no other Swift.
    val frameworkName = "ComposeApp"
    iosArm64 { binaries.framework { baseName = frameworkName; isStatic = true } }
    iosSimulatorArm64 { binaries.framework { baseName = frameworkName; isStatic = true } }

    sourceSets {
        commonMain.dependencies {
            api("io.github.daniatitienei:pikto-core:$piktoVersion")
            implementation("io.github.daniatitienei:pikto-images:$piktoVersion")
            implementation("io.github.daniatitienei:pikto-video:$piktoVersion")

            api(libs.compose.runtime)
            api(libs.compose.ui)
            implementation(libs.compose.foundation)
            // Its own catalog version: material3 has been versioned apart from Compose
            // Multiplatform before, even though 1.13.0 lines up with it.
            implementation(libs.compose.material3)
            implementation(libs.kotlinx.coroutines.core)
        }
    }
}
