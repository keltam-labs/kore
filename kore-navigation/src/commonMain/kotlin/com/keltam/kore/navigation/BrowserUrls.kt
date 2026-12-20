package com.keltam.kore.navigation

internal fun browserBasePath(pathname: String): String = pathname.substringBeforeLast(delimiter = '/') + "/"

internal fun browserInitialBasePath(pathname: String): String =
    // An incoming URL such as /notes/42 can be a direct link from the root.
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
