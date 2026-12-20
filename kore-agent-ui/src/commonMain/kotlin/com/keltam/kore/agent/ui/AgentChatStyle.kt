package com.keltam.kore.agent.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Appearance of the default chat components. */
public data class AgentChatStyle(
    val surface: Color = Color(color = 0xFFF8FAFC),
    val text: Color = Color(color = 0xFF182536),
    val secondaryText: Color = Color(color = 0xFF485C72),
    val accent: Color = Color(color = 0xFF254F82),
    val onAccent: Color = Color.White,
    val container: Color = Color(color = 0xFFE8EEF6),
    val error: Color = Color(color = 0xFF9D2637),
    val body: TextStyle = TextStyle(
        fontSize = 15.sp,
        lineHeight = 21.sp,
    ),
    val title: TextStyle = TextStyle(
        fontSize = 17.sp,
        fontWeight = FontWeight.Bold,
    ),
    val code: TextStyle = TextStyle(
        fontSize = 14.sp,
        fontFamily = FontFamily.Monospace,
    ),
    val shape: Shape = RoundedCornerShape(size = 16.dp),
    val controlShape: Shape = RoundedCornerShape(size = 10.dp),
    val padding: Dp = 12.dp,
    val gap: Dp = 8.dp,
    val controlSize: Dp = 48.dp,
) {
    public companion object {
        /** Selects the light or dark variant based on the system setting. */
        @Composable
        public fun system(): AgentChatStyle = if (isSystemInDarkTheme()) {
            AgentChatStyle(
                surface = Color(color = 0xFF152131),
                text = Color(color = 0xFFF0F5FC),
                secondaryText = Color(color = 0xFFC3D1E4),
                accent = Color(color = 0xFFB5D4FF),
                onAccent = Color(color = 0xFF132B49),
                container = Color(color = 0xFF24354B),
                error = Color(color = 0xFFFFA9B3),
            )
        } else {
            AgentChatStyle()
        }
    }
}

/** Visible text and accessibility labels for the default components. */
public data class AgentChatStrings(
    val title: String = "Agent chat",
    val empty: String = "Type a message to get started.",
    val waiting: String = "Waiting for a response…",
    val approval: String = "Your confirmation is required",
    val approve: String = "Approve",
    val reject: String = "Reject",
    val input: String = "Message",
    val send: String = "Send",
    val cancel: String = "Cancel",
    val error: String = "Agent error",
    val pending: String = "Pending",
    val running: String = "Running",
    val succeeded: String = "Completed",
    val failed: String = "Failed",
    val denied: String = "Rejected",
    val cancelled: String = "Cancelled",
    val open: String = "Open chat",
    val restore: String = "Restore chat bubble",
    val minimize: String = "Minimize chat",
    val expand: String = "Expand to panel",
    val collapse: String = "Return to bubble",
    val close: String = "Close chat",
    val dockLeft: String = "Dock left",
    val dockRight: String = "Dock right",
    val moveUp: String = "Move bubble up",
    val moveDown: String = "Move bubble down",
    val bubbleLabel: String = "Chat",
    val startDictation: String = "Start dictation",
    val stopDictation: String = "Stop dictation",
    val enableVoiceMode: String = "Enable voice mode",
    val disableVoiceMode: String = "Disable voice mode",
    val voicePreparing: String = "Preparing voice…",
    val voiceListening: String = "Listening…",
    val voiceTranscribing: String = "Transcribing…",
    val voicePaused: String = "Voice mode paused",
    val voicePermissionDenied: String = "Microphone permission denied",
    val voiceNoMicrophone: String = "Microphone unavailable",
    val voiceNoSpeech: String = "No speech detected",
    val voiceUnsupportedLanguage: String = "Unsupported speech language",
    val voiceUnavailable: String = "Speech recognition unavailable",
    val voiceFailed: String = "Speech recognition failed",
)
