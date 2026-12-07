import assert from 'node:assert/strict';
import { readFile, readdir } from 'node:fs/promises';
import { relative, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

test('los índices para agentes incluyen todas las páginas publicadas', async () => {
	const dist = new URL('../dist/', import.meta.url);
	const [index, full, files] = await Promise.all([
		readFile(new URL('llms.txt', dist), 'utf8'),
		readFile(new URL('llms-full.txt', dist), 'utf8'),
		readdir(dist, { recursive: true, withFileTypes: true }),
	]);
	const origin = 'https://gucodero.github.io/kore/';
	const pages = files.filter((file) => file.isFile() && file.name === 'index.html');
	assert.ok(pages.length > 1);
	for (const page of pages) {
		const slug = relative(fileURLToPath(dist), page.parentPath).split(sep).join('/');
		const url = slug ? `${origin}${slug}/` : origin;
		assert.ok(index.includes(`](${url}): `), `Falta ${url} en llms.txt`);
		assert.ok(full.includes(`URL: ${url}\n\n`), `Falta ${url} en llms-full.txt`);
	}
	assert.match(full, /fun dispatchTasksViewModelIntent/);
	assert.doesNotMatch(index, /\/muestra\//);
});
