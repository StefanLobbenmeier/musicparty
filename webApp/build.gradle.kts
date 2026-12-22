import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.targets.js.webpack.KotlinWebpack

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

val sentryEntry = layout.projectDirectory.file("webpack/sentry.mjs")

tasks.withType<KotlinWebpack>().configureEach {
    inputs.file(sentryEntry)
    args.addAll(listOf("--env", "sentryEntry=${sentryEntry.asFile.absolutePath}"))
}

kotlin {
    js {
        browser()
        binaries.executable()
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
        binaries.executable()
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":shared"))

            implementation(libs.compose.ui)
        }
        commonTest.dependencies { implementation(libs.kotlin.test) }
        webMain.dependencies {
            implementation(libs.spotify.api)
            npm("jsqr", "1.4.0")
            npm("@sentry/browser", "11.29.0")
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.wrappers.browser)
        }
    }
}
