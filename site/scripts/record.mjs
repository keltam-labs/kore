import { spawnSync } from 'node:child_process';
import { mkdir, mkdtemp, readFile, readdir, rm, rmdir, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { isDeepStrictEqual } from 'node:util';
import { tutorialRecordings } from '../src/data/tutorial-recordings.mjs';
import { validateRecording } from '../src/lib/recording-schema.mjs';

const root = fileURLToPath(new URL('../../', import.meta.url));
const tutorial = join(root, 'site/tutorial');
const data = join(root, 'site/src/data');

async function read(path) {
	try {
		return await readFile(path, 'utf8');
	} catch (error) {
		if (error.code !== 'ENOENT') throw error;
		return undefined;
	}
}

async function entries(path) {
	try {
		return await readdir(path, { withFileTypes: true });
	} catch (error) {
		if (error.code !== 'ENOENT') throw error;
		return [];
	}
}

async function files(path) {
	const result = [];
	for (const entry of await entries(path)) {
		if (entry.isDirectory()) {
			for (const name of await files(join(path, entry.name))) result.push(`${entry.name}/${name}`);
		} else {
			result.push(entry.name);
		}
	}
	return result.sort();
}

async function write(path, content) {
	await mkdir(dirname(path), { recursive: true });
	await writeFile(path, content);
}

function checkDispatch(step, viewModel, source, recording) {
	const branches = new Map();
	for (const match of source.matchAll(/\bis\s+([\w.]+)\s*->\s*viewModel\.(\w+)\(\s*(?:intent)?\s*\)/g)) {
		const name = match[1].split('.').at(-1);
		if (branches.has(name)) throw new Error(`${step}/${viewModel}: rama duplicada para ${name}`);
		branches.set(name, match[2]);
	}
	for (const scenario of recording.scenarios) {
		for (const event of scenario.events.filter((event) => event.viewModel === viewModel && event.intent)) {
			if (branches.get(event.intent.type) !== event.action) {
				throw new Error(`${step}/${scenario.id}: ${event.id} declara ${event.action} para ${event.intent.type}; KSP genera ${branches.get(event.intent.type) ?? 'ninguna rama'}`);
			}
		}
	}
	const covered = new Set(recording.scenarios.flatMap(({ events }) => events
		.filter((event) => event.viewModel === viewModel && event.intent).map((event) => event.intent.type)));
	for (const name of branches.keys()) {
		if (!covered.has(name)) throw new Error(`${step}/${viewModel}: falta un escenario que despache ${name}`);
	}
}

async function stage(step, destination) {
	const spec = tutorialRecordings[step];
	const dir = join(tutorial, step);
	const path = join(dir, spec.module, 'build/recordings', `${step}.json`);
	const json = await read(path);
	if (json === undefined) throw new Error(`${step}: falta la grabación del test JVM`);
	const recording = validateRecording(step, JSON.parse(json));
	for (const scenario of recording.scenarios) {
		for (const event of scenario.events) {
			if (event.intent && !spec.dispatches.some(({ viewModel }) => viewModel === event.viewModel)) {
				throw new Error(`${step}/${scenario.id}: falta declarar el despacho de ${event.viewModel}`);
			}
		}
	}
	const exports = [...spec.generated, ...spec.dispatches.map(({ file }) => file)];
	for (const file of exports) {
		const text = await read(join(dir, file));
		if (text === undefined) throw new Error(`${step}: falta el archivo KSP ${file}`);
		const dispatcher = spec.dispatches.find((entry) => entry.file === file);
		if (dispatcher) checkDispatch(step, dispatcher.viewModel, text, recording);
		await write(join(destination, 'generated', step, file), text.replaceAll('\r\n', '\n'));
	}
	await write(join(destination, 'recordings', `${step}.json`), json);
}

async function verify(step, staged) {
	const relative = `recordings/${step}.json`;
	const expected = await read(join(data, relative));
	const actual = await read(join(staged, relative));
	const now = JSON.parse(actual);
	let changed = false;
	if (expected === undefined) {
		console.error(`${step}/${now.scenarios.map(({ id }) => id).join(', ')}: falta la grabación versionada`);
		changed = true;
	} else if (expected !== actual) {
		const old = validateRecording(step, JSON.parse(expected));
		const byId = (recording, id) => recording.scenarios.find((scenario) => scenario.id === id);
		const ids = new Set([...old.scenarios, ...now.scenarios].map(({ id }) => id));
		const changedIds = [...ids].filter((id) => !isDeepStrictEqual(byId(old, id), byId(now, id)));
		console.error(`${step}/${changedIds.length ? changedIds.join(', ') : [...ids].join(', ')}: grabación distinta`);
		changed = true;
	}
	const oldDir = join(data, 'generated', step);
	const newDir = join(staged, 'generated', step);
	for (const file of new Set([...await files(oldDir), ...await files(newDir)])) {
		if (await read(join(oldDir, file)) !== await read(join(newDir, file))) {
			console.error(`${step}: archivo KSP distinto, ausente o sobrante: ${file}`);
			changed = true;
		}
	}
	return !changed;
}

async function pruneEmptyDirectories(path) {
	for (const entry of await entries(path)) {
		if (entry.isDirectory()) await pruneEmptyDirectories(join(path, entry.name));
	}
	try {
		await rmdir(path);
	} catch (error) {
		if (error.code !== 'ENOTEMPTY' && error.code !== 'ENOENT') throw error;
	}
}

async function undeclaredOutputs(steps) {
	const recordings = (await entries(join(data, 'recordings')))
		.filter((entry) => entry.name.endsWith('.json') && !steps.includes(entry.name.slice(0, -5)))
		.map((entry) => `recordings/${entry.name}`);
	const generated = (await entries(join(data, 'generated')))
		.filter((entry) => entry.isDirectory() && !steps.includes(entry.name))
		.map((entry) => `generated/${entry.name}`);
	return [...recordings, ...generated];
}

async function record(step, staged) {
	const relative = `recordings/${step}.json`;
	await write(join(data, relative), await read(join(staged, relative)));
	const oldDir = join(data, 'generated', step);
	const newDir = join(staged, 'generated', step);
	const current = await files(newDir);
	for (const file of current) await write(join(oldDir, file), await read(join(newDir, file)));
	for (const file of await files(oldDir)) {
		if (!current.includes(file)) await rm(join(oldDir, file));
	}
	await pruneEmptyDirectories(oldDir);
}

async function main() {
	const args = process.argv.slice(2);
	const check = args[0] === '--check';
	if (check) args.shift();
	const [selection] = args;
	if (args.length > 1) {
		throw new Error('Uso: npm run record [paso] o npm run verify [paso]');
	}
	if (selection && !Object.hasOwn(tutorialRecordings, selection)) {
		throw new Error(`Paso sin grabación declarada: ${selection}`);
	}
	const all = Object.keys(tutorialRecordings);
	const steps = selection ? [selection] : all;
	const gradle = spawnSync('./gradlew', [
		'tutorialTest', '-Pkore.tutorial=true', '-Pkore.ios=false', '--build-cache', '--parallel', '--console=plain',
		...(selection ? [`-Pkore.tutorial.step=${selection}`] : []),
	], { cwd: root, stdio: 'inherit' });
	if (gradle.error) throw gradle.error;
	if (gradle.status !== 0) throw new Error(`Gradle falló (${gradle.status ?? gradle.signal})`);

	const staged = await mkdtemp(join(tmpdir(), 'kore-tutorial-'));
	try {
		for (const step of steps) await stage(step, staged);
		const extras = selection ? [] : await undeclaredOutputs(all);
		if (check) {
			const results = [];
			for (const step of steps) results.push(await verify(step, staged));
			for (const path of extras) console.error(`${path}: datos de un paso no declarado`);
			if (results.includes(false) || extras.length) throw new Error('Revisa las diferencias y ejecuta npm run record');
		} else {
			for (const step of steps) await record(step, staged);
			for (const path of extras) await rm(join(data, path), { recursive: true, force: true });
		}
		console.log(`${steps.join(', ')}: ${check ? 'verificado' : 'grabado'}`);
	} finally {
		await rm(staged, { recursive: true, force: true });
	}
}

main().catch((error) => {
	console.error(error.message);
	process.exitCode = 1;
});
