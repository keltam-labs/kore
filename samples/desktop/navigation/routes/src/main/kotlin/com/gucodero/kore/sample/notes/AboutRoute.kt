package com.gucodero.kore.sample.notes

import kotlinx.serialization.Serializable
import com.gucodero.kore.navigation.KoreGuardKey

/** Destino de «Acerca de» que el host de escritorio abre desde Notas. */
@Serializable
public data object AboutRoute

/** Detalle de la sección Acerca de. */
@Serializable
public data object ServerInfoRoute

/** Permite abrir los detalles cuando el servidor del ejemplo responde. */
public object ServerAvailable : KoreGuardKey
