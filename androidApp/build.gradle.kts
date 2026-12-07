import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    target {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    dependencies {
        implementation(projects.shared)
        implementation(libs.koin.core)
        implementation(libs.koin.android)
        implementation(libs.androidx.activity.compose)
        implementation(libs.compose.uiToolingPreview)
    }
}

android {
    namespace = "com.akrippner.mon.app"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.akrippner.mon.app"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0"
        // The OAuth client id of the server (a "Web application" client) for Sign in with
        // Google. Configuration, never committed: pass -Pmon.googleServerClientId=... or put it in
        // ~/.gradle/gradle.properties. Without it the app offers no Google sign-in.
        resValue(
            "string",
            "mon_google_server_client_id",
            providers.gradleProperty("mon.googleServerClientId").getOrElse(""),
        )
    }
    buildFeatures {
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            // The server a debug build talks to, for local development: pass
            // -Pmon.apiUrl=http://10.0.2.2:8080 (the emulator's name for this computer) or set it
            // in ~/.gradle/gradle.properties. Empty means no server, as in a release build.
            val apiUrl = providers.gradleProperty("mon.apiUrl").getOrElse("")
            // The value goes into generated Java source: reject anything that could break it.
            require(apiUrl.isEmpty() || Regex("""https?://[^\s"\\]+""").matches(apiUrl)) {
                "mon.apiUrl must be a plain http(s) URL such as http://10.0.2.2:8080, without quotes"
            }
            buildConfigField("String", "MON_API_URL", "\"$apiUrl\"")
            // The sign-in without Google, for a local server started with MON_DEV_SIGN_IN=true
            // (ADR 9): pass -Pmon.devSignIn=true. A release build never has it.
            val devSignIn = providers.gradleProperty("mon.devSignIn").getOrElse("false") == "true"
            buildConfigField("boolean", "MON_DEV_SIGN_IN", "$devSignIn")
        }
        getByName("release") {
            isMinifyEnabled = false
            buildConfigField("String", "MON_API_URL", "\"\"")
            buildConfigField("boolean", "MON_DEV_SIGN_IN", "false")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
