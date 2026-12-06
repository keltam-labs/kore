// Fuentes del tutorial, cargadas en el build de Astro.
// Vite omite los directorios ocultos por defecto. Las exclusiones también los protegen con exhaustive.
const sources = import.meta.glob<string>([
	'/tutorial/**/*.{kt,kts,toml,properties,md}',
	'!/tutorial/**/build/**',
	'!/tutorial/**/{.gradle,.kotlin,.idea}/**',
	'!/tutorial/**/local.properties',
], { query: '?raw', import: 'default', eager: true });

const localGenerated = import.meta.glob<string>([
	'/tutorial/**/build/generated/ksp/**/*.{kt,kts,toml,properties,md}',
	'!/tutorial/**/{.gradle,.kotlin,.idea}/**',
	'!/tutorial/**/local.properties',
], { query: '?raw', import: 'default', eager: true });

const snapshots = import.meta.glob<string>([
	'/src/data/generated/**/*.{kt,kts,toml,properties,md}',
	'!/src/data/generated/**/local.properties',
], { query: '?raw', import: 'default', eager: true });

const byStep = new Map<string, Map<string, string>>();
const snapshotPaths = new Set<string>();
const snapshotSteps = new Set<string>();

function load(entries: Record<string, string>, prefix: string, snapshot = false) {
	for (const [path, content] of Object.entries(entries)) {
		const [step, ...parts] = path.slice(prefix.length).split('/');
		const file = parts.join('/');
		if (prefix === '/tutorial/' && isGenerated(file) && snapshotSteps.has(step)) continue;
		if (!byStep.has(step)) byStep.set(step, new Map());
		byStep.get(step)!.set(file, content);
		if (snapshot) {
			snapshotSteps.add(step);
			snapshotPaths.add(`${step}/${file}`);
		}
	}
}

load(sources, '/tutorial/');
load(snapshots, '/src/data/generated/', true);
load(localGenerated, '/tutorial/');

/** Los pasos con código, en orden (por nombre: 01-…, 02-…). */
export function stepDirs(): string[] {
	return [...byStep.keys()].sort();
}

function requireStep(step: string, component: string): Map<string, string> {
	const files = byStep.get(step);
	if (!files) {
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

/** El paso con código anterior. El proyecto de muestra queda fuera de la secuencia. */
export function previousStep(step: string): string | undefined {
	const dirs = stepDirs().filter((dir) => dir !== '00-muestra');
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

/**
 * Convierte rangos de líneas al formato de expressive-code. Acepta:
 * - "{3-5,9}": líneas 3 a 5 y 9;
 * - 7: la línea 7;
 * - "7", "validate:" o /regex/: texto a marcar;
 * - un arreglo que combine esos valores.
 */
export function toMarkers(input: MarkerInput): Marker[] | undefined {
	if (input === undefined || input === null || input === '') return undefined;
	const items = Array.isArray(input) ? input : [input];
	const out: Marker[] = [];
	for (const item of items) {
		if (typeof item === 'number' || item instanceof RegExp) {
			out.push(item);
			continue;
		}
		const ranges = item.trim().match(/^\{(\s*\d+(\s*-\s*\d+)?(\s*,\s*\d+(\s*-\s*\d+)?)*\s*)\}$/)?.[1];
		if (ranges) {
			for (const r of ranges.split(',')) out.push({ range: r.replace(/\s+/g, '') });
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
	return `https://github.com/gucodero/kore/blob/main/${path.split('/').map(encodeURIComponent).join('/')}`;
}
