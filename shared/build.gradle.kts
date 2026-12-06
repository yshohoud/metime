import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.sqldelight)
    alias(libs.plugins.skie)
    // Licences of the core's libraries for the iOS About screen (T084).
    alias(libs.plugins.aboutlibraries)
}

kotlin {
    jvmToolchain(21)

    android {
        namespace = "app.metime.core"
        compileSdk =
            libs.versions.android.compileSdk
                .get()
                .toInt()
        minSdk =
            libs.versions.android.minSdk
                .get()
                .toInt()
    }

    // JVM target exists only for fast, deterministic core tests (research.md R13).
    jvm()

    val xcFramework = XCFramework("MeTimeCore")
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "MeTimeCore"
            isStatic = true
            binaryOption("bundleId", "app.metime.core")
            xcFramework.add(this)
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            // Part of the core's public API (okio.Path in DatabaseDriverFactory, SqlDriver in LibrarySchema).
            api(libs.okio)
            implementation(libs.kermit)
            implementation(libs.material.color.utilities)
            api(libs.sqldelight.runtime)
            implementation(libs.sqldelight.coroutines)
            // Feed reading (feature 005, research R2): a pure-Kotlin pull parser, no DTDs or entities.
            implementation(libs.xmlutil.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            implementation(libs.sqldelight.android.driver)
        }
        iosMain.dependencies {
            implementation(libs.sqldelight.native.driver)
        }
        jvmMain.dependencies {
            implementation(libs.sqldelight.sqlite.driver)
        }
        jvmTest.dependencies {
            // Validates exports against the published JSON Schema (T087).
            implementation(libs.json.schema.validator)
        }
        all {
            languageSettings.optIn("kotlin.uuid.ExperimentalUuidApi")
            languageSettings.optIn("kotlin.time.ExperimentalTime")
        }
    }
}

// Common tests read fixtures from commonTest/resources (feature 003 lookup fixtures). The iOS
// simulator gets the folder through SIMCTL_CHILD_ variables, which simctl passes to the test process.
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest>().configureEach {
    environment(
        "SIMCTL_CHILD_METIME_TEST_RESOURCES",
        layout.projectDirectory
            .dir("src/commonTest/resources")
            .asFile.absolutePath,
    )
}

sqldelight {
    databases {
        create("LibraryDatabase") {
            packageName.set("app.metime.db")
            verifyMigrations.set(true)
            schemaOutputDirectory.set(file("src/commonMain/sqldelight/databases"))
        }
    }
}

// Fixture databases (T034, T116). `generateFixtures` writes library-v{schema version}.db and never
// overwrites one; the 10,000-item sample library is generated on demand for debug builds and
// performance checks, and never shipped in releases.
val jvmTestCompilation = kotlin.jvm().compilations.getByName("test")

fun registerFixtureTask(
    name: String,
    kind: String,
    outputDir: Provider<Directory>,
) = tasks.register<JavaExec>(name) {
    group = "metime"
    dependsOn(jvmTestCompilation.compileTaskProvider)
    classpath(jvmTestCompilation.output.allOutputs, jvmTestCompilation.runtimeDependencyFiles)
    mainClass.set("app.metime.core.fixtures.FixtureMain")
    if (kind == "sample") outputs.file(outputDir.map { it.file("sample-library-10k.db") })
    argumentProviders.add(CommandLineArgumentProvider { listOf(kind, outputDir.get().asFile.absolutePath) })
}

registerFixtureTask(
    "generateFixtures",
    "schema",
    provider { layout.projectDirectory.dir("src/commonTest/resources/fixtures") },
)
registerFixtureTask("generateSampleLibrary", "sample", layout.buildDirectory.dir("fixtures"))
