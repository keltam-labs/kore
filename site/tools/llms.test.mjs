import assert from 'node:assert/strict';
import { readFile, readdir } from 'node:fs/promises';
import { join, relative, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { parse } from 'parse5';
import routes from '../scripts/legacy-routes.json' with { type: 'json' };

for (const prefix of ['', 'es/']) {
	test(`agent indexes include every page under /kore/${prefix} in its own language`, async () => {
		const dist = new URL('../dist/', import.meta.url);
		const [index, full, files] = await Promise.all([
			readFile(new URL(prefix + 'llms.txt', dist), 'utf8'),
			readFile(new URL(prefix + 'llms-full.txt', dist), 'utf8'),
			readdir(dist, { recursive: true, withFileTypes: true }),
		]);
		const origin = 'https://docs.keltam.com/kore/' + prefix;
		const pages = files.filter((file) => {
			if (!file.isFile() || file.name !== 'index.md') return false;
			const path = relative(fileURLToPath(dist), file.parentPath).split(sep).join('/');
			if (Object.hasOwn(routes, path)) return false;
			return (path === 'es' || path.startsWith('es/')) === Boolean(prefix);
		});
		assert.ok(pages.length >= 51);
		assert.equal(index.match(/^- \[.*\]\(/gm).length, pages.length);
		assert.equal(full.match(/^URL: /gm).length, pages.length);
		assert.match(index, prefix ? /^# Kore\n\n> Framework MVI/ : /^# Kore\n\n> MVI framework/);
		assert.equal(index.match(/^# /gm).length, 1);
		assert.match(index, /`index\.md`/);
		const curated = index.split(prefix ? '## Para empezar\n\n' : '## Start here\n\n')[1].split('\n\n')[0];
		assert.deepEqual(
			[...curated.matchAll(/\]\(([^)]+)\): .+/g)].map((match) => match[1]),
			['quickstart', 'reference/annotations', 'reference/cli', 'guides/mcp'].map((slug) => origin + slug + '/'),
		);
		for (const page of pages) {
			const slug = relative(fileURLToPath(new URL(prefix || './', dist)), page.parentPath).split(sep).join('/');
			const url = slug ? `${origin}${slug}/` : origin;
			assert.ok(index.includes(`](${url}): `), `Missing ${url} in llms.txt`);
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
			assert.ok(full.includes('URL: ' + url + '\n\n' + markdown.trimEnd()), 'Missing ' + url + ' in llms-full.txt');
		}
		for (const guide of ['result', 'coordination', 'networking']) {
			assert.ok(index.includes(`](${origin}guides/${guide}/): `));
		}
		assert.ok(index.includes(`](${origin}tutorial/12-networking/): `));
		assert.doesNotMatch(index, /\/guias\/ktorfit\/|\/tutorial\/12-ktorfit\//);
		for (const output of [index, full]) {
			assert.doesNotMatch(output, /\/guias\/migracion-0-9\//);
		}
		assert.match(full, prefix ? /Licencia comercial de Kore/ : /Kore commercial license/i);
		assert.doesNotMatch(full, /viewModel\.initialize\(\)|@KoreModuleHint|https:\/\/github\.com\/keltam-labs\/kore\//);
		assert.ok(index.includes('](' + origin + 'sample/): '));
	});
}

test('Spanish Markdown preserves code, table rows and links', async () => {
	const full = await readFile(new URL('../dist/es/llms-full.txt', import.meta.url), 'utf8');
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
		'[credenciales de GitHub Packages](https://docs.keltam.com/kore/es/tutorial/01-installation/#credenciales-de-github-packages)',
	));
	assert.doesNotMatch(full, /Edita esta página|Ventana de terminal/);
	const cli = full.split('URL: https://docs.keltam.com/kore/es/reference/cli/\n\n')[1].split('\n\n---\n\n')[0];
	assert.doesNotMatch(cli, /\]\(https:\/\/docs\.keltam\.com\/kore\/es\/reference\/(?:annotations|errors)\/\)/);
});

test('web history covers startup URLs and external links', async () => {
	const full = await readFile(new URL('../dist/es/llms-full.txt', import.meta.url), 'utf8');
	const section = full.match(/\n## Historial web\n\n([\s\S]+?)\n\n## Deep links\n/)?.[1];
	assert.ok(section);
	assert.match(section, /URL inicial/);
	assert.match(section, /#deep-links/);
	assert.match(section, /KoreNavigation\.open\(url = url\)/);
	assert.match(section, /KoreDeepLinks\.open\(url = url\)/);
	assert.doesNotMatch(section, /KoreNavigation\.navigate/);
});

test('the quickstart preserves all four clients and the diagnostic', async () => {
	const markdown = await readFile(new URL('../dist/es/quickstart/index.md', import.meta.url), 'utf8');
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

test('code blocks retain indentation inside a numbered step', async () => {
	const markdown = await readFile(new URL('../dist/es/guides/mcp/index.md', import.meta.url), 'utf8');
	const step = markdown.match(/^1\. [\s\S]+?(?=^2\. )/m)?.[0];
	assert.ok(step);
	assert.deepEqual([...step.matchAll(/^ *```[^\n]*\n[^\n]*\n *```$/gm)].map(([block]) => block), [
		['   ```sh', '   claude mcp add kore -- kore mcp', '   ```'].join('\n'),
		['   ```sh', '   claude mcp add kore -- kore mcp --dir /ruta/al/proyecto', '   ```'].join('\n'),
	]);
});

test('English Markdown contains the translated guide, license notice and compiler messages', async () => {
	const full = await readFile(new URL('../dist/llms-full.txt', import.meta.url), 'utf8');
	assert.match(full, /## Web history\n[\s\S]*?initial URL[\s\S]*?KoreNavigation\.open\(url = url\)/);
	assert.match(full, /\[Spanish version\]\(https:\/\/docs\.keltam\.com\/kore\/es\/license\/\) prevails/);
	assert.ok(full.includes('\\[Kore\\] E3: name the argument:'));
	assert.ok(full.includes('Write the parameter name or run'));
	assert.doesNotMatch(full, /Qué hacer|Cuándo sale|Guías para acompañar los pasos/);
});
