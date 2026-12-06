package com.gucodero.kore.compiler

import com.gucodero.kore.compiler.model.ApiSpec
import com.gucodero.kore.compiler.model.KoreManifestSpec
import com.gucodero.kore.compiler.model.KtorfitManifestSpec
import com.gucodero.kore.compiler.model.KtorfitRequirement
import com.gucodero.kore.compiler.model.KtorfitWiring
import com.gucodero.kore.compiler.model.KtorfitWiring.Problem
import com.gucodero.kore.compiler.model.ProvidedInstance
import com.squareup.kotlinpoet.ClassName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** La validación de Ktorfit, sin compilar: qué instancias hay, qué piden las `@Api` y dónde. */
class KtorfitWiringTest {

    private val defaultInstance = ProvidedInstance(name = null, origin = "app.net.apiKtorfit")
    private val authInstance = ProvidedInstance(name = "auth", origin = "app.net.authKtorfit")

    @Test
    fun givenDefaultAndNamedApis_whenBothInstancesExist_thenNoProblems() {
        val problems = KtorfitWiring.checkApp(listOf(defaultInstance, authInstance), listOf(api("NotesApi"), api("SessionApi", "auth")), emptyList())

        assertTrue(problems.isEmpty(), problems.toString())
    }

    @Test
    fun givenApiAskingForUnknownName_whenAppChecks_thenThatInstanceIsMissing() {
        val problems = KtorfitWiring.checkApp(listOf(defaultInstance, authInstance), listOf(api("SessionApi", "root")), emptyList())

        assertEquals(listOf<Problem>(Problem.MissingInstance(KtorfitRequirement("app.api.SessionApi", "root"), module = null)), problems)
    }

    @Test
    fun givenDefaultApi_whenNoDefaultInstance_thenDefaultIsMissing() {
        val problems = KtorfitWiring.checkApp(listOf(authInstance), listOf(api("NotesApi")), emptyList())

        assertEquals(listOf<Problem>(Problem.MissingInstance(KtorfitRequirement("app.api.NotesApi", null), module = null)), problems)
    }

    @Test
    fun givenTwoDefaultsAndTwoWithSameName_whenFeatureChecks_thenReportsBoth() {
        val otherDefault = ProvidedInstance(null, "app.net.otherKtorfit")
        val authAgain = ProvidedInstance("auth", "app.net.authAgain")

        val problems = KtorfitWiring.checkFeature(listOf(defaultInstance, otherDefault, authInstance, authAgain))

        assertEquals(
            listOf(
                Problem.MultipleDefaults(listOf("app.net.apiKtorfit", "app.net.otherKtorfit")),
                Problem.DuplicateName("auth", listOf("app.net.authKtorfit", "app.net.authAgain")),
            ),
            problems,
        )
    }

    @Test
    fun givenFeatureWithApisButNoInstances_whenChecked_thenNoProblemsAndRecordsWhatItNeeds() {
        val apis = listOf(api("NotesApi"), api("SessionApi", "auth"))

        assertTrue(KtorfitWiring.checkFeature(emptyList()).isEmpty())
        assertEquals(
            listOf(KtorfitRequirement("app.api.NotesApi", null), KtorfitRequirement("app.api.SessionApi", "auth")),
            KtorfitWiring.requirementsOf(emptyList(), apis),
        )
    }

    @Test
    fun givenFeatureDeclaringTheInstanceItUses_whenRequirementsComputed_thenAsksForNothing() {
        assertTrue(KtorfitWiring.requirementsOf(listOf(authInstance), listOf(api("SessionApi", "auth"))).isEmpty())
    }

    @Test
    fun givenAppWithInstancesAndFeatureNeedingThem_whenAppChecks_thenNoProblems() {
        val manifest = manifest("NotesKore", required = listOf(KtorfitRequirement("app.notes.NotesApi", null)))

        assertTrue(KtorfitWiring.checkApp(listOf(defaultInstance, authInstance), emptyList(), listOf(manifest)).isEmpty())
    }

    @Test
    fun givenFeatureNeedingInstanceNobodyDeclares_whenAppChecks_thenMissingInThatFeature() {
        val requirement = KtorfitRequirement("app.maps.MapsApi", "maps")
        val manifest = manifest("MapsKore", required = listOf(requirement))

        val problems = KtorfitWiring.checkApp(listOf(defaultInstance), emptyList(), listOf(manifest))

        assertEquals(listOf<Problem>(Problem.MissingInstance(requirement, manifest.module.canonicalName)), problems)
    }

    @Test
    fun givenAppApiUsingFeatureInstance_whenAppChecks_thenFindsIt() {
        val manifest = manifest("MapsKore", provided = listOf("maps"))

        assertTrue(KtorfitWiring.checkApp(listOf(defaultInstance), listOf(api("MapsApi", "maps")), listOf(manifest)).isEmpty())
    }

    @Test
    fun givenAppAndFeatureDeclaringSameInstances_whenAppChecks_thenReportsThemRepeated() {
        val manifest = manifest("NotesKore", provided = listOf(null, "auth"))

        val problems = KtorfitWiring.checkApp(listOf(defaultInstance, authInstance), emptyList(), listOf(manifest))

        assertEquals(
            listOf(
                Problem.MultipleDefaults(listOf("app.net.apiKtorfit", "app.f.NotesKore")),
                Problem.DuplicateName("auth", listOf("app.net.authKtorfit", "app.f.NotesKore")),
            ),
            problems,
        )
    }

    @Test
    fun givenFeatureWithoutKtorfit_whenAppChecks_thenItAddsNothing() {
        assertTrue(KtorfitWiring.checkApp(emptyList(), emptyList(), listOf(KoreManifestSpec(ClassName("app.f", "PlainKore")))).isEmpty())
    }

    private fun manifest(entry: String, provided: List<String?> = emptyList(), required: List<KtorfitRequirement> = emptyList()) =
        KoreManifestSpec(ClassName("app.f", entry), KtorfitManifestSpec(provided, required))

    private fun api(name: String, ktorfit: String? = null) = ApiSpec(ClassName("app.api", name), ktorfit)
}
