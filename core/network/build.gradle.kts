import com.android.build.api.withAndroid
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.openapitools.generator.gradle.plugin.tasks.GenerateTask

plugins {
    id("mon.kmp.library")
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.openapiGenerator)
}

// The server's published contract (ADR 4) is the source of the API models: they are generated
// from contract/openapi.json on every build and never edited or committed.
val generatedApi = layout.buildDirectory.dir("generated/openapi")

val generateApiModels by tasks.registering(GenerateTask::class) {
    generatorName.set("kotlin")
    library.set("multiplatform")
    inputSpec.set(rootProject.file("contract/openapi.json").path)
    outputDir.set(generatedApi.get().asFile.path)
    packageName.set("com.akrippner.mon.core.network.api")
    modelPackage.set("com.akrippner.mon.core.network.api.model")
    // Models only: the client is MonApi, written by hand on top of Ktor.
    globalProperties.set(mapOf("models" to "", "modelDocs" to "false", "modelTests" to "false"))
    configOptions.set(
        mapOf(
            "sourceFolder" to "src/commonMain/kotlin",
            "enumPropertyNaming" to "UPPERCASE",
            // The API has no dates; this only satisfies the multiplatform generator.
            "dateLibrary" to "string",
        )
    )
    cleanupOutput.set(true)
}

kotlin {
    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("jvmAndAndroid") {
                withJvm()
                withAndroid()
            }
        }
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(generateApiModels.map { generatedApi.get().dir("src/commonMain/kotlin") })
            dependencies {
                implementation(libs.koin.core)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
                api(libs.ktor.client.core)
                implementation(libs.ktor.client.contentNegotiation)
                implementation(libs.ktor.serialization.kotlinxJson)
            }
        }

        val jvmAndAndroidMain by getting {
            dependencies {
                implementation(libs.ktor.client.okhttp)
            }
        }

        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
    }
}

// Contract tests read contract/ (openapi.json, fixtures) from the repository.
tasks.withType<Test>().configureEach {
    val contract = rootProject.file("contract")
    systemProperty("mon.contract.dir", contract.path)
    // So the tests run again when the contract changes.
    inputs.dir(contract).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("contract")
}
