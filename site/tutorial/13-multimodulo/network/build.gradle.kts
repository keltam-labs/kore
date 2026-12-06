plugins {
    id("org.jetbrains.kotlin.jvm")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.gucodero.kore")
}

kotlin {
    jvmToolchain(17)
}

kore {
    ktorfit()
}

dependencies {
    implementation("io.ktor:ktor-client-cio:${libs.versions.ktor.get()}")
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
}
