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

/** Apariencia de los componentes por defecto del chat. */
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
        /** Elige la variante clara u oscura según el sistema. */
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

/** Textos visibles y etiquetas de accesibilidad de los componentes por defecto. */
public data class AgentChatStrings(
    val title: String = "Chat del agente",
    val empty: String = "Escribe un mensaje para empezar.",
    val waiting: String = "Esperando respuesta…",
    val approval: String = "Se requiere tu confirmación",
    val approve: String = "Aprobar",
    val reject: String = "Rechazar",
    val input: String = "Mensaje",
    val send: String = "Enviar",
    val cancel: String = "Cancelar",
    val error: String = "Error del agente",
    val pending: String = "Pendiente",
    val running: String = "En ejecución",
    val succeeded: String = "Completada",
    val failed: String = "Fallida",
    val denied: String = "Rechazada",
    val cancelled: String = "Cancelada",
    val open: String = "Abrir chat",
    val restore: String = "Restaurar burbuja del chat",
    val minimize: String = "Minimizar chat",
    val expand: String = "Expandir a panel",
    val collapse: String = "Volver a la burbuja",
    val close: String = "Cerrar chat",
    val dockLeft: String = "Anclar a la izquierda",
    val dockRight: String = "Anclar a la derecha",
    val moveUp: String = "Subir burbuja",
    val moveDown: String = "Bajar burbuja",
    val bubbleLabel: String = "Chat",
    val startDictation: String = "Iniciar dictado",
    val stopDictation: String = "Detener dictado",
    val enableVoiceMode: String = "Activar modo voz",
    val disableVoiceMode: String = "Desactivar modo voz",
    val voicePreparing: String = "Preparando voz…",
    val voiceListening: String = "Escuchando…",
    val voiceTranscribing: String = "Transcribiendo…",
    val voicePaused: String = "Modo voz en pausa",
    val voicePermissionDenied: String = "Permiso de micrófono denegado",
    val voiceNoMicrophone: String = "Micrófono no disponible",
    val voiceNoSpeech: String = "No se reconoció voz",
    val voiceUnsupportedLanguage: String = "Idioma de voz no admitido",
    val voiceUnavailable: String = "Reconocimiento de voz no disponible",
    val voiceFailed: String = "Falló el reconocimiento de voz",
)
