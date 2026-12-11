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
	for (const guide of ['resultado', 'coordinacion', 'red']) {
		assert.ok(index.includes(`](${origin}guias/${guide}/): `));
	}
	assert.ok(index.includes(`](${origin}tutorial/12-red/): `));
	assert.doesNotMatch(index, /\/guias\/ktorfit\/|\/tutorial\/12-ktorfit\//);
	for (const output of [index, full]) {
		assert.doesNotMatch(output, /\/guias\/migracion-0-9\//);
	}
	assert.match(full, /Licencia comercial de Kore/);
	assert.doesNotMatch(full, /viewModel\.initialize\(\)|@KoreModuleHint|https:\/\/github\.com\/gucodero\/kore\//);
	assert.doesNotMatch(index, /\/muestra\//);
});

test('llms-full conserva código, filas y enlaces de la documentación', async () => {
	const full = await readFile(new URL('../dist/llms-full.txt', import.meta.url), 'utf8');
	assert.ok(full.includes([
		'import com.gucodero.kore.gradle.KoreLayer',
		'import com.gucodero.kore.gradle.KoreModuleCheck',
		'',
		'kore {',
		'    layer(KoreLayer.Ui)',
	].join('\n')));
	assert.ok(full.includes([
		'Pieza | Dónde va | Motivo',
		'Crear y listar notas | Feature notes | Es una capacidad completa, con reglas y datos propios.',
		'Editar el título de una nota | Paquete de notes | Usa los mismos modelos y contratos de notas.',
	].join('\n')));
	assert.ok(full.includes(
		'[credenciales de GitHub Packages](https://gucodero.github.io/kore/tutorial/01-instalacion/#credenciales-de-github-packages)',
	));
	assert.doesNotMatch(full, /Edita esta página|Ventana de terminal/);
	const cli = full.split('URL: https://gucodero.github.io/kore/referencia/cli/\n\n')[1].split('\n\n---\n\n')[0];
	assert.doesNotMatch(cli, /\]\(https:\/\/gucodero\.github\.io\/kore\/referencia\/(?:anotaciones|errores)\/\)/);
});

test('Historial web documenta la URL inicial y cómo abrir enlaces externos', async () => {
	const full = await readFile(new URL('../dist/llms-full.txt', import.meta.url), 'utf8');
	const section = full.match(/\nHistorial web\n\n([\s\S]+?)\n\nDeep links\n/)?.[1];
	assert.ok(section);
	assert.match(section, /URL inicial/);
	assert.match(section, /#deep-links/);
	assert.match(section, /KoreNavigation\.open\(url\)/);
	assert.match(section, /KoreDeepLinks\.open\(url\)/);
	assert.doesNotMatch(section, /KoreNavigation\.navigate/);
});
