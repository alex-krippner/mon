import com.android.build.api.withAndroid
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi

plugins {
    id("mon.kmp.library")
}

kotlin {
    // Sudachi is a JVM library, so both targets share the code that uses it.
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
        commonMain.dependencies {
                implementation(libs.koin.core)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kermit)
                api(projects.core.model)
                implementation(projects.core.packs)
                implementation(projects.core.network)
        }

        val jvmAndAndroidMain by getting {
            dependencies {
                implementation(libs.sudachi.core)
            }
        }

        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
            implementation(libs.kotlinx.serialization.json)
        }
    }
}

// Contract tests read the server's token fixtures from contract/fixtures.
tasks.withType<Test>().configureEach {
    val contract = rootProject.file("contract")
    systemProperty("mon.contract.dir", contract.path)
    // So the tests run again when the contract changes.
    inputs.dir(contract).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("contract")
}
