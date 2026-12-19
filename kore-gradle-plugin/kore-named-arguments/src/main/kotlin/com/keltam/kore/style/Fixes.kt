package com.keltam.kore.style

import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

private val insertion = Regex("""(?:[\p{L}_][\p{L}\p{Nd}_]*|`[^`\t\r\n]+`) = """)

private fun isReportRow(line: String): Boolean {
    val fields = line.split('\t')
    return fields.size == 3 &&
        fields[0].endsWith(".kt") &&
        fields[1].toIntOrNull()?.let { it >= 0 } == true &&
        insertion.matches(fields[2])
}

/** Una escritura por compilación. Varios targets pueden comprobar el mismo commonMain en paralelo. */
internal class Fixes(
    private val output: File,
) {
    init {
        require(output.extension == "tsv" && output.canonicalFile.extension == "tsv") {
            "El informe de E3 debe ser un archivo .tsv: $output"
        }
    }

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
                    val report = previous.decodeToString(throwOnInvalidSequence = true)
                    if (report.isNotEmpty()) {
                        val rows = report.removeSuffix("\n").removeSuffix("\r").lineSequence()
                        for (row in rows) {
                            require(isReportRow(row)) { "El archivo no es un informe TSV de E3: $output" }
                            lines.remove(row)
                        }
                        if (lines.isNotEmpty() && !report.endsWith('\n')) {
                            file.writeByte('\n'.code)
                        }
                    }
                    for (line in lines.sorted()) {
                        file.write("$line\n".toByteArray())
                    }
                }
            }
        }
    }
}
