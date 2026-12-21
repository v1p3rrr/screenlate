import com.vpr.screenlate.buildlogic.enableNioDesugaring

plugins {
    alias(libs.plugins.screenlate.android.library)
    alias(libs.plugins.screenlate.hilt)
    alias(libs.plugins.screenlate.room)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.vpr.screenlate.dictionary.api"
}

enableNioDesugaring()

dependencies {
    api(project(":core:common"))
    api(libs.kotlinx.serialization.json)
    api(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    testImplementation(libs.mockwebserver)
}

// CatalogFileTest reads the catalog files directly; a changed catalog reruns the tests.
tasks.withType<Test>().configureEach {
    inputs.dir("src/main/assets/catalog").withPathSensitivity(PathSensitivity.RELATIVE)
}
