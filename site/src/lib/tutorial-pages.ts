import { getCollection } from 'astro:content';
import { tutorialSteps } from '../data/tutorial-steps.mjs';

const base = import.meta.env.BASE_URL.replace(/\/$/, '');
export const tutorialIndex = `${base}/tutorial/`;

export async function tutorialPages() {
	const docs = await getCollection('docs', ({ id, data }) => id.startsWith('tutorial/') && !data.draft);
	const pages = new Set(docs.map(({ id }) => id));
	return tutorialSteps.map((step) => ({
		...step,
		href: pages.has(`tutorial/${step.pageSlug}`) ? `${tutorialIndex}${step.pageSlug}/` : undefined,
	}));
}
