plugins {
    id("org.jetbrains.kotlin.jvm")
    id("com.google.devtools.ksp")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.gucodero.kore")
}

kotlin {
    jvmToolchain(17)
}

kore {
    app()
    packageName.set("tutorial")
    compose()
    testing()
}

dependencies {
    implementation(project("${project.path.substringBeforeLast(':')}:tasks"))
    implementation(compose.desktop.currentOs)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.swing)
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
