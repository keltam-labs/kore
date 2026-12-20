import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { diagnosticMatcher } from '../src/lib/diagnostic-search.mjs';
import { diagnosticText } from '../src/lib/diagnostic-text.mjs';

const catalog = JSON.parse(readFileSync(new URL('../src/data/diagnostics.json', import.meta.url), 'utf8'));
const diagnostics = catalog.diagnostics.map((entry) => diagnosticText(entry, 'es'));
const matchers = diagnostics.map(({ message }) => diagnosticMatcher(message));
const find = (query) => diagnostics.filter((_, index) => matchers[index](query));

test('encuentra mensajes del procesador con nombres concretos', () => {
	// Mensajes de LayersProcessorTest, con el prefijo que agrega Kore.
	const cases = [
		['[Kore] @UseCase app.products.Read debe llamarse <Base>UC', '@UseCase `<X>` debe llamarse <Base>UC'],
		['[Kore] @UseCase app.products.SaveUC: la clase de resultado SaveOutcome debe llamarse SaveResult',
			'@UseCase `<X>`: la clase de resultado `<tipo>` debe llamarse `<nombre esperado>`'],
		['e: file:///src/Owner.kt:12:5 [Kore] @Factory app.products.Owner.create debe ser una función de primer nivel',
			'`<registro>` debe ser una función de primer nivel'],
		['[Kore] @UseCase CreateTask debe llamarse <Base>UC', '@UseCase `<X>` debe llamarse <Base>UC'],
	];

	for (const [query, template] of cases) {
		assert.deepEqual(find(query).map(({ message }) => message), [`[Kore] ${template}`]);
	}
});

test('encuentra diagnósticos de clientes, contratos HTTP, mappers y colas', () => {
	const cases = [
		['El HttpClient con nombre "status" se declara más de una vez: app.a, app.b',
			'El HttpClient con nombre "`<n>`" se declara más de una vez: …'],
		['@RemoteDS app.NotesRemoteDS pide el HttpClient por defecto (de :notes), pero ni la app ni sus features lo declaran con @HttpClientInstance',
			'@RemoteDS `<X>` pide el HttpClient por defecto (de `<id>`), pero ni la app ni sus features lo declaran con @HttpClientInstance'],
		['@RemoteDS app.NotesRemoteDS.list debe devolver NetworkOutput<T>',
			'@RemoteDS `<X>` debe devolver NetworkOutput<T>'],
		['@DtoMapper app.toNota debe llamarse toNote',
			'@DtoMapper `<X>` debe llamarse `<nombre>`'],
		['@QueueKey app.NotesRepositoryImpl.delete(id) requiere un tipo con igualdad estructural',
			'@QueueKey `<X>`(`<p>`) requiere un tipo con igualdad estructural'],
	];
	for (const [query, template] of cases) {
		assert.deepEqual(find(`[Kore] ${query}`).map(({ message }) => message), [`[Kore] ${template}`]);
	}
});

test('givenBlankQualifierErrors_whenSearching_thenFindsOneCorrectionPerAnnotation', () => {
	for (const annotation of ['@Single', '@Factory', '@HttpClientInstance', '@Named']) {
		const query = `[Kore] ${annotation}: el nombre no puede quedar en blanco. Omítelo para el registro sin nombre`;
		assert.deepEqual(find(query).map(({ message }) => message), [query]);
	}
});

test('givenDispatchAndContextErrors_whenSearching_thenFindsOneCorrectionPerMessage', () => {
	for (const message of [
		'Los @KoreModel app.f.Notes.Editor, app.f.NotesEditor generan el mismo archivo NotesEditorDispatch.kt',
		...['@Single app.text', '@Factory app.size', '@HttpClientInstance notes.client', 'La @Action all',
			'@KoreScreen', '@KoreShell'].map((label) => `${label} no admite parámetros de contexto`),
	]) {
		const matches = find(`[Kore] ${message}`);
		assert.equal(matches.length, 1, message);
		assert.match(matches[0].id, /^kore-d\d{4}$/);
	}
});

test('givenColorDiagnostic_whenSearchingWithFileAndLine_thenFindsTemplate', () => {
	const query = '[Kore] Screen.kt:12 Color.Black fija un color. Usa un color por rol de <Prefijo>Theme.colors.';
	assert.deepEqual(find(query).map(({ message }) => message), [
		'[Kore] `<archivo>`:N Color.`<color>` fija un color. Usa un color por rol de `<Prefijo>Theme.colors`.',
	]);
});

test('givenMaterialDiagnostics_whenSearchingCopiedMessages_thenFindsEachThemeRole', () => {
	for (const [member, role] of [
		['colorScheme', 'los colores'], ['typography', 'la tipografía'], ['shapes', 'las formas'],
	]) {
		const query = `w: [Kore] Screen.kt:12 La lectura directa de MaterialTheme.${member} usa el tema de Material. Lee ${role} del objeto del tema del design system. No se pudo determinar la identidad con certeza.`;
		assert.deepEqual(find(query).map(({ message }) => message), [
			`[Kore] \`<archivo>\`:N La lectura directa de \`MaterialTheme.${member}\` usa el tema de Material. Lee ${role} del objeto del tema del design system.`,
		]);
	}
});

test('conserva la búsqueda parcial sin distinguir mayúsculas ni tildes', () => {
	assert.ok(find('  PARAMETROS   clase ').some(({ message }) => message.includes('la clase de parámetros')));
	assert.deepEqual(find('mensaje inexistente'), []);
});

test('encuentra los diagnósticos de E3 del compilador y del plugin de Gradle', () => {
	for (const message of [
		'e: file:///src/Example.kt:3:4 [Kore] E3: nombra el argumento: `value = …`',
		'[Kore] E3 desactivado: requiere Kotlin 2.5.x, el proyecto usa 2.6.0. Para silenciar el aviso usa kore { namedArguments = false }.',
		'[Kore] La migración koreNameArguments requiere Kotlin 2.5.x. Versión actual: 2.4.21.',
	]) {
		assert.deepEqual(find(message).map(({ group }) => group), ['Estilo de Kotlin']);
	}
});

test('encuentra el aviso de Mokkery con la versión y la indicación del plugin', () => {
	const message = '[Kore] Mokkery desactivado: requiere Kotlin 2.5.x, el proyecto usa 2.4.21. Para silenciar el aviso usa kore { mocks = false }.';
	assert.deepEqual(find(message).map(({ group }) => group), ['Mocks']);
});

test('el enlace publicado del caso de uso y su id llevan al mismo diagnóstico', () => {
	const entry = diagnostics.find(({ legacyAnchor }) => legacyAnchor === 'kore-e7c78b507995');
	assert.equal(entry.id, 'kore-d0166');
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
