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
        release {
            isMinifyEnabled = false
        }
    }
    buildFeatures {
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/webAssets"))
}

// One source of truth: the dashboard page (backend/static) and the handwritten nudge lines are bundled into
// the app, so the phone and the web demo show the same thing. The app itself needs no server.
val copyWebAssets by tasks.registering(Copy::class) {
    from(rootProject.file("../backend/app/nudge_lines.json"))
    from(rootProject.file("../backend/static")) { into("web") }
    into(layout.buildDirectory.dir("generated/webAssets"))
}
tasks.named("preBuild") { dependsOn(copyWebAssets) }

dependencies {
    testImplementation("junit:junit:4.13.2")
    // Android's org.json is a stub in JVM unit tests; this real one lets the money/split/map tests run there.
    testImplementation("org.json:json:20240303")
}
