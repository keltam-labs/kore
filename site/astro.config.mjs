// @ts-check
import { defineConfig } from 'astro/config';
import starlight from '@astrojs/starlight';
import starlightLinksValidator from 'starlight-links-validator';

const repo = 'https://github.com/gucodero/kore';

export default defineConfig({
	site: 'https://gucodero.github.io',
	base: '/kore',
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
						{ slug: 'tutorial/01-instalacion' },
						{ slug: 'tutorial/02-viewmodel' },
						{ slug: 'tutorial/12-ktorfit' },
						{ slug: 'tutorial/13-multimodulo' },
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
			plugins: [starlightLinksValidator()],
		}),
	],
});
