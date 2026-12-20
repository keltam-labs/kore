import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { diagnosticMatcher } from '../src/lib/diagnostic-search.mjs';
import { diagnosticText } from '../src/lib/diagnostic-text.mjs';

const catalog = JSON.parse(readFileSync(new URL('../src/data/diagnostics.json', import.meta.url), 'utf8'));
const diagnostics = catalog.diagnostics.map((entry) => diagnosticText(entry, 'es'));
const legacy = JSON.parse(readFileSync(new URL('../src/data/diagnostics.legacy-es.json', import.meta.url), 'utf8'));
const matchers = diagnostics.map(({ id, message }) => diagnosticMatcher(message, legacy[id]));
const find = (query) => diagnostics.filter((_, index) => matchers[index](query));

test('encuentra mensajes del procesador con nombres concretos', () => {
	// Mensajes de LayersProcessorTest, con el prefijo que agrega Kore.
	const cases = [
		['[Kore] @UseCase app.products.Read must be named <Base>UC', '@UseCase `<X>` must be named <Base>UC'],
		['[Kore] @UseCase app.products.SaveUC: result class SaveOutcome must be named SaveResult',
			'@UseCase `<X>`: result class `<type>` must be named `<expected name>`'],
		['e: file:///src/Owner.kt:12:5 [Kore] @Factory app.products.Owner.create must be a top-level function',
			'`<registration>` must be a top-level function'],
		['[Kore] @UseCase CreateTask must be named <Base>UC', '@UseCase `<X>` must be named <Base>UC'],
	];

	for (const [query, template] of cases) {
		assert.deepEqual(find(query).map(({ message }) => message), [`[Kore] ${template}`]);
	}
});

test('encuentra diagnósticos de clientes, contratos HTTP, mappers y colas', () => {
	const cases = [
		['The HttpClient named "status" is declared more than once: app.a, app.b',
			'The HttpClient named "`<n>`" is declared more than once: …'],
		['@RemoteDS app.NotesRemoteDS requests the default HttpClient (from :notes), but neither the app nor its features declare it with @HttpClientInstance',
			'@RemoteDS `<X>` requests the default HttpClient (from `<id>`), but neither the app nor its features declare it with @HttpClientInstance'],
		['@RemoteDS app.NotesRemoteDS.list must return NetworkOutput<T>',
			'@RemoteDS `<X>` must return NetworkOutput<T>'],
		['@DtoMapper app.toNota must be named toNote',
			'@DtoMapper `<X>` must be named `<name>`'],
		['@QueueKey app.NotesRepositoryImpl.delete(id) requires a type with structural equality',
			'@QueueKey `<X>`(`<p>`) requires a type with structural equality'],
	];
	for (const [query, template] of cases) {
		assert.deepEqual(find(`[Kore] ${query}`).map(({ message }) => message), [`[Kore] ${template}`]);
	}
});

test('givenBlankQualifierErrors_whenSearching_thenFindsOneCorrectionPerAnnotation', () => {
	for (const annotation of ['@Single', '@Factory', '@HttpClientInstance', '@Named']) {
		const query = `[Kore] ${annotation}: the name cannot be blank. Omit it for an unnamed registration`;
		assert.deepEqual(find(query).map(({ message }) => message), [query]);
	}
});

test('givenDispatchAndContextErrors_whenSearching_thenFindsOneCorrectionPerMessage', () => {
	for (const message of [
		'@KoreModel classes app.f.Notes.Editor, app.f.NotesEditor generate the same file NotesEditorDispatch.kt',
		...['@Single app.text', '@Factory app.size', '@HttpClientInstance notes.client', '@Action all',
			'@KoreScreen', '@KoreShell'].map((label) => `${label} does not support context parameters`),
	]) {
		const matches = find(`[Kore] ${message}`);
		assert.equal(matches.length, 1, message);
		assert.match(matches[0].id, /^kore-d\d{4}$/);
	}
});

test('givenColorDiagnostic_whenSearchingWithFileAndLine_thenFindsTemplate', () => {
	const query = '[Kore] Screen.kt:12 Color.Black hardcodes a color. Use a color role from <Prefix>Theme.colors.';
	assert.deepEqual(find(query).map(({ message }) => message), [
		'[Kore] `<file>`:N Color.`<color>` hardcodes a color. Use a color role from `<Prefix>Theme.colors`.',
	]);
});

test('givenMaterialDiagnostics_whenSearchingCopiedMessages_thenFindsEachThemeRole', () => {
	for (const [member, role] of [
		['colorScheme', 'colors'], ['typography', 'typography'], ['shapes', 'shapes'],
	]) {
		const query = `w: [Kore] Screen.kt:12 Reading MaterialTheme.${member} directly uses the Material theme. Read ${role} from the design system's theme object. The identity could not be determined with certainty.`;
		assert.deepEqual(find(query).map(({ message }) => message), [
			`[Kore] \`<file>\`:N Reading \`MaterialTheme.${member}\` directly uses the Material theme. Read ${role} from the design system's theme object.`,
		]);
	}
});

