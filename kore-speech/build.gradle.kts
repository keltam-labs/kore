plugins {
    id("kore.kmp-library")
}

description = "Kore: dictado y turnos de voz multiplataforma"

kotlin {
    applyDefaultHierarchyTemplate()

    sourceSets {
        val webMain = maybeCreate("webMain").apply { dependsOn(getByName("commonMain")) }
        val webTest = maybeCreate("webTest").apply { dependsOn(getByName("commonTest")) }
        getByName("jsMain").dependsOn(webMain)
        getByName("wasmJsMain").dependsOn(webMain)
        getByName("jsTest").dependsOn(webTest)
        getByName("wasmJsTest").dependsOn(webTest)

        val nonWebTest = create("nonWebTest") { dependsOn(getByName("commonTest")) }
        val nonWebTargets = setOf("androidHostTest", "desktopTest", "iosArm64Test", "iosSimulatorArm64Test")
        matching { it.name in nonWebTargets }.configureEach { dependsOn(nonWebTest) }

        commonMain.dependencies {
            api(libs.kotlinx.coroutines.core)
        }
    }
}
