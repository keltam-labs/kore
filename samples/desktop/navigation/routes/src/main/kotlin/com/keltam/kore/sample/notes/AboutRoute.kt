package com.keltam.kore.sample.notes

import com.keltam.kore.Description
import com.keltam.kore.navigation.KoreGuardKey
import kotlinx.serialization.Serializable

/** Destino de «Acerca de» que el host de escritorio abre desde Notas. */
@Serializable
@Description(value = "Consulta el estado del servidor y reinicia las notas.")
public data object AboutRoute

/** Detalle de la sección Acerca de. */
@Serializable
@Description(value = "Explica el servidor del ejemplo de escritorio.")
public data object ServerInfoRoute

/** Permite abrir los detalles cuando el servidor del ejemplo responde. */
public object ServerAvailable : KoreGuardKey
