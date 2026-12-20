import { getCollection } from 'astro:content';
import { tutorialSteps } from '../data/tutorial-steps.mjs';
import { ui } from './ui';

const base = import.meta.env.BASE_URL.replace(/\/$/, '');

export async function tutorialPages(locale: string | undefined) {
	const t = ui(locale);
	const prefix = locale === 'es' ? 'es/tutorial/' : 'tutorial/';
	const tutorialIndex = `${base}/${prefix}`;
	const docs = await getCollection('docs', ({ id, data }) => id.startsWith(prefix) && !data.draft);
	const available = new Set(docs.map(({ id }) => id));
	const pages = tutorialSteps.map(({ id, slug }) => ({
		id, slug,
		title: t[`step${id}Title` as keyof typeof t],
		summary: t[`step${id}Summary` as keyof typeof t],
		href: available.has(prefix + slug) ? `${tutorialIndex}${slug}/` : undefined,
	}));
	return { pages, tutorialIndex };
}