test('conserva la búsqueda parcial sin distinguir mayúsculas ni tildes', () => {
	assert.ok(find('  PARAMETROS   clase ').some(({ message }) => message.includes('parameter class')));
	assert.deepEqual(find('mensaje inexistente'), []);
});

test('encuentra los diagnósticos de E3 del compilador y del plugin de Gradle', () => {
	for (const message of [
		'e: file:///src/Example.kt:3:4 [Kore] E3: name the argument: `value = …`',
		'[Kore] E3 disabled: requires Kotlin 2.5.x, but the project uses 2.6.0. To silence this warning, use kore { namedArguments = false }.',
		'[Kore] The koreNameArguments migration requires Kotlin 2.5.x. Current version: 2.4.21.',
	]) {
		assert.deepEqual(find(message).map(({ group }) => group), ['Estilo de Kotlin']);
	}
});

test('encuentra el aviso de Mokkery con la versión y la indicación del plugin', () => {
	const message = '[Kore] Mokkery disabled: requires Kotlin 2.5.x, but the project uses 2.4.21. To silence this warning, use kore { mocks = false }.';
	assert.deepEqual(find(message).map(({ group }) => group), ['Mocks']);
});

test('conserva la búsqueda de los avisos y errores anteriores de E3 y Mokkery', () => {
	for (const [id, message] of [
		['kore-d0001', '[Kore] E3: nombra el argumento: `value = …`'],
		['kore-d0002', '[Kore] La migración koreNameArguments requiere Kotlin 2.5.x. Versión actual: 2.4.21.'],
		['kore-d0003', '[Kore] E3 desactivado: requiere Kotlin 2.5.x, el proyecto usa 2.6.0.'],
		['kore-d0004', '[Kore] Mokkery desactivado: requiere Kotlin 2.5.x, el proyecto usa 2.4.21.'],
	]) {
		assert.deepEqual(find(message).map((entry) => entry.id), [id]);
	}
});

test('el enlace publicado del caso de uso y su id llevan al mismo diagnóstico', () => {
	const entry = diagnostics.find(({ legacyAnchor }) => legacyAnchor === 'kore-e7c78b507995');
	assert.equal(entry.id, 'kore-d0166');
	assert.deepEqual(find('[Kore] @UseCase CreateTask must be named <Base>UC'), [entry]);
	assert.deepEqual(find('[Kore] @UseCase CreateTask debe llamarse <Base>UC'), [entry]);
	const anchors = diagnostics.flatMap(({ id, legacyAnchor }) => legacyAnchor ? [id, legacyAnchor] : [id]);
	assert.equal(new Set(anchors).size, anchors.length);
});

test('elige el idioma por campo y conserva ambos enlaces al cambiar el mensaje', () => {
	const { id, legacyAnchor, es } = catalog.diagnostics[0];
	const entry = { id, legacyAnchor, es, en: { message: '[Kore] A <name>' } };
	assert.deepEqual(diagnosticText(entry, 'es'), { id, legacyAnchor, ...es });
	assert.deepEqual(diagnosticText(entry, 'en'), { id, legacyAnchor, ...es, message: entry.en.message });
	assert.ok(diagnosticMatcher(diagnosticText(entry, 'en').message)('[Kore] A Demo'));
	assert.deepEqual(diagnosticText({ es }, 'en'), es);
});

test('conserva el mensaje de KSP al cambiar de idioma y acepta el texto anterior', () => {
	for (const [id, previous] of Object.entries(legacy)) {
		const entry = catalog.diagnostics.find((item) => item.id === id);
		assert.ok(entry, id);
		assert.equal(diagnosticText(entry, 'en').message, entry.es.message);
		assert.notEqual(entry.es.message, previous);
		assert.ok(entry.en.correction, id);
		if (entry.severity === 'warning') assert.ok(entry.en.context, id);
		assert.ok(find(previous).some((match) => match.id === id), id);
	}
});

test('reconoce avisos ambiguos anteriores y clientes con o sin módulo de origen', () => {
	const warning = 'w: [Kore] Screen.kt:12 Color.Black fija un color. Usa un color por rol de <Prefijo>Theme.colors. No se pudo determinar la identidad con certeza.';
	assert.deepEqual(find(warning).map(({ id }) => id), ['kore-d0031']);
	for (const origin of ['', ' (from :notes)']) {
		const query = `@RemoteDS app.NotesRemoteDS requests the default HttpClient${origin}, but neither the app nor its features declare it with @HttpClientInstance`;
		assert.deepEqual(find(query).map(({ id }) => id), ['kore-d0161']);
	}
});
