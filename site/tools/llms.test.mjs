import assert from 'node:assert/strict';
import { readFile, readdir } from 'node:fs/promises';
import { join, relative, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { parse } from 'parse5';

test('los índices para agentes incluyen todas las páginas publicadas', async () => {
	const dist = new URL('../dist/', import.meta.url);
	const [index, full, files] = await Promise.all([
		readFile(new URL('llms.txt', dist), 'utf8'),
		readFile(new URL('llms-full.txt', dist), 'utf8'),
		readdir(dist, { recursive: true, withFileTypes: true }),
	]);
	const origin = 'https://docs.keltam.com/kore/';
	const pages = files.filter((file) => file.isFile() && file.name === 'index.html');
	assert.ok(pages.length > 1);
	assert.equal(files.filter((file) => file.isFile() && file.name === 'index.md').length, pages.length);
	assert.match(index, /^# Kore\n\n> Framework MVI[^\n]+\n/);
	assert.equal(index.match(/^# /gm).length, 1);
	assert.match(index, /`index\.md`/);
	const curated = index.split('## Para empezar\n\n')[1].split('\n\n')[0];
	assert.deepEqual(
		[...curated.matchAll(/\]\(([^)]+)\): .+/g)].map((match) => match[1]),
		['inicio-rapido', 'referencia/anotaciones', 'referencia/cli', 'guias/mcp'].map((slug) => origin + slug + '/'),
	);
	for (const page of pages) {
		const slug = relative(fileURLToPath(dist), page.parentPath).split(sep).join('/');
		const url = slug ? `${origin}${slug}/` : origin;
		assert.ok(index.includes(`](${url}): `), `Falta ${url} en llms.txt`);
		const [html, markdown] = await Promise.all(
			['index.html', 'index.md'].map((name) => readFile(join(page.parentPath, name), 'utf8')),
		);
		const head = parse(html).childNodes.find(({ tagName }) => tagName === 'html')
			.childNodes.find(({ tagName }) => tagName === 'head');
		const alternates = head.childNodes.filter(({ tagName, attrs }) =>
			tagName === 'link' && attrs.some(({ name, value }) => name === 'type' && value === 'text/markdown'),
		);
		assert.equal(alternates.length, 1, url);
		const attrs = Object.fromEntries(alternates[0].attrs.map(({ name, value }) => [name, value]));
		assert.equal(attrs.rel, 'alternate');
		assert.equal(new URL(attrs.href, url).href, url + 'index.md');
		assert.match(markdown, /^# .+/m);
		assert.ok(full.includes('URL: ' + url + '\n\n' + markdown.trimEnd()), 'Falta ' + url + ' en llms-full.txt');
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
	assert.doesNotMatch(full, /viewModel\.initialize\(\)|@KoreModuleHint|https:\/\/github\.com\/keltam-labs\/kore\//);
	assert.ok(index.includes('](' + origin + 'muestra/): '));
});

test('llms-full conserva código, filas y enlaces de la documentación', async () => {
	const full = await readFile(new URL('../dist/llms-full.txt', import.meta.url), 'utf8');
	assert.ok(full.includes([
		'import com.keltam.kore.gradle.KoreLayer',
		'import com.keltam.kore.gradle.KoreModuleCheck',
		'',
		'kore {',
		'    layer(layer = KoreLayer.Ui)',
	].join('\n')));
	assert.ok(full.includes([
		'| Pieza | Dónde va | Motivo |',
		'| --- | --- | --- |',
		'| Crear y listar notas | Feature `notes` | Es una capacidad completa, con reglas y datos propios. |',
		'| Editar el título de una nota | Paquete de `notes` | Usa los mismos modelos y contratos de notas. |',
	].join('\n')));
	assert.ok(full.includes(
		'[credenciales de GitHub Packages](https://docs.keltam.com/kore/tutorial/01-instalacion/#credenciales-de-github-packages)',
	));
	assert.doesNotMatch(full, /Edita esta página|Ventana de terminal/);
	const cli = full.split('URL: https://docs.keltam.com/kore/referencia/cli/\n\n')[1].split('\n\n---\n\n')[0];
	assert.doesNotMatch(cli, /\]\(https:\/\/docs\.keltam\.com\/kore\/referencia\/(?:anotaciones|errores)\/\)/);
});

test('Historial web documenta la URL inicial y cómo abrir enlaces externos', async () => {
	const full = await readFile(new URL('../dist/llms-full.txt', import.meta.url), 'utf8');
	const section = full.match(/\n## Historial web\n\n([\s\S]+?)\n\n## Deep links\n/)?.[1];
	assert.ok(section);
	assert.match(section, /URL inicial/);
	assert.match(section, /#deep-links/);
	assert.match(section, /KoreNavigation\.open\(url = url\)/);
	assert.match(section, /KoreDeepLinks\.open\(url = url\)/);
	assert.doesNotMatch(section, /KoreNavigation\.navigate/);
});

test('el inicio rápido conserva los cuatro clientes y el diagnóstico', async () => {
	const markdown = await readFile(new URL('../dist/inicio-rapido/index.md', import.meta.url), 'utf8');
	for (const [label, snippet] of [
		['Claude Code', 'claude mcp add kore -- kore mcp --dir "$PWD"'],
		['Cursor', '"mcpServers"'],
		['VS Code', '"servers"'],
		['Codex', 'codex mcp add kore -- kore mcp --dir "$PWD"'],
	]) {
		const panel = markdown.split('**' + label + '**\n\n')[1]?.split(/\n\n(?:\*\*|## )/)[0];
		assert.ok(panel?.includes(snippet), label);
	}
	assert.ok(markdown.includes(
		'[Kore] @UseCase com.ejemplo.notas.features.perfil.domain.Read must be named <Base>UC',
	));
});

test('los bloques de código conservan la sangría dentro de un paso numerado', async () => {
	const markdown = await readFile(new URL('../dist/guias/mcp/index.md', import.meta.url), 'utf8');
	const step = markdown.match(/^1\. [\s\S]+?(?=^2\. )/m)?.[0];
	assert.ok(step);
	assert.deepEqual([...step.matchAll(/^ *```[^\n]*\n[^\n]*\n *```$/gm)].map(([block]) => block), [
		['   ```sh', '   claude mcp add kore -- kore mcp', '   ```'].join('\n'),
		['   ```sh', '   claude mcp add kore -- kore mcp --dir /ruta/al/proyecto', '   ```'].join('\n'),
	]);
});
