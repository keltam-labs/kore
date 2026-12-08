package com.gucodero.kore

import com.gucodero.kore.navigation.NavCommand
import kotlin.time.Duration

/**
 * Resultado de un despacho esperado, con el estado y las emisiones atribuidas a la acción.
 *
 * @property state estado del ViewModel al terminar la acción o al vencer el plazo.
 * @property effects efectos capturados en el dispatcher de la acción, en orden de emisión. Un efecto enviado tras
 * saltar explícitamente a otro dispatcher (por ejemplo, `withContext(Dispatchers.Main)`) llega a su consumidor
 * habitual, pero queda fuera del resultado. Al volver al dispatcher de la acción se reanuda la captura.
 * @property navigationCommands órdenes encoladas por la acción en orden de emisión.
 * @property error fallo al decodificar, validar o ejecutar, o vencimiento del plazo.
 */
@KoreInternalApi
public data class KoreDispatchResult(
    public val state: UiState,
    public val effects: List<UiEffect>,
    public val navigationCommands: List<NavCommand>,
    public val error: Throwable?,
)

/** Venció el plazo para esperar el resultado del despacho. */
@KoreInternalApi
public class KoreDispatchTimeoutException(
    public val timeout: Duration,
    /** Indica que la cola ya había empezado a atender el intent al vencer el plazo. */
    public val started: Boolean,
) : IllegalStateException(
    if (started) "El despacho no terminó en $timeout" else "El despacho no empezó en $timeout",
)
