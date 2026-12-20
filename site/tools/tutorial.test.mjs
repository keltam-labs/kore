import assert from 'node:assert/strict';
import { readFile, readdir } from 'node:fs/promises';
import test from 'node:test';
import { tutorialRecordings } from '../src/data/tutorial-recordings.mjs';
import { tutorialSteps } from '../src/data/tutorial-steps.mjs';
import { readProgress, setCompleted, stepFromPath, STORAGE_KEY } from '../src/scripts/progress.ts';

test('tutorial pages point to their Gradle projects and recordings', async () => {
	const projects = tutorialSteps.map(({ slug }) => slug);
	assert.deepEqual(Object.keys(tutorialRecordings), projects);
	assert.deepEqual((await readdir(new URL('../src/data/recordings/', import.meta.url))).sort(),
		projects.map((slug) => `${slug}.json`));
	for (const { slug, pageSlug, id } of tutorialSteps) {
		const settings = await readFile(new URL(`../tutorial/${slug}/settings.gradle.kts`, import.meta.url), 'utf8');
		assert.ok(settings.includes(`rootProject.name = "${slug}"`));
		const page = await readFile(new URL(`../src/content/docs/tutorial/${pageSlug}.mdx`, import.meta.url), 'utf8');
		assert.ok(page.includes(`export const step = '${slug}'`));
		assert.ok(page.includes(`-p site/tutorial/${slug} `));
		assert.equal(stepFromPath(`/kore/tutorial/${pageSlug}/`), id);
		assert.equal(stepFromPath(`/kore/tutorial/${slug}/`), id);
	}
});

test('Spanish and English URLs identify the same step number', () => {
	assert.equal(stepFromPath('/kore/tutorial/08-senales/'), '08');
	assert.equal(stepFromPath('/kore/tutorial/08-signals'), '08');
	assert.equal(stepFromPath('/kore/tutorial/08-unknown/'), null);
});

function mockStorage(t, legacy) {
	const items = new Map([['kore-tutorial', legacy]]);
	const previous = Object.getOwnPropertyDescriptor(globalThis, 'localStorage');
	Object.defineProperty(globalThis, 'localStorage', {
		configurable: true,
		value: {
			getItem: (key) => items.get(key) ?? null,
			setItem: (key, value) => items.set(key, value),
		},
	});
	t.after(() => {
		if (previous) Object.defineProperty(globalThis, 'localStorage', previous);
		else delete globalThis.localStorage;
	});
	return items;
}

test('migration preserves the timestamp and converts legacy slugs only once', (t) => {
	const updated = '2026-01-01T00:00:00Z';
	const legacy = JSON.stringify({
		completed: ['01-instalacion', '01-installation', '08-signals', '13-multimodulo', null, 'unknown'],
		updated,
	});
	const items = mockStorage(t, legacy);
	const expected = { completed: ['01', '08', '13'], updated };
	assert.deepEqual(readProgress(), expected);
	assert.deepEqual(JSON.parse(items.get(STORAGE_KEY)), expected);
	assert.equal(items.get('kore-tutorial'), legacy);
	items.set('kore-tutorial', '{"completed":[]}');
	assert.deepEqual(readProgress(), expected);
});

test('marking and clearing steps leave the old key intact and an empty list stays empty', (t) => {
	const legacy = '{"completed":["08-senales"]}';
	const items = mockStorage(t, legacy);
	globalThis.document = new EventTarget();
	t.after(() => { delete globalThis.document; });
	setCompleted('01', true);
	assert.deepEqual(JSON.parse(items.get(STORAGE_KEY)).completed, ['01', '08']);
	setCompleted('08', false);
	setCompleted('01', false);
	assert.deepEqual(readProgress().completed, []);
	assert.equal(items.get('kore-tutorial'), legacy);
});
