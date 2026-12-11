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
	'03-estado-intents': stage('app', [dispatch('app', 'tutorial', 'TasksViewModel')]),
	'04-efectos': stage('app', [dispatch('app', 'tutorial', 'TasksViewModel')]),
	'05-compose': stage('app', [dispatch('app', 'tutorial/tasks', 'TasksViewModel')]),
	'06-substates': stage('app', [dispatch('app', 'tutorial/tasks', 'TasksViewModel')]),
	'07-carga-errores': stage('app', [dispatch('app', 'tutorial/tasks', 'TasksViewModel')]),
	'08-senales': stage('app', taskDispatches('app')),
	'09-tests': stage('app', taskDispatches('app')),
	'10-capas': stage('app', taskDispatches('app')),
	'11-inyeccion': stage('app', taskDispatches('app'), [
		sources('app', 'tutorial/KoreModules'),
		sources('app', 'com/gucodero/kore/generated/KoreModule__ctutorial_c11_x002dinyeccion_capp'),
	]),
	'12-red': stage('app', taskDispatches('app'), [
		sources('app', 'tutorial/tasks/TasksRemoteDSImpl'),
		sources('app', 'tutorial/tasks/TasksRepositoryQueued'),
	]),
	'13-multimodulo': stage('tasks', taskDispatches('tasks'), [
		sources('app', 'tutorial/KoreModules'),
		sources('tasks', 'tutorial/tasks/TasksRemoteDSImpl'),
		sources('tasks', 'tutorial/tasks/TasksRepositoryQueued'),
		sources('tasks', 'com/gucodero/kore/generated/KoreModule__ctutorial_c13_x002dmultimodulo_ctasks'),
		sources('network', 'com/gucodero/kore/generated/KoreModule__ctutorial_c13_x002dmultimodulo_cnetwork'),
	]),
};
