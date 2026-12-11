import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { diagnosticMatcher } from '../src/lib/diagnostic-search.mjs';

const { diagnostics } = JSON.parse(readFileSync(new URL('../src/data/diagnostics.json', import.meta.url), 'utf8'));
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

test('conserva la búsqueda parcial sin distinguir mayúsculas ni tildes', () => {
	assert.ok(find('  PARAMETROS   clase ').some(({ message }) => message.includes('la clase de parámetros')));
	assert.deepEqual(find('mensaje inexistente'), []);
});
