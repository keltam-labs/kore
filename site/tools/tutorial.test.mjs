import assert from 'node:assert/strict';
import { readFile, readdir } from 'node:fs/promises';
import test from 'node:test';
import { tutorialRecordings } from '../src/data/tutorial-recordings.mjs';
import { tutorialSteps } from '../src/data/tutorial-steps.mjs';
import { readProgress, stepFromPath } from '../src/scripts/progress.ts';

test('tutorial pages point to their Gradle projects and recordings', async () => {
	const projects = tutorialSteps.map(({ slug }) => slug);
	assert.deepEqual(Object.keys(tutorialRecordings), projects);
	assert.deepEqual((await readdir(new URL('../src/data/recordings/', import.meta.url))).sort(),
		projects.map((slug) => `${slug}.json`));
	for (const { slug, pageSlug } of tutorialSteps) {
		const settings = await readFile(new URL(`../tutorial/${slug}/settings.gradle.kts`, import.meta.url), 'utf8');
		assert.ok(settings.includes(`rootProject.name = "${slug}"`));
		const page = await readFile(new URL(`../src/content/docs/tutorial/${pageSlug}.mdx`, import.meta.url), 'utf8');
		assert.ok(page.includes(`export const step = '${slug}'`));
		assert.ok(page.includes(`-p site/tutorial/${slug} `));
		assert.equal(stepFromPath(`/kore/tutorial/${pageSlug}/`), slug);
	}
});

test('saved progress accepts both page and project names without duplicates', (t) => {
	const { slug, pageSlug } = tutorialSteps[0];
	const completed = [pageSlug, slug, null, 'unknown'];
	const previous = Object.getOwnPropertyDescriptor(globalThis, 'localStorage');
	Object.defineProperty(globalThis, 'localStorage', {
		configurable: true,
		value: { getItem: () => JSON.stringify({ completed }) },
	});
	t.after(() => {
		if (previous) Object.defineProperty(globalThis, 'localStorage', previous);
		else delete globalThis.localStorage;
	});
	assert.deepEqual(readProgress().completed, [slug]);
});
