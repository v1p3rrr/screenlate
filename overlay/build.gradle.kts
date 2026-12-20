import com.vpr.screenlate.buildlogic.allowReleaseDiagnosticsFromProperty
import com.vpr.screenlate.buildlogic.disableAnkiDroidLintChecks
import com.vpr.screenlate.buildlogic.enableNioDesugaring
plugins {
    alias(libs.plugins.screenlate.android.library)
    alias(libs.plugins.screenlate.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.vpr.screenlate.overlay"
}

allowReleaseDiagnosticsFromProperty()
enableNioDesugaring()

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:ocr"))
    implementation(project(":core:photos"))
    implementation(project(":dictionary:api"))
    implementation(project(":core:anki"))
    implementation(project(":core:media"))
    implementation(project(":core:translate"))
    implementation(project(":core:ai"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.webkit)
    // The app provides the renderer's render.js to the lookup page; the page tests need its assets too.
    androidTestImplementation(project(":dictionary:render-yomitan"))
    testImplementation(libs.mockwebserver)
}

disableAnkiDroidLintChecks()
