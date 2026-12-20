// These paths now serve English pages. Only old Spanish headings identify a legacy URL.
const common = ['pruébalo', 'archivos-del-proyecto', 'punto-de-control'];
export const legacyFragments: Record<string, string[]> = {
	'': ['validacion', 'pilares', 'flujo', 'empezar'],
	tutorial: ['pasos-del-tutorial', 'guías-para-acompañar-los-pasos'],
	'tutorial/02-viewmodel': ['del-intent-a-la-acción', ...common],
	'tutorial/05-compose': ['conecta-el-foco', ...common],
	'tutorial/06-substates': ['abre-y-cierra-una-confirmación', ...common],
	'tutorial/09-tests': ['controla-el-reloj', 'comprueba-el-destino-visible', ...common],
};
