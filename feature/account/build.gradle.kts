plugins {
    id("mon.feature")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(projects.core.account)
            implementation(projects.core.sync)
            implementation(projects.core.data)
            implementation(projects.core.designsystem)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
            implementation(libs.kermit)
        }

        androidMain.dependencies {
            implementation(libs.androidx.credentials)
            implementation(libs.androidx.credentials.playServices)
            implementation(libs.googleid)
        }

        jvmMain.dependencies {
            implementation(libs.kotlinx.serialization.json)
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
