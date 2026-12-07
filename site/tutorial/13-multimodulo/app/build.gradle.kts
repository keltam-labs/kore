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
    implementation("com.gucodero.kore:kore-navigation")
    implementation(project("${project.path.substringBeforeLast(':')}:tasks"))
    implementation(project("${project.path.substringBeforeLast(':')}:network"))
    implementation("io.ktor:ktor-client-cio:${libs.versions.ktor.get()}")
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.kotlinx.coroutines.swing)
    testImplementation(libs.ktor.client.mock)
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
