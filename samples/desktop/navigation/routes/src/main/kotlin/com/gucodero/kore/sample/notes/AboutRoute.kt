package com.gucodero.kore.sample.notes

import kotlinx.serialization.Serializable

/** Destino de «Acerca de» que el host de escritorio abre desde Notas. */
@Serializable
public data object AboutRoute

/** Detalle de la sección Acerca de. */
@Serializable
public data object ServerInfoRoute
