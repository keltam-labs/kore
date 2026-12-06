// Configuración de expressive-code (los bloques de código). Va aquí, y no en
// astro.config.mjs, porque el componente <Code> (que usan TutorialCode y
// TutorialDiff) necesita los plugins y no puede leerlos de la configuración de
// Astro.
import { defineEcConfig } from '@astrojs/starlight/expressive-code';
import { pluginLineNumbers } from '@expressive-code/plugin-line-numbers';
import {
	pluginCollapsibleSections,
	pluginCollapsibleSectionsTexts,
} from '@expressive-code/plugin-collapsible-sections';

pluginCollapsibleSectionsTexts.addLocale('es', {
	collapsedLines: '{lineCount} líneas sin cambios',
});

export default defineEcConfig({
	themes: ['github-dark-default', 'github-light-default'],
	plugins: [pluginLineNumbers(), pluginCollapsibleSections()],
	defaultProps: {
		showLineNumbers: false,
		collapseStyle: 'collapsible-auto',
	},
	styleOverrides: {
		borderRadius: '0.75rem',
		borderColor: 'var(--kore-border)',
		codeFontFamily: 'var(--__sl-font-mono)',
		codeFontSize: '0.875rem',
		codeLineHeight: '1.65',
		uiFontFamily: 'var(--__sl-font)',
		frames: {
			shadowColor: 'transparent',
			editorTabBarBackground: 'var(--kore-code-chrome)',
			editorActiveTabIndicatorTopColor: 'var(--kore-coral)',
			editorActiveTabIndicatorBottomColor: 'transparent',
			editorTabBarBorderBottomColor: 'var(--kore-border)',
			terminalTitlebarBackground: 'var(--kore-code-chrome)',
			terminalTitlebarBorderBottomColor: 'var(--kore-border)',
		},
	},
});
