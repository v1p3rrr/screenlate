import com.vpr.screenlate.buildlogic.ScreenlateSdk
import com.vpr.screenlate.buildlogic.enableNioDesugaring
import com.vpr.screenlate.buildlogic.disableAnkiDroidLintChecks
plugins {
    alias(libs.plugins.screenlate.android.library)
    alias(libs.plugins.screenlate.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.vpr.screenlate.core.anki"

    defaultConfig {
        ndk {
            abiFilters += ScreenlateSdk.ABIS
        }
        consumerProguardFiles("consumer-rules.pro")
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }
}

dependencies {
    api(project(":core:common"))
    // LGPL-3.0; a thin client of AnkiDroid's content provider.
    implementation(libs.ankidroid.api)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.commons.compress)
    implementation(libs.xz.java)
    testImplementation(libs.mockwebserver)
}

disableAnkiDroidLintChecks()

enableNioDesugaring()
