package com.vpr.screenlate.buildlogic

import com.android.build.api.dsl.CommonExtension
import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.getByType

val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

/**
 * The AnkiDroid API library ships lint checks written for AnkiDroid's own code base. Call from modules that
 * have it on the classpath; elsewhere the issue ids are unknown to lint.
 */
fun Project.disableAnkiDroidLintChecks() {
    extensions.getByType<CommonExtension>().lint.disable += listOf(
        "DuplicateCrowdInStrings",
        "DirectSystemCurrentTimeMillisUsage",
        "DirectDateInstantiation",
    )
}

/**
 * When `-Pscreenlate.diagnostics` is passed (for example for minified diagnostic Dev builds), release variants
 * compile `src/debug/java` instead of `src/release/java` so diagnostics remain available without duplicating code.
 */
fun Project.allowReleaseDiagnosticsFromProperty() {
    if (!providers.gradleProperty("screenlate.diagnostics").isPresent) return
    val release = extensions.getByType<CommonExtension>().sourceSets.getByName("release")
    release.java.directories.clear()
    release.java.directories.add("src/debug/java")
    release.kotlin.directories.clear()
    release.kotlin.directories.add("src/debug/java")
}

fun VersionCatalog.library(alias: String): Provider<MinimalExternalModuleDependency> =
    findLibrary(alias).orElseThrow { IllegalArgumentException("Unknown library alias: $alias") }

/** Backports the NIO types used by the archive reader on Android 7. */
fun Project.enableNioDesugaring() {
    extensions.getByType<CommonExtension>().compileOptions.isCoreLibraryDesugaringEnabled = true
    dependencies.add("coreLibraryDesugaring", libs.library("android-desugar-nio"))
}
