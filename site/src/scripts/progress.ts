// Tutorial progress in localStorage under the key
// "kore-tutorial-v2": { "completed": ["01", ...], "updated": "ISO" }.
// Shared by StepProgress and the sidebar (overrides/Sidebar.astro).
import { tutorialSteps } from '../data/tutorial-steps.mjs';

export const STORAGE_KEY = 'kore-tutorial-v2';
const LEGACY_KEY = 'kore-tutorial';
const EVENT = 'kore-tutorial-change';

export interface Progress {
	completed: string[];
	updated?: string;
}

let sessionProgress: Progress | undefined;
const stepIds = tutorialSteps.map(({ id }) => id);
const idBySlug = new Map<string, string>();
for (const { id, slug, pageSlug } of tutorialSteps) {
	idBySlug.set(slug, id);
	idBySlug.set(pageSlug, id);
}

// Keep the original URLs readable even after the published pages switch to English.
for (const slug of [
	'01-instalacion', '03-estado-intents', '04-efectos', '07-carga-errores', '08-senales',
	'10-capas', '11-inyeccion', '12-red', '13-multimodulo',
]) {
	idBySlug.set(slug, slug.slice(0, 2));
}

export function readProgress(): Progress {
	if (sessionProgress) return sessionProgress;
	try {
		const current = localStorage.getItem(STORAGE_KEY);
		const raw = current ?? localStorage.getItem(LEGACY_KEY);
		if (!raw) return { completed: [] };
		const data = JSON.parse(raw);
		const completed = new Set<string>();
		if (Array.isArray(data?.completed)) {
			for (const value of data.completed) {
				const id = current === null ? idBySlug.get(value) : value;
				if (stepIds.includes(id)) completed.add(id);
			}
		}
		const progress = {
			completed: [...completed],
			updated: typeof data?.updated === 'string' ? data.updated : undefined,
		};
		if (current === null) write(progress);
		return progress;
	} catch {
		return { completed: [] };
	}
}

function write(progress: Progress) {
	try {
		localStorage.setItem(STORAGE_KEY, JSON.stringify(progress));
		sessionProgress = undefined;
	} catch {
		sessionProgress = progress;
	}
}

export function setCompleted(step: string, done: boolean) {
	const set = new Set(readProgress().completed);
	if (done) set.add(step);
	else set.delete(step);
	write({ completed: stepIds.filter((id) => set.has(id)), updated: new Date().toISOString() });
	document.dispatchEvent(new CustomEvent(EVENT));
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

/** Resolve a tutorial page URL to its stable step number. */
export function stepFromPath(pathname: string): string | null {
	const m = pathname.match(/\/tutorial\/(\d\d-[a-z0-9-]+)\/?$/);
	return m ? idBySlug.get(m[1]) ?? null : null;
}
