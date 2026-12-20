// Load project sources at build time. Keep hidden build directories out even in exhaustive mode.
const sources = import.meta.glob<string>([
	'/tutorial/**/*.{kt,kts,toml,properties,md}',
	'!/tutorial/**/build/**',
	'!/tutorial/**/{.gradle,.kotlin,.idea}/**',
	'!/tutorial/**/local.properties',
], { query: '?raw', import: 'default', eager: true });

const byStep = new Map<string, Map<string, string>>();

function load(entries: Record<string, string>, prefix: string) {
	for (const [path, content] of Object.entries(entries)) {
		const [step, ...parts] = path.slice(prefix.length).split('/');
		const file = parts.join('/');
		if (!byStep.has(step)) byStep.set(step, new Map());
		byStep.get(step)!.set(file, content);
	}
}

load(sources, '/tutorial/');

/** List step projects in numeric order. */
export function stepDirs(): string[] {
	return [...byStep.keys()].filter((step) => byStep.get(step)?.has('settings.gradle.kts')).sort();
}

function requireStep(step: string, component: string): Map<string, string> {
	const files = byStep.get(step);
	if (!files?.has('settings.gradle.kts')) {
		throw new Error(
			`[${component}] Unknown step "${step}": missing directory site/tutorial/${step}/ ` +
				`(available steps: ${stepDirs().join(', ') || 'none'}).`,
		);
	}
	return files;
}

/** Paths are relative to the step directory. */
export function listFiles(step: string, component = 'StepFiles'): string[] {
	return [...requireStep(step, component).keys()].sort();
}

/** A missing source file fails the build. */
export function readFile(step: string, file: string, component = 'TutorialCode'): string {
	const files = requireStep(step, component);
	const content = files.get(file);
	if (content === undefined) {
		throw new Error(
			`[${component}] Missing site/tutorial/${step}/${file}. Step files: ` +
				[...files.keys()].sort().join(', '),
		);
	}
	return content;
}

/** Return undefined for a missing step or file. */
export function readFileOptional(step: string | undefined, file: string): string | undefined {
	if (!step) return undefined;
	return byStep.get(step)?.get(file);
}

/** Find the previous project in tutorial order. */
export function previousStep(step: string): string | undefined {
	const dirs = stepDirs();
	const i = dirs.indexOf(step);
	return i > 0 ? dirs[i - 1] : undefined;
}

export function langFor(file: string): string {
	const ext = file.split('.').pop();
	switch (ext) {
		case 'kt':
		case 'kts':
			return 'kotlin';
		case 'toml':
			return 'toml';
		case 'properties':
			return 'properties';
		case 'md':
			return 'markdown';
		default:
			return 'txt';
	}
}

/** Avoid a trailing blank line in the rendered block. */
export function trimFinalNewline(s: string): string {
	return s.replace(/\r\n/g, '\n').replace(/\n+$/, '');
}

export type MarkerInput = string | number | RegExp | (string | number | RegExp)[] | undefined;
type Marker = string | RegExp | number | { range: string };

/** Clip the range and make line numbers relative to the excerpt. */
function excerptRange(range: string, excerpt: [number, number]): string | undefined {
	const [start, end = start] = range.split('-').map(Number);
	const first = Math.max(start, excerpt[0]);
	const last = Math.min(end, excerpt[1]);
	if (first > last) return undefined;
	const offset = excerpt[0] - 1;
	return `${first - offset}-${last - offset}`;
}

export function excerptCollapse(
	input: string | string[] | undefined,
	excerpt?: [number, number],
): string | string[] | undefined {
	if (!input || !excerpt) return input;
	const ranges = Array.isArray(input) ? input : [input];
	return ranges.flatMap((group) => group.split(',').flatMap((range) => {
		if (!/^\s*\d+\s*-\s*\d+\s*$/.test(range)) return [];
		const relative = excerptRange(range, excerpt);
		return relative === undefined ? [] : [relative];
	}));
}

/** Convert line ranges, numbers, text and regular expressions to Expressive Code markers. */
export function toMarkers(input: MarkerInput, excerpt?: [number, number]): Marker[] | undefined {
	if (input === undefined || input === null || input === '') return undefined;
	const items = Array.isArray(input) ? input : [input];
	const out: Marker[] = [];
	for (const item of items) {
		if (typeof item === 'number') {
			if (!excerpt) out.push(item);
			else if (item >= excerpt[0] && item <= excerpt[1]) out.push(item - excerpt[0] + 1);
			continue;
		}
		if (item instanceof RegExp) {
			out.push(item);
			continue;
		}
		const ranges = item.trim().match(/^\{(\s*\d+(\s*-\s*\d+)?(\s*,\s*\d+(\s*-\s*\d+)?)*\s*)\}$/)?.[1];
		if (ranges) {
			for (const value of ranges.split(',')) {
				const range = value.replace(/\s+/g, '');
				const relative = excerpt ? excerptRange(range, excerpt) : range;
				if (relative !== undefined) out.push({ range: relative });
			}
		} else {
			out.push(item);
		}
	}
	return out;
}
