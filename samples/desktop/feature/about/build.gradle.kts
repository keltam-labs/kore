plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    id("com.gucodero.kore")
}

kotlin {
    jvmToolchain(17)
}

kore {
    compose()
}

dependencies {
    implementation(project(":samples:desktop:core:network"))
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
}
