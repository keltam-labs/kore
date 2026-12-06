const idPattern = /^[a-z0-9]+(-[a-z0-9]+)*$/;
const object = (value) => value !== null && typeof value === 'object' && !Array.isArray(value);
const text = (value) => typeof value === 'string' && value.length > 0;
const optionalText = (value) => value === null || text(value);

function requireId(value, ids, fail) {
	if (!idPattern.test(value) || typeof value !== 'string') fail(`id inválido ${value}`);
	if (ids.has(value)) fail(`id repetido ${value}`);
	ids.add(value);
}

function changes(value, kinds) {
	if (!Array.isArray(value)) return false;
	const keys = new Set();
	return value.every((change) => {
		if (!object(change) || !text(change.key) || keys.has(change.key) ||
			!kinds.includes(change.kind) || !('before' in change) || !('after' in change)) return false;
		keys.add(change.key);
		return true;
	});
}

export function validateRecording(step, data) {
	const fail = (detail) => { throw new Error(`${step}/${detail}`); };
	if (!object(data) || data.version !== 1 || data.step !== step ||
		!Array.isArray(data.scenarios) || !data.scenarios.length) {
		fail('grabación inválida (se espera versión 1 y al menos un escenario)');
	}
	const scenarios = new Set();
	const ids = new Set();
	for (const scenario of data.scenarios) {
		const failScenario = (detail) => fail(`${scenario?.id ?? '?'}: ${detail}`);
		requireId(scenario?.id, scenarios, failScenario);
		if (!text(scenario.label) || !Array.isArray(scenario.events) || !scenario.events.length) {
			failScenario('faltan la etiqueta o los eventos');
		}
		for (const e of scenario.events) {
			requireId(e?.id, ids, failScenario);
			const validIntent = e.intent === null
				? e.action === null && !e.dispatchFailed
				: object(e.intent) && text(e.intent.type) && object(e.intent.parameters) && text(e.action);
			if (!text(e.viewModel) || !['initialization', 'ui', 'signal', 'http', 'timer'].includes(e.origin) ||
				!validIntent || typeof e.dispatchFailed !== 'boolean' || !optionalText(e.callback) ||
				!optionalText(e.related) || !object(e.before) || !object(e.after) ||
				!Array.isArray(e.effects) || !e.effects.every((effect) => object(effect) && text(effect.type)) ||
				!changes(e.diff, ['added', 'removed', 'changed']) ||
				!changes(e.substates, ['opened', 'closed', 'replaced'])) {
				failScenario(`evento ${e.id} inválido`);
			}
		}
	}
	for (const scenario of data.scenarios) {
		for (const e of scenario.events) {
			if (e.related !== null && !ids.has(e.related)) fail(`${scenario.id}: ${e.id} apunta a ${e.related}, que falta`);
		}
	}
	return data;
}
