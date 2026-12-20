import en from '../content/i18n/en.json';
import es from '../content/i18n/es.json';

export function ui(locale: string | undefined): typeof en {
	return locale === 'es' ? es : en;
}
