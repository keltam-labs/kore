// Project folders and pages share a slug. Progress uses the stable step number.
export const tutorialSteps = [
	'01-installation',
	'02-viewmodel',
	'03-state-intents',
	'04-effects',
	'05-compose',
	'06-substates',
	'07-loading-errors',
	'08-signals',
	'09-tests',
	'10-layers',
	'11-injection',
	'12-networking',
	'13-multimodule',
].map((slug) => ({ slug, id: slug.slice(0, 2) }));
