package com.keltam.kore.driver

import com.keltam.kore.KoreInternalApi
import com.keltam.kore.navigation.KoreHostKey
import com.keltam.kore.navigation.MainHost

@OptIn(KoreInternalApi::class)
internal suspend fun KoreDriver.host(name: String?): KoreHostKey {
    if (name == null) {
        return MainHost
    }
    return navigation.activeHosts().singleOrNull { driverName(host = it) == name }
        ?: throw KoreDriverException(
            code = KoreDriverErrorCode.UnknownHost,
            message = "Host '$name' is unavailable or its name is ambiguous",
        )
}

@OptIn(KoreInternalApi::class)
internal suspend fun KoreDriver.driverName(host: KoreHostKey): String? {
    host.serialName?.let { return it }
    for ((route, graph) in navigation.routeGraphs()) {
        val declaration = graphDeclaration(route = route) ?: continue
        val name = when (host) {
            graph.host -> declaration.host
            graph.compactHost -> declaration.compactHost
            else -> continue
        }
        if (name != null && '.' in name) {
            return name
        }
    }
    return host.qualifiedHostName()
}
