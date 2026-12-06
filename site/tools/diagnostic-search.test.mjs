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

test('encuentra diagnósticos de Ktorfit con listas, cantidades y origen opcional', () => {
	const duplicate = '[Kore] Hay N instancias de Ktorfit por defecto (@KtorfitInstance sin name), y solo puede haber una: …';
	assert.deepEqual(find('[Kore] Hay 2 instancias de Ktorfit por defecto (@KtorfitInstance sin name), y solo puede haber una: app.notes.a, app.notes.b')
		.map(({ message }) => message), [duplicate]);

	const missing = '[Kore] @Api `<X>` (de `<id>`) pide la instancia de Ktorfit por defecto, pero ni la app ni sus features la declaran con @KtorfitInstance';
	const report = '[Kore] @Api app.AppApi pide la instancia de Ktorfit por defecto, pero ni la app ni sus features la declaran con @KtorfitInstance';
	for (const query of [report, report.replace(' pide', ' (de app.AppKore) pide')]) {
		assert.deepEqual(find(query).map(({ message }) => message), [missing]);
	}
});

test('conserva la búsqueda parcial sin distinguir mayúsculas ni tildes', () => {
	assert.ok(find('  PARAMETROS   clase ').some(({ message }) => message.includes('la clase de parámetros')));
	assert.deepEqual(find('mensaje inexistente'), []);
});
