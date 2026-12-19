plugins {
    alias(libs.plugins.kotlin.jvm)
    id("kore.named-arguments")
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    id("com.keltam.kore")
}

kotlin {
    jvmToolchain(17)
}

kore {
    compose()
    networking()
}

dependencies {
    implementation(project(":kore-navigation"))
    implementation(project(":samples:desktop:navigation:routes"))
    implementation(project(":samples:desktop:core:network"))
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
}
