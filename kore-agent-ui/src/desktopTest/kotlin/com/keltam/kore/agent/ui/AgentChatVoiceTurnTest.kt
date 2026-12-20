package com.keltam.kore.agent.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.keltam.kore.agent.LlmClient
import com.keltam.kore.driver.KoreDriver
import com.keltam.kore.navigation.KoreNavigation
import com.keltam.kore.speech.FakeSpeechRecognizer
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.VoiceModePhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AgentChatVoiceTurnTest {
    @Test
    fun givenAnOccupiedSessionMutex_whenVoiceCannotStartATurn_thenResumesListening() = runTest {
        Dispatchers.setMain(dispatcher = StandardTestDispatcher(scheduler = testScheduler))
        val speech = FakeSpeechRecognizer(endsWithUtterance = true)
        val chat = AgentChatViewModel(
            savedStateHandle = SavedStateHandle(),
            driver = KoreDriver(
                navigation = KoreNavigation(),
                specJson = """{"modules":[]}""",
            ),
            llm = LlmClient { error(message = "The rejected phrase must never reach the model") },
            config = null,
            speechRecognizer = speech,
        )
        try {
            val mutexField = AgentChatViewModel::class.java.getDeclaredField("sessionMutex")
            mutexField.isAccessible = true
            val mutex = mutexField.get(chat) as Mutex
            mutex.lock()
            try {
                chat.enableVoiceMode()
                runCurrent()
                speech.emit(event = SpeechEvent.Final(text = "Query"))
                runCurrent()

                assertEquals(
                    expected = 2,
                    actual = speech.listenCount,
                )
                speech.emit(event = SpeechEvent.Listening)
                runCurrent()
                assertEquals(
                    expected = VoiceModePhase.Listening,
                    actual = chat.uiState.voice.mode,
                )
                assertTrue(actual = chat.uiState.items.isEmpty())
            } finally {
                mutex.unlock()
            }
        } finally {
            chat.viewModelScope.cancel()
            runCurrent()
            Dispatchers.resetMain()
        }
    }
}
