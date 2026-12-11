plugins {
    id("kore.kmp-library")
}

description = "Kore: clientes HTTP y resultados tipados para llamadas de red"

kotlin {
    applyDefaultHierarchyTemplate()
    sourceSets {
        commonMain.dependencies {
            api(project(":kore-annotations"))
            api(project(":kore-output"))
            api(libs.ktor.client.core)
            api(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(libs.ktor.client.mock)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
        }

        val jvmAndroidMain = create("jvmAndroidMain") { dependsOn(getByName("commonMain")) }
        getByName("desktopMain").dependsOn(jvmAndroidMain)
        getByName("androidMain").dependsOn(jvmAndroidMain)
        val jvmAndroidTest = create("jvmAndroidTest") {
            dependsOn(getByName("commonTest"))
            dependencies { implementation(libs.ktor.client.okhttp) }
        }
        getByName("desktopTest").dependsOn(jvmAndroidTest)
        getByName("androidHostTest").dependsOn(jvmAndroidTest)
        val webMain = maybeCreate("webMain").apply { dependsOn(getByName("commonMain")) }
        getByName("jsMain").dependsOn(webMain)
        getByName("wasmJsMain").dependsOn(webMain)
        val webTest = maybeCreate("webTest").apply { dependsOn(getByName("commonTest")) }
        getByName("jsTest").dependsOn(webTest)
        getByName("wasmJsTest").dependsOn(webTest)
        findByName("iosMain")?.dependencies {
            implementation(libs.ktor.client.darwin)
        }
    }
}
