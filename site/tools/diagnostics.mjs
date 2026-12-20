// Build the site catalog from the two processor references.
import { readFileSync, writeFileSync } from 'node:fs';

const output = new URL('../src/data/diagnostics.json', import.meta.url);
function fail(message) {
	throw new Error(`diagnostics: ${message}`);
}

function cells(line) {
	return line.slice(1, -1).split(/(?<!\\)\|/).map((cell) => cell.trim().replaceAll('\\|', '|'));
}

function readTables(file, heading, headers) {
	const lines = readFileSync(new URL(`../../doc/${file}`, import.meta.url), 'utf8').split(/\r?\n/);
	const start = lines.indexOf(heading);
	if (start === -1) fail(`${file}: missing ${heading}`);

	const rows = new Map();
	const anchors = new Set();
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
		if (!line.endsWith('|') || columns.some((cell) => !cell)) fail(`${file}: invalid row: ${line}`);
		if (!severity) {
			if (!group || !headers.includes(columns.join('|'))) fail(`${file}: unexpected header: ${line}`);
			severity = context ? 'warning' : 'error';
			continue;
		}
		if (columns.length !== (severity === 'warning' ? 3 : 2)) fail(`${file}: invalid row: ${line}`);
		if (columns.every((cell) => /^:?-+:?$/.test(cell))) continue;

		// Keep the comment with its row. New diagnostics only need an unused ID.
		const match = /^(.+) <!-- (kore-d\d{4})(?: (kore-[a-f0-9]{12}))? -->$/.exec(message);
		if (!match) fail(`${file}: missing diagnostic ID: ${line}`);
		const [, text, id, legacyAnchor] = match;
		for (const anchor of [id, legacyAnchor].filter(Boolean)) {
			if (anchors.has(anchor)) fail(`${file}: duplicate anchor: ${anchor}`);
			anchors.add(anchor);
		}
		rows.set(id, { id, legacyAnchor, group, severity, message: text, correction, context });
	}
	if (!rows.size) fail(`${file}: no diagnostics found`);
	return rows;
}

const english = readTables('processor.md', '## Errors', ['Message|Fix', 'Message|Fix|When it appears']);
const spanish = readTables('processor.es.md', '## Errores', [
	'Mensaje|Qué hacer', 'Mensaje|Qué hacer|Cuándo sale', 'Diagnóstico|Cómo resolverlo',
]);

const diagnostics = [];
for (const [id, row] of english) {
	const translation = spanish.get(id);
	if (!translation) fail(`processor.es.md: missing ${id}`);
	spanish.delete(id);
	for (const field of ['legacyAnchor', 'message', 'severity']) {
		if (row[field] !== translation[field]) fail(`${id}: ${field} differs between languages`);
	}

	// The site uses Spanish group keys and shares the compiler message across locales.
	const { legacyAnchor, severity, message, correction, context } = row;
	const es = {
		message: message.startsWith('[Kore] ') ? message : `[Kore] ${message}`,
		correction: translation.correction,
		context: translation.context,
	};
	diagnostics.push({ id, legacyAnchor, group: translation.group, severity, es, en: { correction, context } });
}
if (spanish.size) fail(`processor.md: missing ${[...spanish.keys()]}`);

const data = JSON.stringify({ diagnostics }, null, '\t') + '\n';
if (process.argv.includes('--check')) {
	if (readFileSync(output, 'utf8').replaceAll('\r\n', '\n') !== data) fail('Catalog changed. Run npm run diagnostics.');
} else {
	writeFileSync(output, data);
}
console.log(`diagnostics: ${diagnostics.length} messages in the catalog`);
