package com.keltam.kore.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WakeWordMatcherTest {
    private val matcher = WakeWordMatcher(
        wakeWord = WakeWord(
            greeting = "Oye",
            name = "Luma",
            greetings = setOf("Hola", "Ey"),
            nameVariants = setOf(element = "L"),
            wholePhrases = setOf("Luma", "Lu ma"),
        ),
    )

    @Test
    fun givenVariants_whenMatching_thenAcceptsGreetingAndName() {
        for (text in listOf("¡Oyé, Lúma!", "Hola L", "Eyluma", "Oye-Luma", "oye luna", "hola lum", "oye lumas")) {
            assertNotNull(
                actual = matcher.find(text = text),
                message = text,
            )
        }
        for (text in listOf("hola", "oye lu", "oye lunares", "hola gente", "hola y Luma", "l")) {
            assertNull(
                actual = matcher.find(text = text),
                message = text,
            )
        }
    }

    @Test
    fun givenMultiwordName_whenMatching_thenKeepsTheCommand() {
        val multiword = WakeWordMatcher(
            wakeWord = WakeWord(
                greeting = "Hey",
                name = "Kore Bot",
            ),
        )
        assertEquals(
            expected = WakeWordMatch(),
            actual = multiword.find(text = "Hey Kore Bot"),
        )
        assertEquals(
            expected = WakeWordMatch(command = "open the list"),
            actual = multiword.find(text = "Hey, Kore Bot: open the list"),
        )
        assertEquals(
            expected = WakeWordMatch(command = "open the list"),
            actual = multiword.find(text = "Hey Kora Bot, open the list"),
        )
        assertEquals(
            expected = WakeWordMatch(),
            actual = multiword.find(text = "Kore Bot"),
        )
        assertNull(actual = multiword.find(text = "Hey Kore and Bot"))
        assertNull(actual = multiword.find(text = "Kore Bot, open the list"))
    }

    @Test
    fun givenMultiwordGreeting_whenMatching_thenRequiresConsecutiveWords() {
        val multiword = WakeWordMatcher(
            wakeWord = WakeWord(
                greeting = "Oye amigo",
                name = "Kore Bot",
                nameVariants = setOf(element = "Robot Azul"),
            ),
        )
        assertEquals(
            expected = WakeWordMatch(),
            actual = multiword.find(text = "¡Oyé, amigo Kore Bot!"),
        )
        assertEquals(
            expected = WakeWordMatch(command = "abre la lista"),
            actual = multiword.find(text = "Oye amigo Robot Azul, abre la lista"),
        )
        assertNull(actual = multiword.find(text = "Oye buen amigo Kore Bot"))
    }

    @Test
    fun givenNameWithoutGreeting_whenMatching_thenRequiresTheWholeUtterance() {
        assertEquals(
            expected = WakeWordMatch(),
            actual = matcher.find(text = "¡Luma!"),
        )
        assertEquals(
            expected = WakeWordMatch(),
            actual = matcher.find(text = "Lu-ma."),
        )
        assertNull(actual = matcher.find(text = "Luma responde rápido"))
        assertNull(actual = matcher.find(text = "Hoy hablé con Luma sobre eso"))
        assertNull(actual = matcher.find(text = "Luna"))
    }

    @Test
    fun givenGreetingInTheMiddle_whenMatching_thenPreservesTheFollowingCommand() {
        assertEquals(
            expected = WakeWordMatch(command = "abre mi lista de hoy, por favor"),
            actual = matcher.find(text = "Bueno… oye Luma, abre mi lista de hoy, por favor."),
        )
        assertEquals(
            expected = WakeWordMatch(command = "abre la lista"),
            actual = matcher.find(text = "oyeluma: abre la lista"),
        )
        assertEquals(
            expected = WakeWordMatch(),
            actual = matcher.find(text = "oye luma"),
        )
    }
}
