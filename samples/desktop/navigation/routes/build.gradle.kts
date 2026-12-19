plugins {
    `java-library`
    alias(libs.plugins.kotlin.jvm)
    id("kore.named-arguments")
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":kore-annotations"))
    implementation(libs.kotlinx.serialization.json)
}
