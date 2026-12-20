// Genera el catálogo del sitio a partir de las tablas de doc/procesador.md.
import { readFileSync, writeFileSync } from 'node:fs';

const translations = new URL('../../doc/diagnostics.en.json', import.meta.url);
const source = new URL('../../doc/procesador.md', import.meta.url);
const output = new URL('../src/data/diagnostics.json', import.meta.url);
const english = new Map(Object.entries(JSON.parse(readFileSync(translations, 'utf8'))));
const diagnostics = [];
const anchors = new Set();
function fail(message) {
	throw new Error(`diagnostics: ${message}`);
}

function cells(line) {
	return line.slice(1, -1).split(/(?<!\\)\|/).map((cell) => cell.trim().replaceAll('\\|', '|'));
}

const lines = readFileSync(source, 'utf8').split(/\r?\n/);
const start = lines.indexOf('## Errores');
if (start === -1) fail('falta la sección «Errores» en doc/procesador.md');

let group = '';
let severity;
for (const raw of lines.slice(start + 1)) {
	const line = raw.trim();
	if (line.startsWith('## ')) break;
	if (line.startsWith('### ')) {
		group = line.slice(4).replaceAll('`', '');
		severity = undefined;
		continue;
	}
	if (!line.startsWith('|')) {
		severity = undefined;
		continue;
	}
	const columns = cells(line);
	const [message, correction, context] = columns;
	if (!line.endsWith('|') || columns.some((cell) => !cell)) fail(`fila inválida: ${line}`);
	if (!severity) {
		if (!group || !['Mensaje', 'Diagnóstico'].includes(message)
			|| !['Qué hacer', 'Cómo resolverlo'].includes(correction)
			|| (columns.length !== 2 && (columns.length !== 3 || context !== 'Cuándo sale'))) {
			fail(`cabecera inesperada: ${line}`);
		}
		severity = context ? 'warning' : 'error';
		continue;
	}
	if (columns.length !== (severity === 'warning' ? 3 : 2)) fail(`fila inválida: ${line}`);
	if (columns.every((cell) => /^:?-+:?$/.test(cell))) continue;

	// El comentario viaja con la fila. Los diagnósticos nuevos solo necesitan un id libre.
	const match = /^(.+) <!-- (kore-d\d{4})(?: (kore-[a-f0-9]{12}))? -->$/.exec(message);
	if (!match) fail(`falta el identificador del diagnóstico: ${line}`);
	const [, text, id, legacyAnchor] = match;
	for (const anchor of [id, legacyAnchor].filter(Boolean)) {
		if (anchors.has(anchor)) fail(`ancla duplicada: ${anchor}`);
		anchors.add(anchor);
	}
	const es = { message: text.startsWith('[Kore] ') ? text : `[Kore] ${text}`, correction, ...(context && { context }) };
	const en = english.get(id);
	if (english.has(id)) {
		if (!en || typeof en !== 'object' || Array.isArray(en) || Object.entries(en).some(([key, value]) =>
			!Object.hasOwn(es, key) || typeof value !== 'string' || !value.trim())) fail(`traducción inválida: ${id}`);
		english.delete(id);
	}
	diagnostics.push({ id, legacyAnchor, group, severity, es, en });
}

if (english.size) fail(`traducciones sin diagnóstico: ${[...english.keys()]}`);
if (!diagnostics.length) fail('no se encontraron diagnósticos');
const data = JSON.stringify({ diagnostics }, null, '\t') + '\n';
if (process.argv.includes('--check')) {
	if (readFileSync(output, 'utf8').replaceAll('\r\n', '\n') !== data) fail('el catálogo cambió. Ejecuta npm run diagnostics.');
} else {
	writeFileSync(output, data);
}
console.log(`diagnostics: ${diagnostics.length} mensajes en el catálogo`);
