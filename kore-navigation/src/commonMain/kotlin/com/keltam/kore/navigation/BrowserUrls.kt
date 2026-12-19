package com.keltam.kore.navigation

internal fun browserBasePath(pathname: String): String = pathname.substringBeforeLast(delimiter = '/') + "/"

internal fun browserInitialBasePath(pathname: String): String =
    // Una URL de entrada como /notes/42 puede ser un enlace directo desde la raíz.
    if (pathname.endsWith(char = '/') || pathname.endsWith(
            suffix = ".html",
            ignoreCase = true,
        ) ||
        pathname.endsWith(
            suffix = ".htm",
            ignoreCase = true,
        )
    ) {
        browserBasePath(pathname = pathname)
    } else {
        "/"
    }

internal fun browserAppUrl(
    base: String,
    pathname: String,
    search: String,
): String = if (pathname.startsWith(prefix = base)) "/" + pathname.removePrefix(prefix = base) + search else "/"
