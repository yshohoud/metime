plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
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
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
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
    implementation(libs.core.splashscreen)
    implementation(libs.kotlinx.coroutines.android)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
    testImplementation(libs.androidx.test.ext.junit)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.compose.ui.test.junit4.accessibility)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
}

/**
 * Debug builds bundle the 10,000-item sample library for the debug menu and performance checks
 * (T034, T051). Release builds never include it (Constitution X; T105 checks).
 */
abstract class SampleLibraryAssetsTask : DefaultTask() {
    @get:InputFile
    abstract val sample: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = outputDir.get().asFile.apply { mkdirs() }
        sample.get().asFile.copyTo(File(out, "sample-library-10k.db"), overwrite = true)
    }
}

val sampleLibraryAssets =
    tasks.register<SampleLibraryAssetsTask>("sampleLibraryAssets") {
        dependsOn(":shared:generateSampleLibrary")
        sample.set(rootProject.layout.projectDirectory.file("shared/build/fixtures/sample-library-10k.db"))
    }

androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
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
