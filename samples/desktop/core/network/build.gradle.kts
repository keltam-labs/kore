plugins {
    alias(libs.plugins.kotlin.jvm)
    id("com.gucodero.kore")
}

kotlin {
    jvmToolchain(17)
}

kore {
    ktorfit()
}
