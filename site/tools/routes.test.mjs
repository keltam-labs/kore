import assert from 'node:assert/strict';
import { readFile, readdir } from 'node:fs/promises';
import test from 'node:test';
import { runInNewContext } from 'node:vm';
import { legacyFragments } from '../src/lib/legacy-fragments.ts';
import routes from '../scripts/legacy-routes.json' with { type: 'json' };
import en from '../src/content/i18n/en.json' with { type: 'json' };
import es from '../src/content/i18n/es.json' with { type: 'json' };

const dist = new URL('../dist/', import.meta.url);
const html = (slug) => readFile(new URL(slug ? slug + '/index.html' : 'index.html', dist), 'utf8');
const docs = await readdir(new URL('../src/content/docs/', import.meta.url), { recursive: true });
const pages = docs.filter((path) => /\.mdx?$/.test(path))
	.map((path) => path.replace(/(?:^|\/)index\.mdx?$|\.mdx?$/, '')).sort();
const english = pages.filter((path) => path !== 'es' && !path.startsWith('es/'));
const spanish = (slug) => slug ? 'es/' + slug : 'es';

test('each page has a source and rendered language selector in both languages', async () => {
	assert.deepEqual(pages.filter((slug) => !english.includes(slug)), english.map(spanish));
	assert.deepEqual(Object.keys(en).sort(), Object.keys(es).sort());
	for (const slug of english) {
		const pair = [slug, spanish(slug)];
		for (const path of pair) {
			const page = await html(path);
			assert.ok(page.includes(`<html lang="${path === slug ? 'en' : 'es'}"`), path);
			const selector = page.match(/<starlight-lang-select\b[^>]*>([\s\S]*?)<\/starlight-lang-select>/)?.[1];
			for (const target of pair) {
				assert.ok(selector?.includes(`value="/kore/${target ? target + '/' : ''}"`), path);
			}
		}
	}
});

test('all renamed Spanish pages redirect to their published equivalents with query and fragment', async () => {
	// These six original paths also serve English content and cannot be redirect stubs.
	const shared = Object.keys(legacyFragments);
	const oldSlugs = [
		...('agente capas carga-errores compose conceptos coordinacion deep-links design-system driver kore-agent-ui ' +
			'kore-speech mcp multimodulo navegacion-avanzada navegacion organizacion pruebas red reglas resultado senales substates viewmodel')
			.split(' ').map((name) => 'guias/' + name),
		'inicio-rapido', 'licencia', 'muestra',
		...'anotaciones archivos-generados cli errores kore-json kore-spec ksp limites plugin versiones'
			.split(' ').map((name) => 'referencia/' + name),
		...'01-instalacion 03-estado-intents 04-efectos 07-carga-errores 08-senales 10-capas 11-inyeccion 12-red 13-multimodulo'
			.split(' ').map((name) => 'tutorial/' + name),
	];
	assert.deepEqual(Object.keys(routes).sort(), oldSlugs.sort());
	const targets = new Set([...Object.values(routes), ...shared]);
	assert.equal(targets.size, oldSlugs.length + shared.length);
	for (const target of targets) assert.ok(english.includes(target), target);
	for (const [old, slug] of Object.entries(routes)) {
		const page = await html(old);
		const target = '/kore/' + spanish(slug) + '/';
		assert.ok(page.includes(`rel="canonical" href="https://docs.keltam.com${target}"`), old);
		assert.ok(page.includes(`http-equiv="refresh" content="0;url=${target}"`), old);
		const script = page.match(/<script>(.*?)<\/script>/)?.[1];
		let result;
		const location = { search: '?lang=es', hash: '#secci%C3%B3n', replace(url) { result = url; } };
		runInNewContext(script, { location });
		assert.equal(result, target + location.search + location.hash);
		assert.match(await html(spanish(slug)), /<html lang="es"/);
	}
});

test('all 45 renamed Spanish pages retain identical Markdown at their original paths', async () => {
	assert.equal(Object.keys(routes).length, 45);
	for (const [old, slug] of Object.entries(routes)) {
		const legacy = await readFile(new URL(`${old}/index.md`, dist));
		const current = await readFile(new URL(`${spanish(slug)}/index.md`, dist));
		assert.deepEqual(legacy, current, old);
	}
});

test('shared paths redirect Spanish headings and keep unfragmented English pages', async () => {
	for (const [slug, fragments] of Object.entries(legacyFragments)) {
		const page = await html(slug);
		const counterpart = await html(spanish(slug));
		const script = [...page.matchAll(/<script[^>]*>([\s\S]*?)<\/script>/g)]
			.find(([, body]) => body.includes('const fragments ='))?.[1];
		const pathname = slug ? `/kore/${slug}/` : '/kore/';
		for (const id of ['', ...fragments]) {
			const hash = id && '#' + encodeURIComponent(id);
			let result;
			const location = { pathname, search: '', hash, replace(url) { result = url; } };
			runInNewContext(script, { document: { documentElement: { lang: 'en' } }, location });
			assert.equal(result, id ? pathname.replace('/kore/', '/kore/es/') + hash : undefined);
			if (id) assert.ok(counterpart.includes(`id="${id}"`), pathname + hash);
		}
	}
});

test('the explorer renders each diagnostic and both generations of anchors in each language', async () => {
	const { diagnostics } = JSON.parse(await readFile(new URL('../src/data/diagnostics.json', import.meta.url), 'utf8'));
	for (const locale of ['en', 'es']) {
		const page = await html(locale === 'es' ? 'es/reference/errors' : 'reference/errors');
		for (const { id, legacyAnchor } of diagnostics) {
			assert.ok(page.includes(`id="${id}"`), id);
			if (legacyAnchor) assert.ok(page.includes(`id="${legacyAnchor}"`), legacyAnchor);
		}
		assert.ok(page.includes(locale === 'es' ? 'Estilo de Kotlin' : 'Kotlin style'));
		assert.ok(page.includes(locale === 'es' ? es.searchMessage : en.searchMessage));
	}
});
