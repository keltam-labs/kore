// Se admite una traducción parcial, incluso de un único campo.
export function diagnosticText(entry, locale) {
	const { es, en, ...metadata } = entry;
	return { ...metadata, ...es, ...(locale === 'en' && en) };
}
