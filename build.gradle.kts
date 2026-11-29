plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.sqldelight) apply false
    alias(libs.plugins.skie) apply false
    alias(libs.plugins.detekt)
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.roborazzi) apply false
    alias(libs.plugins.aboutlibraries.android) apply false
    alias(libs.plugins.aboutlibraries) apply false
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("config/detekt/detekt.yml"))
    source.setFrom(
        files(
            "shared/src",
            "androidApp/src",
        ),
    )
}

subprojects {
    apply(plugin = "org.jlleitschuh.gradle.ktlint")
    // Generated code (SQLDelight, BuildConfig) is not ours to format.
    tasks.withType<org.jlleitschuh.gradle.ktlint.tasks.BaseKtLintCheckTask>().configureEach {
        exclude { it.file.absolutePath.contains("/build/") }
    }
    tasks.withType<org.jlleitschuh.gradle.ktlint.tasks.KtLintFormatTask>().configureEach {
        exclude { it.file.absolutePath.contains("/build/") }
    }
}

// Design tokens (T060): design/tokens.json → Kotlin and Swift constants. The outputs are checked
// in so either app builds on its own; both builds run this task, and CI fails if they're stale.
abstract class GenerateTokensTask : DefaultTask() {
    @get:InputFile
    abstract val tokens: RegularFileProperty

    @get:OutputFile
    abstract val kotlinOut: RegularFileProperty

    @get:OutputFile
    abstract val swiftOut: RegularFileProperty

    @TaskAction
    fun generate() {
        @Suppress("UNCHECKED_CAST")
        val json = groovy.json.JsonSlurper().parse(tokens.get().asFile) as Map<String, Map<String, Any>>
        val header = "Generated from design/tokens.json by ./gradlew generateTokens. Don't edit."
        val seed = (json.getValue("color")["brandSeed"] as String).removePrefix("#").uppercase()

        fun numbers(group: String) = json.getValue(group).mapValues { (it.value as Number).toInt() }

        @Suppress("UNCHECKED_CAST")
        val type = json.getValue("type").mapValues { it.value as Map<String, Number> }
        val kt = StringBuilder()
        kt.appendLine("// $header")
        kt.appendLine("@file:Suppress(\"MagicNumber\")")
        kt.appendLine()
        kt.appendLine("package app.metime.android.theme")
        kt.appendLine()
        kt.appendLine("import androidx.compose.ui.text.font.FontWeight")
        kt.appendLine("import androidx.compose.ui.unit.dp")
        kt.appendLine("import androidx.compose.ui.unit.sp")
        kt.appendLine()
        kt.appendLine("object Tokens {")
        kt.appendLine("    const val BRAND_SEED: Int = 0xFF$seed.toInt()")
        listOf("spacing" to "Spacing", "radius" to "Radius", "layout" to "Layout").forEach { (group, name) ->
            kt.appendLine()
            kt.appendLine("    object $name {")
            numbers(group).forEach { (k, v) -> kt.appendLine("        val $k = $v.dp") }
            kt.appendLine("    }")
        }
        @Suppress("UNCHECKED_CAST")
        val links = (json.getValue("links") as Map<String, Any>).filterKeys { !it.startsWith("_") }.mapValues { it.value as String }
        kt.appendLine()
        kt.appendLine("    object Links {")
        links.forEach { (k, v) -> kt.appendLine("        const val ${k.camelToUpper()} = \"$v\"") }
        kt.appendLine("    }")
        kt.appendLine()
        kt.appendLine("    object Motion {")
        numbers("motion").forEach { (k, v) -> kt.appendLine("        const val ${k.camelToUpper()}_MS = $v") }
        kt.appendLine("    }")
        kt.appendLine()
        kt.appendLine("    object Type {")
        type.forEach { (k, v) ->
            kt.appendLine("        val ${k}Size = ${v.getValue("size").toInt()}.sp")
            kt.appendLine("        val ${k}Weight = FontWeight(${v.getValue("weight").toInt()})")
        }
        kt.appendLine("    }")
        kt.appendLine("}")
        kotlinOut.get().asFile.apply { parentFile.mkdirs() }.writeText(kt.toString())

        val sw = StringBuilder()
        sw.appendLine("// $header")
        sw.appendLine("import CoreGraphics")
        sw.appendLine()
        sw.appendLine("enum Tokens {")
        sw.appendLine("    static let brandSeed: UInt32 = 0xFF$seed")
        listOf("spacing" to "Spacing", "radius" to "Radius", "layout" to "Layout").forEach { (group, name) ->
            sw.appendLine()
            sw.appendLine("    enum $name {")
            numbers(group).forEach { (k, v) -> sw.appendLine("        static let $k: CGFloat = $v") }
            sw.appendLine("    }")
        }
        sw.appendLine()
        sw.appendLine("    enum Links {")
        links.forEach { (k, v) -> sw.appendLine("        static let $k = \"$v\"") }
        sw.appendLine("    }")
        sw.appendLine()
        sw.appendLine("    enum Motion {")
        numbers("motion").forEach { (k, v) -> sw.appendLine("        static let $k: Double = ${v / 1000.0}") }
        sw.appendLine("    }")
        sw.appendLine("}")
        swiftOut.get().asFile.apply { parentFile.mkdirs() }.writeText(sw.toString())
    }

    private fun String.camelToUpper() = replace(Regex("([a-z])([A-Z])"), "$1_$2").uppercase()
}

val generateTokens =
    tasks.register<GenerateTokensTask>("generateTokens") {
        tokens.set(layout.projectDirectory.file("design/tokens.json"))
        kotlinOut.set(layout.projectDirectory.file("androidApp/src/main/kotlin/app/metime/android/theme/Tokens.kt"))
        swiftOut.set(layout.projectDirectory.file("iosApp/MeTime/Theme/Tokens.swift"))
    }

project(":androidApp").tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(generateTokens) }

// The token generator writes into source folders, so tasks that read sources run after it.
tasks.named("detekt") { dependsOn(generateTokens) }
subprojects {
    tasks.withType<org.jlleitschuh.gradle.ktlint.tasks.BaseKtLintCheckTask>().configureEach { dependsOn(generateTokens) }
    tasks.withType<org.jlleitschuh.gradle.ktlint.tasks.KtLintFormatTask>().configureEach { dependsOn(generateTokens) }
}
