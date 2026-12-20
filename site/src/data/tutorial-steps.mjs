// Use project names for recordings and step numbers for progress. Published pages still use Spanish URLs.
export const tutorialSteps = [
	{ slug: '01-installation', pageSlug: '01-instalacion', title: 'Instalación', summary: 'Configura Compose Desktop, KSP y el plugin de Kore.' },
	{ slug: '02-viewmodel', title: 'ViewModel y acciones', summary: 'Carga tareas de ejemplo con el primer intent y su acción.' },
	{ slug: '03-state-intents', pageSlug: '03-estado-intents', title: 'Estado e intents', summary: 'Edita el borrador y agrega tareas.' },
	{ slug: '04-effects', pageSlug: '04-efectos', title: 'Efectos', summary: 'Devuelve el foco al campo de entrada después de agregar una tarea.' },
	{ slug: '05-compose', title: 'Compose', summary: 'Conecta el estado, los gestos y los efectos a la pantalla con Stateful.' },
	{ slug: '06-substates', title: 'Substates', summary: 'Confirma con un diálogo, edita en un panel inferior y avisa con un snackbar.' },
	{ slug: '07-loading-errors', pageSlug: '07-carga-errores', title: 'Carga y errores', summary: 'Muestra la carga global y permite reintentar una recarga fallida.' },
	{ slug: '08-signals', pageSlug: '08-senales', title: 'Señales', summary: 'Pide a otra pantalla que recargue sus datos con AppSignal.' },
	{ slug: '09-tests', title: 'Pruebas', summary: 'Comprueba estados, efectos y temporizadores con kore-test.' },
	{ slug: '10-layers', pageSlug: '10-capas', title: 'Capas', summary: 'Extrae casos de uso, repositorios y fuentes de datos.' },
	{ slug: '11-injection', pageSlug: '11-inyeccion', title: 'Inyección', summary: 'Declara registros con @Single, @Factory y @Named.' },
	{ slug: '12-networking', pageSlug: '12-red', title: 'Red', summary: 'Conecta una API y prueba sus respuestas con un motor HTTP simulado.' },
	{ slug: '13-multimodule', pageSlug: '13-multimodulo', title: 'Multimódulo', summary: 'Separa la app, las features y la red, y arranca con startKore().' },
].map((step) => ({ id: step.slug.slice(0, 2), pageSlug: step.slug, ...step }));
