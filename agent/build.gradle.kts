// The agent layer: runtime adapter, tools, registry, approvals, sessions. It depends on
// :core and :data and never on a feature, the UI or the navigation, which the build enforces.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "ir.shopmanager.agent"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core"))
    api(project(":data"))

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.datetime)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    // KMP Agent Runtime (MIT): resolved from the included build at third_party/kmp-agent-runtime.
    implementation("cc.noharry:agent-runtime")
    implementation("cc.noharry:agent-kit")

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
