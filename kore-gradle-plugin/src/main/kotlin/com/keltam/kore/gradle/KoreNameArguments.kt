package com.keltam.kore.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFileAttributeView

internal class MigrationModule(
    val directory: File,
    val report: Provider<RegularFile>,
    val sources: ConfigurableFileCollection,
)

@DisableCachingByDefault(because = "Edita las fuentes de los módulos solicitados")
abstract class KoreNameArguments : DefaultTask() {
    @get:Internal
    internal val modules = mutableListOf<MigrationModule>()

    @get:Internal
    abstract val buildDirectories: ConfigurableFileCollection

    @TaskAction
    fun migrate() {
        val reports = modules.mapNotNull { module ->
            val file = module.report.get().asFile
            if (file.exists()) MigrationReport(module.directory, file, module.sources.files) else null
        }
        val count = applyInsertions(reports, buildDirectories.files)
        logger.lifecycle("[Kore] E3: $count inserciones. Ejecuta spotlessApply para dar formato.")
    }
}

internal data class MigrationReport(
    val module: File,
    val file: File,
    val sources: Set<File>,
)

private val insertion = Regex("""(?:[\p{L}_][\p{L}\p{Nd}_]*|`[^`\t\r\n]+`) = """)

private data class Insertion(
    val text: String,
    val report: File,
    val line: Int,
)

internal fun applyInsertions(
    reports: List<MigrationReport>,
    buildDirectories: Set<File>,
    writeTemporary: (File, String) -> Unit = { file, text -> file.writeText(text) },
): Int {
    val builds = buildDirectories.map { it.canonicalFile }
    val edits = mutableMapOf<File, MutableMap<Int, Insertion>>()
    for ((module, report, sources) in reports) {
        val allowed = sources.mapTo(hashSetOf()) { it.canonicalFile }
        report.useLines { lines ->
            lines.forEachIndexed { index, row ->
                fun invalid(): Nothing = throw IllegalArgumentException(
                    "[Kore] Inserción inválida en $report, fila ${index + 1}: $row",
                )
                val fields = row.split('\t')
                if (fields.size != 3 || !insertion.matches(fields[2])) {
                    invalid()
                }
                val (source, position, text) = fields
                val offset = position.toIntOrNull()?.takeIf { it >= 0 } ?: invalid()
                if (source.isBlank() || '\u0000' in source) {
                    invalid()
                }
                val path = module.resolve(source).canonicalFile
                if (path !in allowed || path.extension != "kt" || !path.isFile || builds.any { path.startsWith(it) }) {
                    invalid()
                }
                require(
                    path.lastModified() <= report.lastModified(),
                ) { "[Kore] Fuente más reciente que el informe: $path" }
                val edit = Insertion(text, report, index + 1)
                val previous = edits.getOrPut(path) { mutableMapOf() }.putIfAbsent(offset, edit)
                require(
                    previous == null || previous.text == text,
                ) { "[Kore] Los módulos o targets discrepan en $path, offset $offset" }
            }
        }
    }

    // Validar todos los archivos antes de escribir el primero.
    val changes = edits.mapValues { (path, positions) ->
        val raw = path.readBytes().decodeToString(throwOnInvalidSequence = true)
        val bom = if (raw.startsWith('\uFEFF')) "\uFEFF" else ""
        val newline = if ("\r\n" in raw) "\r\n" else "\n"
        val content = raw.removePrefix(bom).replace("\r\n", "\n")
        require('\r' !in content && bom + content.replace("\n", newline) == raw) {
            "[Kore] Finales de línea inconsistentes en $path"
        }
        // StringBuilder y FIR cuentan unidades UTF-16 sin BOM y con saltos LF.
        val result = StringBuilder(content)
        for ((offset, edit) in positions.toSortedMap(reverseOrder())) {
            require(offset in content.indices && !content[offset].isLowSurrogate()) {
                "[Kore] Offset inválido en ${edit.report}, fila ${edit.line}: $path, offset $offset"
            }
            result.insert(offset, edit.text)
        }
        bom + result.toString().replace("\n", newline)
    }
    // Preparar el lote completo antes de sustituir el primer original. La atomicidad es por archivo.
    val staged = mutableMapOf<File, File>()
    try {
        for ((source, text) in changes) {
            val temporary = Files.createTempFile(source.parentFile.toPath(), ".kore-", ".tmp").toFile()
            staged[source] = temporary
            writeTemporary(temporary, text)
            copyPermissions(source, temporary)
        }
        for ((source, temporary) in staged) {
            Files.move(
                temporary.toPath(),
                source.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    } finally {
        staged.values.forEach { Files.deleteIfExists(it.toPath()) }
    }
    return edits.values.sumOf { it.size }
}

private fun copyPermissions(
    source: File,
    temporary: File,
) {
    val original = source.toPath()
    val target = temporary.toPath()
    val posix = Files.getFileAttributeView(original, PosixFileAttributeView::class.java)
    if (posix != null) {
        Files.setPosixFilePermissions(target, posix.readAttributes().permissions())
    } else {
        val view = AclFileAttributeView::class.java
        val acl = Files.getFileAttributeView(original, view) ?: return
        Files.getFileAttributeView(target, view).acl = acl.acl
    }
}
