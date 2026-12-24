plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
    // Open-source licences, generated from the dependency graph at build time (T081).
    alias(libs.plugins.aboutlibraries.android)
}

kotlin {
    jvmToolchain(21)
}

android {
    namespace = "app.metime.android"
    compileSdk {
        version =
            release(
                libs.versions.android.compileSdk
                    .get()
                    .toInt(),
            ) { minorApiLevel = 2 }
    }

    defaultConfig {
        // Interim identifier; changes before the first store release (plan.md Open Decisions).
        applicationId = "com.shohoud.metime"
        minSdk =
            libs.versions.android.minSdk
                .get()
                .toInt()
        targetSdk =
            libs.versions.android.targetSdk
                .get()
                .toInt()
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Sentry DSN (T078): from the SENTRY_DSN_ANDROID CI secret or an untracked
        // ~/.gradle/gradle.properties entry, never from the repository (Constitution X). Empty means
        // no diagnostics SDK at all.
        val sentryDsn =
            providers
                .environmentVariable("SENTRY_DSN_ANDROID")
                .orElse(providers.gradleProperty("metime.sentryDsn.android"))
                .getOrElse("")
        buildConfigField("String", "SENTRY_DSN", "\"$sentryDsn\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Release code, measured by the startup benchmark (T103). Never shipped: it adds a setup
        // screen that loads the sample library, and is signed with the debug key.
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    sourceSets {
        // The benchmark build uses the release hooks (no debug menu) plus its own setup screen, and
        // the sample pictures, so scrolling is measured with pictures (feature 002 T038).
        getByName("benchmark").kotlin.srcDir("src/release/kotlin")
        getByName("benchmark").kotlin.srcDir("src/samplePictures/kotlin")
        getByName("debug").kotlin.srcDir("src/samplePictures/kotlin")
        getByName("release").kotlin.srcDir("src/releaseOnly/kotlin")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    testOptions {
        animationsDisabled = false
        // Robolectric screenshot tests (T054) need the app's resources.
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.navigation.suite)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.process)
    implementation(libs.androidx.core)
    implementation(libs.core.splashscreen)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.sentry.android.core)
    implementation(libs.aboutlibraries.compose.m3)
    implementation(libs.paging.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)
    implementation(libs.work.runtime)
    implementation(libs.androidx.browser) // Custom Tabs: the in-app browser (feature 004, research R2)
    implementation(libs.androidx.webkit) // addWebMessageListener for the embed viewer (research R4)
    // Feature 005 (research R9): episodes play in a MediaSessionService with ExoPlayer, streamed through OkHttp.
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.ui) // PlayerView for video episodes
    implementation(libs.media3.inspector) // Feature 007: music files' tags (MetadataRetriever)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.mockwebserver)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.compose.ui.test.junit4.accessibility)
    androidTestImplementation(libs.espresso.intents)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.mockwebserver)
    androidTestImplementation(libs.work.testing)
}

/**
 * Debug builds bundle the 10,000-item sample library and its pictures (feature 002 R12) for the
 * debug menu and performance checks (T034, T051). Release builds never include them (Constitution X;
 * T105 checks).
 */
abstract class SampleLibraryAssetsTask : DefaultTask() {
    @get:InputFile
    abstract val sample: RegularFileProperty

    @get:InputDirectory
    abstract val pictures: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = outputDir.get().asFile.apply { mkdirs() }
        sample.get().asFile.copyTo(File(out, "sample-library-10k.db"), overwrite = true)
        val pictureDir = File(out, "sample-pictures").apply { mkdirs() }
        pictures.get().asFile.listFiles { f -> f.extension == "jpg" }.orEmpty().forEach {
            it.copyTo(File(pictureDir, it.name), overwrite = true)
        }
    }
}

val sampleLibraryAssets =
    tasks.register<SampleLibraryAssetsTask>("sampleLibraryAssets") {
        dependsOn(":shared:generateSampleLibrary")
        sample.set(rootProject.layout.projectDirectory.file("shared/build/fixtures/sample-library-10k.db"))
        pictures.set(rootProject.layout.projectDirectory.dir("design/sample-pictures"))
    }

androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(sampleLibraryAssets, SampleLibraryAssetsTask::outputDir)
    }
    onVariants(selector().withBuildType("benchmark")) { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(sampleLibraryAssets, SampleLibraryAssetsTask::outputDir)
    }
}

// The Accessibility Test Framework (T055) brings in full Guava, whose empty `listenablefuture`
// placeholder conflicts with the app's. The test APK runs against the app's classes, so the
// placeholder isn't needed there.
configurations.matching { it.name.endsWith("AndroidTestRuntimeClasspath") }.configureEach {
    exclude(group = "com.google.guava", module = "listenablefuture")
}

// androidx.test 1.7 needs concurrent-futures 1.2; the app's runtime (which the test APK must
// match) would otherwise resolve 1.1.
dependencies {
    constraints {
        implementation("androidx.concurrent:concurrent-futures:1.2.0") {
            because("the instrumented tests' androidx.test 1.7 requires it")
        }
    }
}

roborazzi {
    // Approved baselines live in the repository (T054); record with ./gradlew recordRoborazziDebug.
    outputDir.set(file("src/test/screenshots"))
}
