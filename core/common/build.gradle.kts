import com.vpr.screenlate.buildlogic.allowReleaseDiagnosticsFromProperty

plugins {
    alias(libs.plugins.screenlate.android.library)
    alias(libs.plugins.screenlate.hilt)
}

android {
    namespace = "com.vpr.screenlate.core.common"
}

allowReleaseDiagnosticsFromProperty()

dependencies {
    api(libs.kotlinx.coroutines.android)
    api(libs.okhttp)
    implementation(libs.androidx.datastore.preferences)
    testImplementation(libs.icu4j)
    testImplementation(libs.mockwebserver)
}
