"""Aplica el TSV de E3 a las fuentes Kotlin del checkout. Ver doc/estilo.md."""

import argparse
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE_ROOT = re.compile(r"(?:^|/)src/[^/]+/(?:kotlin|java)/")


def apply_fixes(report: Path) -> None:
    edits = {}
    for line in report.read_text(encoding="utf-8").splitlines():
        source, position, text = line.split("\t")
        path = (ROOT / source).resolve(strict=True)
        relative = path.relative_to(ROOT)
        generated = "build" in relative.parts and not SOURCE_ROOT.search(relative.as_posix())
        if generated or path.suffix != ".kt" or not text.endswith(" = "):
            raise ValueError(f"Inserción inválida: {line}")
        offset = int(position)
        by_offset = edits.setdefault(path, {})
        if by_offset.setdefault(offset, text) != text:
            raise ValueError(f"Los targets discrepan en {relative}, offset {offset}")

    # Validar todos los archivos antes de escribir el primero. Kotlin cuenta unidades UTF-16
    # sobre texto con LF. Conservar los finales de línea y el BOM de la fuente al guardarla.
    changes = {}
    for path, by_offset in edits.items():
        if path.stat().st_mtime_ns > report.stat().st_mtime_ns:
            raise ValueError(f"Fuente más reciente que el informe: {path}")
        raw = path.read_bytes()
        encoding = "utf-8-sig" if raw.startswith(b"\xef\xbb\xbf") else "utf-8"
        newline = "\r\n" if b"\r\n" in raw else "\n"
        content = raw.decode(encoding).replace("\r\n", "\n")
        if "\r" in content or content.replace("\n", newline).encode(encoding) != raw:
            raise ValueError(f"Finales de línea inconsistentes en {path}")
        data = bytearray(content.encode("utf-16-le"))
        for offset, text in sorted(by_offset.items(), reverse=True):
            index = offset * 2
            if not 0 <= index < len(data):
                raise ValueError(f"Offset fuera de {path}: {offset}")
            data[index:index] = text.encode("utf-16-le")
        changes[path] = data.decode("utf-16-le").replace("\n", newline).encode(encoding)

    for path, data in changes.items():
        path.write_bytes(data)
    print(f"{sum(map(len, edits.values()))} inserciones en {len(changes)} archivos")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", type=Path)
    apply_fixes(parser.parse_args().report)
