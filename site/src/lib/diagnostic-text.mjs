export function diagnosticText({ es, en, ...shared }, locale) {
	return { ...shared, ...(locale === 'es' ? es : en) };
}
