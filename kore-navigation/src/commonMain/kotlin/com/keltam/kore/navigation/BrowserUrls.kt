package com.keltam.kore.navigation

internal fun browserBasePath(pathname: String): String = pathname.substringBeforeLast('/') + "/"

internal fun browserInitialBasePath(pathname: String): String =
    // Una URL de entrada como /notes/42 puede ser un enlace directo desde la raíz.
    if (pathname.endsWith('/') || pathname.endsWith(
            ".html",
            ignoreCase = true,
        ) ||
        pathname.endsWith(
            ".htm",
            ignoreCase = true,
        )
    ) {
        browserBasePath(pathname)
    } else {
        "/"
    }

internal fun browserAppUrl(
    base: String,
    pathname: String,
    search: String,
): String = if (pathname.startsWith(base)) "/" + pathname.removePrefix(base) + search else "/"
