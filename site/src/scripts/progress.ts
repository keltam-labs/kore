// Tutorial progress in localStorage under the key
// "kore-tutorial": { "completed": ["01-installation", ...], "updated": "ISO" }.
// Shared by StepProgress and the sidebar (overrides/Sidebar.astro).
import { tutorialSteps } from '../data/tutorial-steps.mjs';

export const STORAGE_KEY = 'kore-tutorial';
const EVENT = 'kore-tutorial-change';

export interface Progress {
	completed: string[];
	updated?: string;
}

let sessionProgress: Progress | undefined;
const projectByPage = new Map(tutorialSteps.map(({ pageSlug, slug }) => [pageSlug, slug]));
const known = new Set(tutorialSteps.map((s) => s.slug));

export function readProgress(): Progress {
	if (sessionProgress) return sessionProgress;
	try {
		const raw = localStorage.getItem(STORAGE_KEY);
		if (!raw) return { completed: [] };
		const data = JSON.parse(raw);
		const completed = Array.isArray(data?.completed)
			? data.completed
				.filter((s: unknown) => typeof s === 'string')
				.map((s: string) => projectByPage.get(s) ?? s)
				.filter((s: string) => known.has(s))
			: [];
		return { completed: [...new Set<string>(completed)], updated: typeof data?.updated === 'string' ? data.updated : undefined };
	} catch {
		return { completed: [] };
	}
}

function write(completed: string[]) {
	const ordered = tutorialSteps.map((s) => s.slug).filter((s) => completed.includes(s));
	const progress = { completed: ordered, updated: new Date().toISOString() };
	try {
		localStorage.setItem(STORAGE_KEY, JSON.stringify(progress));
		sessionProgress = undefined;
	} catch {
		sessionProgress = progress;
	}
	document.dispatchEvent(new CustomEvent(EVENT));
}

export function setCompleted(step: string, done: boolean) {
	const set = new Set(readProgress().completed);
	if (done) set.add(step);
	else set.delete(step);
	write([...set]);
}

/** Notify subscribers of progress changes in this or another tab. */
export function onProgressChange(fn: () => void) {
	document.addEventListener(EVENT, fn);
	window.addEventListener('storage', (e) => {
		if (e.key === STORAGE_KEY || e.key === null) {
			sessionProgress = undefined;
			fn();
		}
	});
}

/** Resolve a tutorial page URL to its project name. */
export function stepFromPath(pathname: string): string | null {
	const m = pathname.match(/\/tutorial\/(\d\d-[a-z0-9-]+)\/?$/);
	return m ? projectByPage.get(m[1]) ?? null : null;
}
