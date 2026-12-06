// @ts-check
import { readFileSync } from 'node:fs';
import { defineConfig } from 'astro/config';
import starlight from '@astrojs/starlight';
import starlightLinksValidator from 'starlight-links-validator';
import { tutorialSteps } from './src/data/tutorial-steps.mjs';

const repo = 'https://github.com/gucodero/kore';
const base = '/kore';
const errorsPath = `${base}/referencia/errores`;
/** @type {{ diagnostics: { anchor: string }[] }} */
const catalog = JSON.parse(readFileSync(new URL('./src/data/diagnostics.json', import.meta.url), 'utf8'));
const diagnosticAnchors = new Set(catalog.diagnostics.map(({ anchor }) => anchor));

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
			sidebar: [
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
						{ slug: 'guias/viewmodel' },
						{ slug: 'guias/compose' },
						{ slug: 'guias/substates' },
						{ slug: 'guias/carga-errores' },
						{ slug: 'guias/senales' },
						{ slug: 'guias/pruebas' },
						{ slug: 'guias/capas' },
						{ slug: 'guias/ktorfit' },
						{ slug: 'guias/multimodulo' },
						{ slug: 'guias/migracion' },
					],
				},
				{
					label: 'Referencia',
					items: [
						{ slug: 'referencia/anotaciones' },
						{ slug: 'referencia/plugin' },
						{ slug: 'referencia/ksp' },
						{ slug: 'referencia/archivos-generados' },
						{ slug: 'referencia/errores' },
						{ slug: 'referencia/versiones' },
						{ slug: 'referencia/limites' },
					],
				},
			],
			plugins: [
				{
					name: 'kore-scrollable-tables',
					hooks: {
						'config:setup'({ astroConfig }) {
							const processor = astroConfig.markdown.processor;
							if (processor.name !== 'satteri') return;
							processor.options.hastPlugins.push({
								name: 'kore-scrollable-tables',
								element: {
									filter: ['table'],
									visit(node, context) {
										context.wrapNode(node, {
											type: 'element',
											tagName: 'div',
											properties: { className: ['kore-table-scroll'], tabIndex: 0, role: 'region', ariaLabel: 'Tabla desplazable' },
											children: [],
										});
									},
								},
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
	],
});
