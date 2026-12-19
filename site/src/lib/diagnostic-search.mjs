function normalize(text) {
	return text.toLowerCase().normalize('NFD').replace(/\p{Diacritic}/gu, '').replace(/\s+/g, ' ');
}

export function diagnosticMatcher(template) {
	const message = template.replaceAll('`', '');
	const normalized = normalize(message);
	const pattern = message.split(/( \(de <id>\)|<[^<>]+>|\bN\b|…)/u).map((part, index) => {
		if (index % 2 === 0) return normalizeLiteral(part);
		if (part === ' (de <id>)') return '(?: \\(de .+?\\))?';
		if (part === 'N') return '\\d+';
		return '.*?';
	}).join('');
	const exact = new RegExp(`^${pattern}$`, 'u');

	return (query) => {
		const input = normalize(query.replaceAll('`', '')).trim().replace(/ no se pudo determinar la identidad con certeza\.$/u, '');
		if (input.split(' ').every((term) => normalized.includes(term))) return true;

		// KSP puede anteponer la ruta y las coordenadas al copiar una línea del build.
		const prefix = input.indexOf('[kore] ');
		return exact.test(prefix === -1 ? `[kore] ${input}` : input.slice(prefix));
	};
}

function normalizeLiteral(text) {
	return normalize(text).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}
