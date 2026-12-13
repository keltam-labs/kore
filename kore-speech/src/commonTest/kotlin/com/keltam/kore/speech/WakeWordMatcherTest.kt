package com.keltam.kore.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WakeWordMatcherTest {
    private val matcher = WakeWordMatcher(
        WakeWord("Oye", "Luma", greetings = setOf("Hola", "Ey"), nameVariants = setOf("L"), wholePhrases = setOf("Luma", "Lu ma")),
    )

    @Test
    fun givenVariants_whenMatching_thenAcceptsGreetingAndName() {
        for (text in listOf("¡Oyé, Lúma!", "Hola L", "Eyluma", "Oye-Luma", "oye luna", "hola lum", "oye lumas")) {
            assertNotNull(matcher.find(text), text)
        }
        for (text in listOf("hola", "oye lu", "oye lunares", "hola gente", "hola y Luma", "l")) {
            assertNull(matcher.find(text), text)
        }
    }

    @Test
    fun givenNameWithoutGreeting_whenMatching_thenRequiresTheWholeUtterance() {
        assertEquals(WakeWordMatch(), matcher.find("¡Luma!"))
        assertEquals(WakeWordMatch(), matcher.find("Lu-ma."))
        assertNull(matcher.find("Luma responde rápido"))
        assertNull(matcher.find("Hoy hablé con Luma sobre eso"))
        assertNull(matcher.find("Luna"))
    }

    @Test
    fun givenGreetingInTheMiddle_whenMatching_thenPreservesTheFollowingCommand() {
        assertEquals(
            WakeWordMatch("abre mi lista de hoy, por favor"),
            matcher.find("Bueno… oye Luma, abre mi lista de hoy, por favor."),
        )
        assertEquals(WakeWordMatch("abre la lista"), matcher.find("oyeluma: abre la lista"))
        assertEquals(WakeWordMatch(), matcher.find("oye luma"))
    }
}
