package com.keltam.kore

/**
 * Marks visuals outside the theme, such as a map, barcode or user-selected color. Use the narrowest applicable scope
 * and explain in [reason] why the component needs its own values.
 */
@Target(AnnotationTarget.FILE, AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class OutsideTheme(
    public val reason: String,
)
