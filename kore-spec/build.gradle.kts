plugins {
    id("kore.kmp-library")
    alias(libs.plugins.kotlin.serialization)
}

description = "Kore: typed model and JSON codec for the Kore spec"

kotlin {
    sourceSets {
        commonTest.get().kotlin.srcDir(rootProject.file("kore-spec/src/testFixtures/kotlin"))
        commonMain.dependencies {
            api(libs.kotlinx.serialization.json)
        }
    }
}

tasks.named("desktopTest") {
    inputs.file(rootProject.file("cli/kore-spec.schema.json"))
    inputs.dir(rootProject.file("cli/testdata"))
    inputs.dir(rootProject.file("kore-compiler/src/test/resources/spec"))
}
