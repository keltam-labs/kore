// @ts-check
import { readFileSync } from 'node:fs';
import { defineConfig } from 'astro/config';
import starlight from '@astrojs/starlight';
import starlightLinksValidator from 'starlight-links-validator';
import { redirects } from './scripts/redirects.mjs';
import { llms } from './scripts/llms.mjs';
import { tutorialSteps } from './src/data/tutorial-steps.mjs';

const base = '/kore';
const errorPages = new Set([`${base}/reference/errors`, `${base}/es/reference/errors`]);
/** @type {{ diagnostics: { id: string, legacyAnchor?: string }[] }} */
const catalog = JSON.parse(readFileSync(new URL('./src/data/diagnostics.json', import.meta.url), 'utf8'));
const diagnosticAnchors = new Set(catalog.diagnostics.flatMap(({ id, legacyAnchor }) => legacyAnchor ? [id, legacyAnchor] : [id]));

const sidebar = [
	{
		label: 'Get started',
		translations: { es: 'Empezar' },
		items: [
			{ slug: 'quickstart' },
			{
				label: 'Tutorial',
				items: [
					{ slug: 'tutorial' },
					...tutorialSteps.map(({ slug }) => ({ slug: `tutorial/${slug}` })),
				],
			},
		],
	},
	{
		label: 'Concepts',
		translations: { es: 'Conceptos' },
		items: [
			{ slug: 'guides/layers' },
			{ slug: 'guides/design-system' },
			{ slug: 'guides/concepts' },
			{ slug: 'guides/organization' },
			{ slug: 'guides/multimodule' },
			{ slug: 'guides/rules' },
		],
	},
	{
		label: 'Guides',
		translations: { es: 'Guías' },
		items: [
			{ slug: 'guides/viewmodel' },
			{ slug: 'guides/compose' },
			{ slug: 'guides/navigation' },
			{ slug: 'guides/advanced-navigation' },
			{ slug: 'guides/deep-links' },
			{ slug: 'guides/substates' },
			{ slug: 'guides/loading-errors' },
			{ slug: 'guides/signals' },
			{ slug: 'guides/testing' },
			{ slug: 'guides/result' },
			{ slug: 'guides/coordination' },
			{ slug: 'guides/networking' },
		],
	},
	{
		label: 'Annotations and generated code',
		translations: { es: 'Anotaciones y código generado' },
		items: [
			{ slug: 'reference/annotations' },
			{ slug: 'reference/generated-files' },
			{ slug: 'reference/plugin' },
			{ slug: 'reference/ksp' },
		],
	},
	{
		label: 'Rules and diagnostics',
		translations: { es: 'Reglas y diagnósticos' },
		items: [{ slug: 'reference/errors' }, { slug: 'reference/limits' }],
	},
	{
		label: 'CLI',
		items: [{ slug: 'reference/cli' }, { slug: 'reference/kore-json' }, { slug: 'reference/kore-spec' }],
	},
	{
		label: 'MCP and agents',
		translations: { es: 'MCP y agentes' },
		items: [
			{ slug: 'guides/mcp' },
			{ slug: 'guides/driver' },
			{ slug: 'guides/agent' },
			{ slug: 'guides/kore-agent-ui' },
			{ slug: 'guides/kore-speech' },
		],
	},
	{
		label: 'Reference',
		translations: { es: 'Referencia' },
		items: [{ slug: 'reference/versions' }, { slug: 'license' }, { slug: 'sample' }],
	},
];

export default defineConfig({
	site: 'https://docs.keltam.com',
	base,
	trailingSlash: 'always',
	integrations: [
		starlight({
			title: 'Kore',
			description: 'Interactive guide to Kore, an MVI framework for Kotlin and Compose Multiplatform.',
			logo: {
				light: './src/assets/isotipo.svg',
				dark: './src/assets/isotipo-oscuro.svg',
				alt: 'Kore',
			},
			favicon: '/favicon.svg',
			defaultLocale: 'root',
			locales: { root: { label: 'English', lang: 'en' }, es: { label: 'Español', lang: 'es' } },
			customCss: [
				'@fontsource-variable/inter',
				'@fontsource-variable/jetbrains-mono',
				'./src/styles/theme.css',
			],
			components: {
				Head: './src/components/overrides/Head.astro',
				Hero: './src/components/overrides/Hero.astro',
				PageTitle: './src/components/overrides/PageTitle.astro',
				Sidebar: './src/components/overrides/Sidebar.astro',
				ThemeProvider: './src/components/overrides/ThemeProvider.astro',
			},
			sidebar,
			plugins: [
				{
					name: 'kore-scrollable-tables',
					hooks: {
						'config:setup'({ astroConfig }) {
							const processor = astroConfig.markdown.processor;
							if (processor?.name !== 'satteri' || !Array.isArray(processor.options?.hastPlugins)) {
								throw new Error('[kore-scrollable-tables] The satteri Markdown processor with hastPlugins is required.');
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
													ariaLabel: name ? `Table ${number} · ${name}` : `Table ${number}`,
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
					// The explorer renders these IDs outside the MDX seen by the validator.
					exclude: ({ link, slug }) => {
						const [path, anchor, extra] = link.split('#');
						return errorPages.has((path || `/${slug}`).replace(/\/$/, ''))
							&& extra === undefined && diagnosticAnchors.has(anchor);
					},
				}),
			],
		}),
		llms(sidebar),
		redirects(),
	],
});
