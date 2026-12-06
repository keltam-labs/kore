import { sourceLink } from './source-link';

// Fuentes del tutorial, cargadas en el build de Astro.
// Vite omite los directorios ocultos por defecto. Las exclusiones también los protegen con exhaustive.
const sources = import.meta.glob<string>([
	'/tutorial/**/*.{kt,kts,toml,properties,md}',
	'!/tutorial/**/build/**',
	'!/tutorial/**/{.gradle,.kotlin,.idea}/**',
	'!/tutorial/**/local.properties',
], { query: '?raw', import: 'default', eager: true });

const snapshots = import.meta.glob<string>([
	'/src/data/generated/**/*.{kt,kts,toml,properties,md}',
	'!/src/data/generated/**/local.properties',
], { query: '?raw', import: 'default', eager: true });

const byStep = new Map<string, Map<string, string>>();
const snapshotPaths = new Set<string>();

function load(entries: Record<string, string>, prefix: string, snapshot = false) {
	for (const [path, content] of Object.entries(entries)) {
		const [step, ...parts] = path.slice(prefix.length).split('/');
		const file = parts.join('/');
		if (!byStep.has(step)) byStep.set(step, new Map());
		byStep.get(step)!.set(file, content);
		if (snapshot) {
			snapshotPaths.add(`${step}/${file}`);
		}
	}
}

load(sources, '/tutorial/');
load(snapshots, '/src/data/generated/', true);

/** Los pasos con código, en orden (por nombre: 01-…, 02-…). */
export function stepDirs(): string[] {
	return [...byStep.keys()].filter((step) => byStep.get(step)?.has('settings.gradle.kts')).sort();
}

function requireStep(step: string, component: string): Map<string, string> {
	const files = byStep.get(step);
	if (!files?.has('settings.gradle.kts')) {
		throw new Error(
			`[${component}] No existe el paso "${step}": falta el directorio site/tutorial/${step}/ ` +
				`(pasos con código: ${stepDirs().join(', ') || 'ninguno'}).`,
		);
	}
	return files;
}

/** Los archivos del paso, ordenados (rutas relativas al directorio del paso). */
export function listFiles(step: string, component = 'StepFiles'): string[] {
	return [...requireStep(step, component).keys()].sort();
}

/** El contenido de un archivo del paso; si no existe, error. */
export function readFile(step: string, file: string, component = 'TutorialCode'): string {
	const files = requireStep(step, component);
	const content = files.get(file);
	if (content === undefined) {
		throw new Error(
			`[${component}] No existe site/tutorial/${step}/${file}. Archivos del paso: ` +
				[...files.keys()].sort().join(', '),
		);
	}
	return content;
}

/** El contenido de un archivo del paso, o undefined si el paso o el archivo no existen. */
export function readFileOptional(step: string | undefined, file: string): string | undefined {
	if (!step) return undefined;
	return byStep.get(step)?.get(file);
}

/** El paso con código anterior. */
export function previousStep(step: string): string | undefined {
	const dirs = stepDirs();
	const i = dirs.indexOf(step);
	return i > 0 ? dirs[i - 1] : undefined;
}

export function isGenerated(file: string): boolean {
	return /(?:^|\/)build\/generated\/ksp\//.test(file);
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

/** Quita el salto de línea final, para que el bloque no termine en una línea vacía. */
export function trimFinalNewline(s: string): string {
	return s.replace(/\r\n/g, '\n').replace(/\n+$/, '');
}

export type MarkerInput = string | number | RegExp | (string | number | RegExp)[] | undefined;
type Marker = string | RegExp | number | { range: string };

/** Recorta un rango al extracto y lo convierte en líneas relativas a él. */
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

/**
 * Convierte rangos de líneas al formato de expressive-code. Acepta:
 * - "{3-5,9}": líneas 3 a 5 y 9;
 * - 7: la línea 7;
 * - "7", "validate:" o /regex/: texto a marcar;
 * - un arreglo que combine esos valores.
 */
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

export function sourcePath(step: string, file: string): string {
	const directory = snapshotPaths.has(`${step}/${file}`) ? 'src/data/generated' : 'tutorial';
	return `site/${directory}/${step}/${file}`;
}

export function githubUrl(step: string, file: string): string | undefined {
	const path = sourcePath(step, file);
	if (isGenerated(file) && !snapshotPaths.has(`${step}/${file}`)) return undefined;
	return sourceLink(path);
}
