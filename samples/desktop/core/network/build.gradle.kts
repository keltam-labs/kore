plugins {
    alias(libs.plugins.kotlin.jvm)
    id("kore.named-arguments")
    id("com.keltam.kore")
}

kotlin {
    jvmToolchain(17)
}

kore {
    networking()
}

dependencies {
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
}
