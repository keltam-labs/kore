// @ts-check
import { readFileSync } from 'node:fs';
import { defineConfig } from 'astro/config';
import starlight from '@astrojs/starlight';
import starlightLinksValidator from 'starlight-links-validator';
import { llms } from './scripts/llms.mjs';
import { tutorialSteps } from './src/data/tutorial-steps.mjs';

const repo = 'https://github.com/gucodero/kore';
const base = '/kore';
const errorsPath = `${base}/referencia/errores`;
/** @type {{ diagnostics: { anchor: string }[] }} */
const catalog = JSON.parse(readFileSync(new URL('./src/data/diagnostics.json', import.meta.url), 'utf8'));
const diagnosticAnchors = new Set(catalog.diagnostics.map(({ anchor }) => anchor));

const sidebar = [
	{
		label: 'Tutorial',
		items: [
			{ label: 'Qué vas a construir', slug: 'tutorial' },
			...tutorialSteps.map(({ slug }) => ({ slug: `tutorial/${slug}` })),
		],
	},
	{
		label: 'Guías',
		items: [
			{ slug: 'guias/conceptos' },
			{ slug: 'guias/organizacion' },
			{ slug: 'guias/viewmodel' },
			{ slug: 'guias/compose' },
			{ slug: 'guias/navegacion' },
			{ slug: 'guias/navegacion-avanzada' },
			{ slug: 'guias/deep-links' },
			{ slug: 'guias/driver' },
			{ slug: 'guias/mcp' },
			{ slug: 'guias/agente' },
			{ slug: 'guias/kore-agent-ui' },
			{ slug: 'guias/kore-speech' },
			{ slug: 'guias/substates' },
			{ slug: 'guias/carga-errores' },
			{ slug: 'guias/senales' },
			{ slug: 'guias/pruebas' },
			{ slug: 'guias/capas' },
			{ slug: 'guias/resultado' },
			{ slug: 'guias/coordinacion' },
			{ slug: 'guias/red' },
			{ slug: 'guias/multimodulo' },
		],
	},
	{
		label: 'Referencia',
		items: [
			{ slug: 'referencia/anotaciones' },
			{ slug: 'referencia/cli' },
			{ slug: 'referencia/kore-json' },
			{ slug: 'referencia/kore-spec' },
			{ slug: 'referencia/plugin' },
			{ slug: 'referencia/ksp' },
			{ slug: 'referencia/archivos-generados' },
			{ slug: 'referencia/errores' },
			{ slug: 'referencia/versiones' },
			{ slug: 'referencia/limites' },
		],
	},
];

export default defineConfig({
	site: 'https://gucodero.github.io',
	base,
	trailingSlash: 'always',
	integrations: [
		starlight({
			title: 'Kore',
			description: 'Guía interactiva de Kore, framework MVI para Kotlin y Compose Multiplatform.',
			logo: {
				light: './src/assets/isotipo.svg',
				dark: './src/assets/isotipo-oscuro.svg',
				alt: 'Kore',
			},
			favicon: '/favicon.svg',
			defaultLocale: 'root',
			locales: { root: { label: 'Español', lang: 'es' } },
			social: [{ icon: 'github', label: 'GitHub', href: repo }],
			editLink: { baseUrl: `${repo}/edit/main/site/` },
			customCss: [
				'@fontsource-variable/inter',
				'@fontsource-variable/jetbrains-mono',
				'./src/styles/theme.css',
			],
			components: { Sidebar: './src/components/overrides/Sidebar.astro' },
			sidebar,
			plugins: [
				{
					name: 'kore-scrollable-tables',
					hooks: {
						'config:setup'({ astroConfig }) {
							const processor = astroConfig.markdown.processor;
							if (processor?.name !== 'satteri' || !Array.isArray(processor.options?.hastPlugins)) {
								throw new Error('[kore-scrollable-tables] Se requiere el procesador Markdown satteri con hastPlugins.');
							}
							processor.options.hastPlugins.push(() => {
								let tableNumber = 0;
								return {
									name: 'kore-scrollable-tables',
									element: {
										filter: ['table'],
										visit(node, context) {
											const caption = node.children.find((child) => child.type === 'element' && child.tagName === 'caption');
											const siblings = context.parent(node)?.children ?? [];
											const heading = siblings.slice(0, context.indexOf(node) ?? 0).findLast((child) =>
												child.type === 'element' && (/^h[1-6]$/.test(child.tagName)
													|| (Array.isArray(child.properties.className) && child.properties.className.includes('sl-heading-wrapper'))),
											);
											const headingText = heading?.type === 'element' && heading.tagName === 'div'
												? heading.children.find((child) => child.type === 'element' && /^h[1-6]$/.test(child.tagName))
												: heading;
											const label = caption ?? headingText;
											const name = label ? context.textContent(label).trim() : '';
											const number = ++tableNumber;
											context.wrapNode(node, {
												type: 'element',
												tagName: 'div',
												properties: {
													className: ['kore-table-scroll'],
													tabIndex: 0,
													role: 'region',
													ariaLabel: name ? `Tabla ${number} · ${name}` : `Tabla ${number}`,
												},
												children: [],
											});
										},
									},
								};
							});
						},
					},
				},
				starlightLinksValidator({
					// Los ids los genera el explorador, fuera del MDX que ve el validador.
					exclude: ({ link, slug }) => {
						const [path, anchor, extra] = link.split('#');
						return (path.replace(/\/$/, '') === errorsPath || (!path && `/${slug}` === errorsPath))
							&& extra === undefined && diagnosticAnchors.has(anchor);
					},
				}),
			],
		}),
		llms(sidebar),
	],
});
