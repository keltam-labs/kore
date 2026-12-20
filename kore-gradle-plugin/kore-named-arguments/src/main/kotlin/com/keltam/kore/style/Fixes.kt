package com.keltam.kore.style

import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

private val insertion = Regex("""(?:[\p{L}_][\p{L}\p{Nd}_]*|`[^`\t\r\n]+`) = """)

private fun isReportRow(line: String): Boolean {
    val fields = line.split('\t')
    return fields.size == 3 && fields[0].endsWith(".kt") && fields[1].toIntOrNull()?.let { it >= 0 } == true &&
        insertion.matches(fields[2])
}

/** Write once per compilation. Several targets may check the same commonMain in parallel. */
internal class Fixes(
    private val output: File,
) {
    init {
        require(output.extension == "tsv" && output.canonicalFile.extension == "tsv") {
            "The E3 report must be a .tsv file: $output"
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
        // FileLock coordinates processes but fails if another class loader in the same JVM holds the lock.
        synchronized(output.canonicalPath.intern()) {
            RandomAccessFile(output, "rw").use { file ->
                file.channel.lock().use {
                    val previous = ByteArray(file.length().toInt())
                    file.readFully(previous)
                    val report = previous.decodeToString(throwOnInvalidSequence = true)
                    if (report.isNotEmpty()) {
                        val rows = report.removeSuffix("\n").removeSuffix("\r").lineSequence()
                        for (row in rows) {
                            require(isReportRow(row)) { "Not an E3 TSV report: $output" }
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
