package com.keltam.kore.gradle

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class KoreNameArgumentsTest {
    @get:Rule
    val module = TemporaryFolder()

    @Test
    fun mergesTargetsAndKeepsUtf16OffsetsBomAndCrLf() {
        val source = module.newFolder("src", "commonMain", "kotlin", "build").resolve("Example.kt")
        source.writeText("\uFEFF// 😀\r\nf(1, 2)\r\n")
        val report = module.newFile("fix.tsv")
        report.writeText("$source\t8\tx = \n$source\t11\ty = \n$source\t8\tx = \n")
        assertEquals(2, applyInsertions(listOf(MigrationReport(module.root, report, setOf(source))), emptySet()))
        assertEquals("\uFEFF// 😀\r\nf(x = 1, y = 2)\r\n", source.readText())
    }

    @Test
    fun cleansUpPartialWritesWithoutReplacingAnyOriginal() {
        val first = module.newFile("First.kt").apply { writeText("f(1)") }
        val second = module.newFile("Second.kt").apply { writeText("f(2)") }
        val report = module.newFile("fix.tsv")
        report.writeText("$first\t2\tx = \n$second\t2\tx = \n")
        val reports = listOf(MigrationReport(module.root, report, setOf(first, second)))
        val originals = module.root.listFiles()!!.toSet()
        var writes = 0
        assertFailsWith<IOException> {
            applyInsertions(reports, emptySet()) { temporary, text ->
                if (++writes == 2) {
                    temporary.writeText(text.take(1))
                    throw IOException("Escritura incompleta")
                }
                temporary.writeText(text)
            }
        }
        assertEquals(2, writes)
        assertEquals("f(1)", first.readText())
        assertEquals("f(2)", second.readText())
        assertEquals(originals, module.root.listFiles()!!.toSet())
    }

    @Test
    fun preservesPosixPermissionsWhenReplacingSource() {
        val source = module.newFile("Example.kt").apply { writeText("f(1)") }
        val path = source.toPath()
        val view = Files.getFileAttributeView(path, PosixFileAttributeView::class.java) ?: return
        val permissions = PosixFilePermissions.fromString("rwxr-----")
        view.setPermissions(permissions)
        val report = module.newFile("fix.tsv").apply { writeText("$source\t2\tx = \n") }
        applyInsertions(listOf(MigrationReport(module.root, report, setOf(source))), emptySet())
        assertEquals("f(x = 1)", source.readText())
        assertEquals(permissions, Files.getPosixFilePermissions(path))
    }

    @Test
    fun refusesConflictsAndInvalidSourcesBeforeWriting() {
        val first = module.newFile("First.kt")
        val second = module.newFile("Second.kt")
        val generated = module.newFolder("build", "src", "main", "kotlin").resolve("Generated.kt")
        val files = listOf(first, second, generated)
        files.forEach { it.writeText("f(1)") }
        val report = module.newFile("fix.tsv")

        fun invalid(row: String): String {
            report.writeText("$first\t2\tx = \n$second\t2\ty = \n$row\n")
            val error = assertFailsWith<IllegalArgumentException> {
                applyInsertions(
                    listOf(MigrationReport(module.root, report, files.toSet())),
                    setOf(module.root.resolve("build")),
                )
            }
            files.forEach { assertEquals("f(1)", it.readText()) }
            return error.message.orEmpty()
        }
        assertContains(invalid("$second\t2\tz = "), "$second, offset 2")
        invalid("$generated\t2\tx = ")
        assertContains(invalid("$second\t40\tz = "), "[Kore] Offset inválido en $report, fila 3:")
        invalid("${module.newFile("Unlisted.kt")}\t0\tx = ")
        for (row in listOf("truncada", "$second\tno\tx = ", "$second\t2\tz = \textra")) {
            assertContains(invalid(row), "[Kore] Inserción inválida en $report, fila 3:")
        }
        invalid("../Outside.kt\t2\tx = ")
    }

    @Test
    fun validatesSharedSourcesAcrossModulesBeforeWritingOnce() {
        val shared = module.newFile("Shared.kt").apply { writeText("f(1)") }
        val generated = module.newFolder("other", "build").resolve("Generated.kt").apply { writeText("f(1)") }
        val builds = setOf(generated.parentFile)
        val reports = listOf("first", "second").map { name ->
            val directory = module.newFolder(name)
            val report = directory.resolve("fix.tsv").apply { writeText("../Shared.kt\t2\tx = \n") }
            MigrationReport(directory, report, setOf(shared, generated))
        }
        val second = reports.last().file
        second.appendText("$generated\t2\tx = \n")
        assertFailsWith<IllegalArgumentException> { applyInsertions(reports, builds) }
        second.writeText("$shared\t2\ty = \n")
        assertFailsWith<IllegalArgumentException> { applyInsertions(reports, builds) }
        assertEquals("f(1)", shared.readText())
        second.writeText("$shared\t2\tx = \n")
        assertEquals(1, applyInsertions(reports, builds))
        assertEquals("f(x = 1)", shared.readText())
    }
}
