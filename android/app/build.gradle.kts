plugins {
    id("com.android.application")
}

android {
    namespace = "com.trackr.app"
    compileSdk = 35

    defaultConfig {
        // New ID: the older app (com.upi.budget.tracker) is on the Play Store and must not clash.
        applicationId = "com.trackr.app"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        debug {
            // Phone reaches the laptop backend through `adb reverse tcp:8000 tcp:8000`.
            buildConfigField("String", "BACKEND_URL", "\"http://localhost:8000\"")
        }
        release {
            isMinifyEnabled = false
            val url = (project.findProperty("trackrBackendUrl") as String?) ?: "https://trackr.example.invalid"
            buildConfigField("String", "BACKEND_URL", "\"$url\"")
        }
    }
    buildFeatures {
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/nudgeAssets"))
}

// One source of truth for the handwritten backup nudge lines: the backend's JSON is bundled into the app.
val copyNudgeLines by tasks.registering(Copy::class) {
    from(rootProject.file("../backend/app/nudge_lines.json"))
    into(layout.buildDirectory.dir("generated/nudgeAssets"))
}
tasks.named("preBuild") { dependsOn(copyNudgeLines) }

dependencies {
    testImplementation("junit:junit:4.13.2")
}
