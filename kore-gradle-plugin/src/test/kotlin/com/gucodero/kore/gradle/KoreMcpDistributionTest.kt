package com.gucodero.kore.gradle

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KoreMcpDistributionTest {
    @Test
    fun givenDistributionTasks_whenChecked_thenTheyAreBlocked() {
        listOf(
            "packageDmg", "packageReleaseMsi", "packageDistributionForCurrentOS", "packageUberJarForCurrentOS",
            "createDistributable", "createReleaseDistributable", "proguardReleaseJars",
            "jsBrowserDistribution", "wasmJsBrowserDistribution", "jsBrowserProductionWebpack",
            "distZip", "distTar", "installDist", "shadowJar", "shadowDistZip", "shadowDistTar", "installShadowDist",
            "assembleRelease", "bundleRelease", "packageRelease", "packageDemoReleaseBundle", "packageReleaseResources",
            "linkReleaseFrameworkIosArm64", "linkReleaseExecutableIosSimulatorArm64",
        ).forEach { assertTrue(isMcpDistributionTask(it), it) }
    }

    @Test
    fun givenDevelopmentTasks_whenChecked_thenTheyRun() {
        listOf(
            "run", "build", "assemble", "assembleDebug", "bundleDebug", "linkDebugFrameworkIosArm64", "desktopTest", "jsBrowserDevelopmentRun", "wasmJsBrowserDevelopmentRun",
            "packageDebugResources", "packageAndroidMainResources", "publishToMavenLocal", "compileKotlinDesktop",
        ).forEach { assertFalse(isMcpDistributionTask(it), it) }
    }
}
