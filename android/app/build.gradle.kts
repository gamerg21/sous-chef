plugins {
    id("com.android.application") version "8.10.1"
    id("org.jetbrains.kotlin.android") version "2.1.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.21"
}

val probeAssets = tasks.register<Sync>("prepareProbe") {
    from("../../scripts/cloudkit-probe") {
        include("index.html", "style.css", "app.mjs", "probe.mjs")
    }
    into(layout.buildDirectory.dir("generated/probeAssets"))
}

val foodAssets = tasks.register<Sync>("prepareFoodStorage") {
    from("../../src/lib/food-storage.json", "../../src/lib/ingredient-words.json")
    into(layout.buildDirectory.dir("generated/foodAssets"))
}

// Keep explicit App Actions in the installed variant, even when the release
// package is also installed. The activity class stays in the base namespace.
val debugActions = tasks.register<Sync>("prepareDebugActions") {
    from("src/main/res") {
        include("xml/shortcuts.xml")
        filter { line: String ->
            line.replace("android:targetPackage=\"com.georgevina.souschef\"",
                "android:targetPackage=\"com.georgevina.souschef.debug\"")
        }
    }
    into(layout.buildDirectory.dir("generated/debugActions"))
}

android {
    namespace = "com.georgevina.souschef"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.georgevina.souschef"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    val cloudRelease = providers.gradleProperty("sousChefCloudKit").orNull == "true"
    buildTypes {
        release {
            buildConfigField("boolean", "CLOUD_TAB", cloudRelease.toString())
            manifestPlaceholders["cloudTabEnabled"] = cloudRelease.toString()
        }

        debug {
            manifestPlaceholders["cloudTabEnabled"] = "true"
            applicationIdSuffix = ".debug"
            buildConfigField("boolean", "CLOUD_TAB", "true")
        }
    }
    // Only the disposable instrumentation target trusts the fixture at
    // 127.0.0.1. No additional trust anchors in debug or release.
    providers.gradleProperty("companionTestCertificate").orNull?.let { path ->
        val certificate = file(path)
        val pem = certificate.readText().trim()
        require(pem.matches(Regex("-----BEGIN CERTIFICATE-----[A-Za-z0-9+/=\\r\\n]+-----END CERTIFICATE-----")))
        val resources = layout.buildDirectory.dir("generated/companionCheck")
        val prepare = tasks.register<Sync>("prepareCompanionCheck") {
            from(certificate) { rename { "companion_loopback.pem" } }
            into(resources.map { it.dir("raw") })
        }
        buildTypes.create("companionCheck") {
            initWith(buildTypes.getByName("debug"))
            applicationIdSuffix = ".companioncheck"
            matchingFallbacks += "debug"
            buildConfigField("boolean", "CLOUD_TAB", "false")
            manifestPlaceholders["cloudTabEnabled"] = "false"
        }
        testBuildType = "companionCheck"
        sourceSets.getByName("companionCheck").apply {
            java.srcDir("src/debug/java")
            res.srcDir(resources)
        }
        tasks.matching { it.name == "preCompanionCheckBuild" }.configureEach { dependsOn(prepare) }
        dependencies.add("companionCheckImplementation", "androidx.compose.ui:ui-test-manifest")
    }

    // Opt in only on a test device. No seed activity in either installed
    // app, and no need to change notification access on a user's kitchen.
    if (providers.gradleProperty("reminderCheck").orNull == "true") {
        buildTypes.create("reminderCheck") {
            initWith(buildTypes.getByName("debug"))
            applicationIdSuffix = ".remindercheck"
            matchingFallbacks += "debug"
            buildConfigField("boolean", "CLOUD_TAB", "false")
            manifestPlaceholders["cloudTabEnabled"] = "false"
        }
        sourceSets.getByName("reminderCheck").java.srcDir("src/release/java")
    }
    sourceSets.getByName("main").assets.srcDir(foodAssets)
    sourceSets.getByName("debug").assets.srcDir(probeAssets)
    sourceSets.getByName("debug").res.srcDir(layout.buildDirectory.dir("generated/debugActions"))
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests.isIncludeAndroidResources = true
}

tasks.matching { it.name == "preDebugBuild" }.configureEach { dependsOn(debugActions) }

kotlin { jvmToolchain(17) }

dependencies {
    val compose = platform("androidx.compose:compose-bom:2025.05.01")
    implementation(compose)
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation("org.jsoup:jsoup:1.21.2")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.google.mlkit:genai-prompt:1.0.0")
    val camera = "1.4.2"
    implementation("androidx.camera:camera-camera2:$camera")
    implementation("androidx.camera:camera-lifecycle:$camera")
    implementation("androidx.camera:camera-view:$camera")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.browser:browser:1.8.0")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("androidx.window:window:1.4.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")

    androidTestImplementation(compose)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    // Compose's transitive Espresso 3.5 calls an input API missing on Android 16.
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// Android merges these directories by path, so explicitly wire the producers.
tasks.named("preBuild") { dependsOn(foodAssets) }
tasks.matching { it.name == "preDebugBuild" }.configureEach { dependsOn(probeAssets) }
