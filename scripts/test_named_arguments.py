import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

import named_arguments


class NamedArgumentsTest(unittest.TestCase):
    def setUp(self):
        directory = TemporaryDirectory(dir=Path.cwd())
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name).resolve()
        root = patch.object(named_arguments, "ROOT", self.root)
        root.start()
        self.addCleanup(root.stop)
        self.report = self.root / "e3.tsv"

    def source(self, directory, data=b"f(1)"):
        path = self.root / "module" / directory / "Example.kt"
        path.parent.mkdir(parents=True)
        path.write_bytes(data)
        return path

    def apply(self, *rows):
        self.report.write_text("".join(f"{row}\n" for row in rows), encoding="utf-8")
        named_arguments.apply_fixes(self.report)

    def test_build_packages(self):
        for directory in (
            "src/main/kotlin/com/x/build",
            "src/commonMain/kotlin/com/x/build/generated",
            "src/main/java/com/x/build",
        ):
            with self.subTest(directory=directory):
                path = self.source(directory)
                self.apply(f"{path}\t2\titem = ")
                self.assertEqual(path.read_bytes(), b"f(item = 1)")

    def test_generated_output(self):
        path = self.source("build/generated/ksp")
        with self.assertRaisesRegex(ValueError, "Inserción inválida"):
            self.apply(f"{path}\t2\titem = ")
        self.assertEqual(path.read_bytes(), b"f(1)")

    def test_utf16_offset_preserves_bom_and_crlf(self):
        path = self.source("src/main/kotlin", "// 😀\r\nf(1)\r\n".encode("utf-8-sig"))
        self.apply(f"{path}\t8\titem = ")
        self.assertEqual(path.read_bytes(), "// 😀\r\nf(item = 1)\r\n".encode("utf-8-sig"))

    def test_duplicate_rows(self):
        path = self.source("src/commonMain/kotlin")
        row = f"{path}\t2\titem = "
        self.apply(row, row)
        self.assertEqual(path.read_bytes(), b"f(item = 1)")

    def test_conflicting_targets_leave_all_files_unchanged(self):
        first = self.source("src/main/kotlin")
        shared = self.source("src/commonMain/kotlin")
        with self.assertRaisesRegex(ValueError, "targets discrepan"):
            self.apply(f"{first}\t2\tx = ", f"{shared}\t2\ty = ", f"{shared}\t2\tz = ")
        for path in (first, shared):
            self.assertEqual(path.read_bytes(), b"f(1)")
