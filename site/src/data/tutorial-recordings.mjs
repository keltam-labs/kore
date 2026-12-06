// Archivos exportados desde el KSP del build agregado. Cada despacho enumerado
// se coteja completo con los pares intent/acción observados en los tests.
const sources = (module, file) => `${module}/build/generated/ksp/main/kotlin/${file}.kt`;
const dispatch = (module, pkg, viewModel) => ({
	viewModel,
	file: sources(module, `${pkg}/${viewModel}Dispatch`),
});
const stage = (module, dispatches, generated = []) => ({ module, dispatches, generated });
const taskDispatches = (module) => ['TasksViewModel', 'RefreshViewModel']
	.map((name) => dispatch(module, 'tutorial/tasks', name));

export const tutorialRecordings = {
	'01-instalacion': stage('app', [dispatch('app', 'tutorial', 'TasksViewModel')]),
	'02-viewmodel': stage('app', [dispatch('app', 'tutorial', 'TasksViewModel')]),
	'12-ktorfit': stage('app', taskDispatches('app')),
	'13-multimodulo': stage('tasks', taskDispatches('tasks'), [
		sources('app', 'tutorial/KoreModules'),
		sources('tasks', 'com/gucodero/kore/generated/KoreModule__ctutorial_c13_x002dmultimodulo_ctasks'),
		sources('network', 'com/gucodero/kore/generated/KoreModule__ctutorial_c13_x002dmultimodulo_cnetwork'),
	]),
};
