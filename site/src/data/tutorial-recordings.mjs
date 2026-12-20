// Check every branch in the aggregate build’s generated dispatch files
// against the intent/action pairs observed in the tests.
const sources = (module, file) => `${module}/build/generated/ksp/main/kotlin/${file}.kt`;
const dispatch = (module, pkg, viewModel) => ({
	viewModel,
	file: sources(module, `${pkg}/${viewModel}Dispatch`),
});
const stage = (module, dispatches) => ({ module, dispatches });
const taskDispatches = (module) => ['TasksViewModel', 'RefreshViewModel']
	.map((name) => dispatch(module, 'tutorial/tasks', name));

export const tutorialRecordings = {
	'01-installation': stage('app', [dispatch('app', 'tutorial', 'TasksViewModel')]),
	'02-viewmodel': stage('app', [dispatch('app', 'tutorial', 'TasksViewModel')]),
	'03-state-intents': stage('app', [dispatch('app', 'tutorial', 'TasksViewModel')]),
	'04-effects': stage('app', [dispatch('app', 'tutorial', 'TasksViewModel')]),
	'05-compose': stage('app', [dispatch('app', 'tutorial/tasks', 'TasksViewModel')]),
	'06-substates': stage('app', [dispatch('app', 'tutorial/tasks', 'TasksViewModel')]),
	'07-loading-errors': stage('app', [dispatch('app', 'tutorial/tasks', 'TasksViewModel')]),
	'08-signals': stage('app', taskDispatches('app')),
	'09-tests': stage('app', taskDispatches('app')),
	'10-layers': stage('app', taskDispatches('app')),
	'11-injection': stage('app', taskDispatches('app')),
	'12-networking': stage('app', taskDispatches('app')),
	'13-multimodule': stage('tasks', taskDispatches('tasks')),
};
