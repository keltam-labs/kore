package com.gucodero.kore.agent.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.gucodero.kore.agent.LlmClient
import com.gucodero.kore.driver.KoreDriver
import com.gucodero.kore.navigation.KoreNavigation
import com.gucodero.kore.speech.FakeSpeechRecognizer
import com.gucodero.kore.speech.SpeechEvent
import com.gucodero.kore.speech.VoiceModePhase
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
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val speech = FakeSpeechRecognizer(endsWithUtterance = true)
        val chat = AgentChatViewModel(
            SavedStateHandle(),
            KoreDriver(KoreNavigation(), """{"modules":[]}"""),
            LlmClient { error("La frase rechazada no debe llegar al modelo") },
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
                speech.emit(SpeechEvent.Final("Consulta"))
                runCurrent()

                assertEquals(2, speech.listenCount)
                speech.emit(SpeechEvent.Listening)
                runCurrent()
                assertEquals(VoiceModePhase.Listening, chat.uiState.voice.mode)
                assertTrue(chat.uiState.items.isEmpty())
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
