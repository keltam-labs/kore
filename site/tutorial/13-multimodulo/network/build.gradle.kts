plugins {
    id("org.jetbrains.kotlin.jvm")
    id("com.google.devtools.ksp")
    id("com.gucodero.kore")
}

kotlin {
    jvmToolchain(17)
}

kore {
    ktorfit()
}

dependencies {
    implementation(libs.ktor.client.mock)
}
