// Genera el catálogo del sitio a partir de las tablas de doc/procesador.md.
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';

const source = new URL('../../doc/procesador.md', import.meta.url);
const output = new URL('../src/data/diagnostics.json', import.meta.url);
const diagnostics = [];
const notes = Object.create(null);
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
		notes[group] = [];
		severity = undefined;
		continue;
	}
	if (!line.startsWith('|')) {
		if (group) notes[group].push(line);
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

	const fullMessage = message.startsWith('[Kore] ') ? message : `[Kore] ${message}`;
	// El ancla deriva del mensaje, sin depender del orden, grupo o corrección.
	const hash = createHash('sha256').update(fullMessage.replaceAll('`', '')).digest('hex').slice(0, 12);
	const anchor = `kore-${hash}`;
	if (anchors.has(anchor)) fail(`ancla duplicada para ${fullMessage}`);
	anchors.add(anchor);
	diagnostics.push({ message: fullMessage, correction, group, severity, anchor, ...(context && { context }) });
}

if (!diagnostics.length) fail('no se encontraron diagnósticos');
const groupNotes = Object.fromEntries(Object.entries(notes).flatMap(([name, lines]) => {
	const prose = lines.join('\n').trim();
	return prose ? [[name, prose.split(/\n{2,}/).map((paragraph) => paragraph.replaceAll('\n', ' '))]] : [];
}));
const data = JSON.stringify({ source: 'doc/procesador.md', notes: groupNotes, diagnostics }, null, '\t') + '\n';
if (process.argv.includes('--check')) {
	if (readFileSync(output, 'utf8').replaceAll('\r\n', '\n') !== data) fail('el catálogo cambió. Ejecuta npm run diagnostics.');
} else {
	writeFileSync(output, data);
}
console.log(`diagnostics: ${diagnostics.length} mensajes en el catálogo`);
