package com.gucodero.kore

/**
 * Interfaz marcadora para los efectos de UI: lo que el ViewModel le avisa a la UI una sola vez (navegar, devolver
 * un resultado, mover el foco). Lo que se queda a la vista y se cierra (un diálogo, un snackbar) es un
 * [UiSubstate].
 */
public interface UiEffect
