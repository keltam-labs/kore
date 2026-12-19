package com.keltam.kore.style

import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

/** Una escritura por compilación. Varios targets pueden comprobar el mismo commonMain en paralelo. */
internal class Fixes(
    private val output: File,
) {
    private val lines = ConcurrentHashMap.newKeySet<String>()

    fun add(
        path: String,
        offset: Int,
        name: String,
    ) {
        lines.add("$path\t$offset\t$name = ")
    }

    fun flush() {
        output.absoluteFile.parentFile.mkdirs()
        // FileLock coordina procesos, pero falla si otro classloader de la misma JVM ya tiene el lock.
        synchronized(output.canonicalPath.intern()) {
            RandomAccessFile(output, "rw").use { file ->
                file.channel.lock().use {
                    val previous = ByteArray(file.length().toInt())
                    file.readFully(previous)
                    previous.decodeToString().lineSequence().forEach(lines::remove)
                    for (line in lines.sorted()) {
                        file.write("$line\n".toByteArray())
                    }
                }
            }
        }
    }
}
