plugins {
    id("org.jetbrains.kotlin.jvm")
    id("com.google.devtools.ksp")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.gucodero.kore")
}

kotlin {
    jvmToolchain(17)
    sourceSets.named("test") { kotlin.srcDir("../tasks/src/test/kotlin/support") }
}

kore {
    app()
    packageName.set("tutorial")
    compose()
    testing()
}

dependencies {
    implementation(project("${project.path.substringBeforeLast(':')}:tasks"))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.swing)
    testImplementation(project("${project.path.substringBeforeLast(':')}:network"))
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.ktor.serialization.kotlinx.json)
    testImplementation(libs.kotlin.test.junit)
}

compose.desktop {
    application {
        mainClass = "tutorial.MainKt"
    }
}

tasks.test {
    maxParallelForks = 1
}
