package com.keltam.kore.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WakeWordMatcherTest {
    private val matcher = WakeWordMatcher(
        WakeWord(
            "Oye",
            "Luma",
            greetings = setOf("Hola", "Ey"),
            nameVariants = setOf("L"),
            wholePhrases = setOf("Luma", "Lu ma"),
        ),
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
    fun givenMultiwordName_whenMatching_thenKeepsTheCommand() {
        val multiword = WakeWordMatcher(WakeWord("Hey", "Kore Bot"))
        assertEquals(WakeWordMatch(), multiword.find("Hey Kore Bot"))
        assertEquals(WakeWordMatch("abre la lista"), multiword.find("Hey, Kore Bot: abre la lista"))
        assertEquals(WakeWordMatch("abre la lista"), multiword.find("Hey Kora Bot, abre la lista"))
        assertEquals(WakeWordMatch(), multiword.find("Kore Bot"))
        assertNull(multiword.find("Hey Kore y Bot"))
        assertNull(multiword.find("Kore Bot, abre la lista"))
    }

    @Test
    fun givenMultiwordGreeting_whenMatching_thenRequiresConsecutiveWords() {
        val multiword = WakeWordMatcher(
            WakeWord(
                "Oye amigo",
                "Kore Bot",
                nameVariants = setOf("Robot Azul"),
            ),
        )
        assertEquals(WakeWordMatch(), multiword.find("¡Oyé, amigo Kore Bot!"))
        assertEquals(WakeWordMatch("abre la lista"), multiword.find("Oye amigo Robot Azul, abre la lista"))
        assertNull(multiword.find("Oye buen amigo Kore Bot"))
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
