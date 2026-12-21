// Render the built HTML to include MDX examples and diagnostics in sidebar order.
import { readFile, readdir, writeFile } from 'node:fs/promises';
import { join, relative, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import { parse } from 'parse5';

function find(node, matches) {
	if (matches(node)) return node;
	for (const child of node.childNodes ?? []) {
		const match = find(child, matches);
		if (match) return match;
	}
}

const attr = (node, name) => node?.attrs?.find((attribute) => attribute.name === name)?.value;
const hasClass = (node, name) => attr(node, 'class')?.split(/\s+/).includes(name);

function rawText(node) {
	if (node.nodeName === '#text') return node.value;
	if (node.tagName === 'br') return '\n';
	return (node.childNodes ?? []).map(rawText).join('');
}

function codeText(pre) {
	function expressiveLines(node) {
		if (hasClass(node, 'ec-line')) {
			return [rawText(find(node, (child) => hasClass(child, 'code')) ?? node).replace(/\n/g, '')];
		}
		return (node.childNodes ?? []).flatMap(expressiveLines);
	}
	const lines = expressiveLines(pre);
	return lines.length ? lines.join('\n') : rawText(pre);
}

function markdownCode(value, language) {
	const longest = Math.max(0, ...Array.from(value.matchAll(/`+/g), ([run]) => run.length));
	const fence = '`'.repeat(Math.max(language === undefined ? 1 : 3, longest + 1));
	if (language !== undefined) return `${fence}${language}\n${value}\n${fence}`;
	const padding = value.startsWith('`') || value.endsWith('`') ? ' ' : '';
	return `${fence}${padding}${value}${padding}${fence}`;
}

function markdown(node, url, codeBlocks) {
	if (node.nodeName === '#text') return node.value.replace(/([\\`*_\[\]<>])/g, '\\$1');
	if (['script', 'style', 'svg', 'button', 'footer', 'noscript'].includes(node.tagName)
		|| attr(node, 'aria-hidden') === 'true' || hasClass(node, 'sl-anchor-link')
		|| hasClass(node, 'tablist-wrapper')
		|| (node.tagName === 'figcaption' && hasClass(node.parentNode?.parentNode, 'expressive-code'))) return '';
	if (node.tagName === 'pre') {
		// HTML cannot contain a null character, so placeholders never collide with content.
		const index = codeBlocks.push(markdownCode(codeText(node), attr(node, 'data-language') ?? '')) - 1;
		return `\n\n\0${index}\0\n\n`;
	}
	const render = (child) => markdown(child, url, codeBlocks);
	const children = node.childNodes ?? [];
	if (node.tagName === 'code') return markdownCode(rawText(node));
	if (node.tagName === 'table') {
		const rows = children.flatMap((child) =>
			child.tagName === 'tr' ? [child] : (child.childNodes ?? []).filter((row) => row.tagName === 'tr'),
		);
		const cells = rows.map((row) => row.childNodes
			.filter((child) => child.tagName === 'td' || child.tagName === 'th')
			.map((cell) => render(cell).trim().replace(/\s*\n\s*/g, ' ').replaceAll('|', '\\|')));
		if (!cells.length) return '';
		const separator = cells[0].map(() => '---');
		return `\n\n${[cells[0], separator, ...cells.slice(1)].map((row) => `| ${row.join(' | ')} |`).join('\n')}\n\n`;
	}
	if (node.tagName === 'li') {
		const items = node.parentNode.childNodes.filter((child) => child.tagName === 'li');
		const marker = node.parentNode.tagName === 'ol' ? `${items.indexOf(node) + 1}. ` : '- ';
		const lines = children.map(render).join('').trim().split('\n');
		return `${marker}${lines.map((line, index) => index && line ? ' '.repeat(marker.length) + line : line).join('\n')}\n`;
	}
	if (['ul', 'ol'].includes(node.tagName)) {
		return `\n\n${children.filter((child) => child.tagName === 'li').map(render).join('')}\n`;
	}
	const content = children.map(render).join('');
	if (node.tagName === 'a' && attr(node, 'href') !== undefined && content.trim()) {
		return `[${content.trim()}](${new URL(attr(node, 'href'), url).href})`;
	}
	if (/^h[1-6]$/.test(node.tagName ?? '')) {
		const prefix = '#'.repeat(Number(node.tagName[1]));
		return `\n\n${prefix} ${content.replace(/\s+/g, ' ').trim()}\n\n`;
	}
	if (['p', 'section', 'header'].includes(node.tagName)) return `\n\n${content.trim()}\n\n`;
	if (node.tagName === 'strong') return `**${content}**`;
	if (node.tagName === 'em') return `*${content}*`;
	if (node.tagName === 'blockquote') {
		return `\n\n${content.trim().split('\n').map((line) => `> ${line}`.trimEnd()).join('\n')}\n\n`;
	}
	if (node.tagName === 'br') return '\n';
	if (attr(node, 'role') === 'tabpanel') {
		const tab = find(node.parentNode, (child) => attr(child, 'id') === attr(node, 'aria-labelledby'));
		return `\n\n${tab ? '**' + rawText(tab).trim() + '**' : ''}\n\n${content}`;
	}
	if (hasClass(node, 'portal-actions')) return `\n\n${children.map(render).filter(Boolean).join(' · ')}\n\n`;
	if (node.tagName === 'div') return `\n${content}\n`;
	return content;
}

export function llms(sidebar) {
	let config;
	return {
		name: 'kore-llms',
		hooks: {
			'astro:config:done'({ config: resolved }) {
				config = resolved;
			},
			async 'astro:build:done'({ dir }) {
				const root = fileURLToPath(dir);
				const files = await readdir(root, { recursive: true, withFileTypes: true });
				const languages = { en: new Map(), es: new Map() };
				for (const file of files.filter((file) => file.isFile() && file.name === 'index.html')) {
					const slug = relative(root, file.parentPath).split(sep).join('/');
					const html = parse(await readFile(join(file.parentPath, file.name), 'utf8'));
					const main = find(html, (node) => node.tagName === 'main');
					const heading = main && find(main, (node) => node.tagName === 'h1');
					if (!heading) continue;
					const meta = find(html, (node) => node.tagName === 'meta' && attr(node, 'name') === 'description');
					const description = (attr(meta, 'content') ?? '').replace(/\s+/g, ' ').trim();
					const url = new URL(`${config.base.replace(/\/$/, '')}/${slug ? slug + '/' : ''}`, config.site).href;
					const title = rawText(heading).replace(/\s+/g, ' ').trim();
					const codeBlocks = [];
					const body = markdown(main, url, codeBlocks)
						.replace(/\n(?:[ \t]*\n){2,}/g, '\n\n').trim()
						.replace(/^([ \t>]*)(\d+\. |- )?\0(\d+)\0/gm, (_, prefix, marker = '', index) => {
							const continuation = prefix + ' '.repeat(marker.length);
							return prefix + marker + codeBlocks[index].replaceAll('\n', '\n' + continuation);
						});
					const spanish = slug === 'es' || slug.startsWith('es/');
					const pages = spanish ? languages.es : languages.en;
					pages.set(spanish ? slug.slice(3) : slug, { title, description, url, body });
					await writeFile(join(file.parentPath, 'index.md'), body + '\n');
				}

				await writeIndexes(languages.en, sidebar, dir, false);
				await writeIndexes(languages.es, sidebar, new URL('es/', dir), true);
			},
		},
	};
}

async function writeIndexes(pages, sidebar, dir, spanish) {
	const groups = [];
	function addGroup(label, slugs) {
		const entries = slugs.map((slug) => {
			const page = pages.get(slug);
			if (!page) throw new Error(`Missing page ${slug || '/'} in the Kore build.`);
			pages.delete(slug);
			return page;
		});
		if (entries.length) groups.push({ label, entries });
	}
	function slugsOf(items) {
		return items.flatMap((item) => 'slug' in item ? [item.slug] : slugsOf(item.items));
	}
	const curated = new Map([
		['quickstart', spanish ? 'Inicializa Notas, conecta el MCP y comprueba una regla al compilar.' : 'Initialize Notes, connect MCP and check a rule at compile time.'],
		['reference/annotations', spanish ? 'Consulta dónde aplicar cada anotación y qué contrato exige.' : 'Find where each annotation belongs and which contract it requires.'],
		['reference/cli', spanish ? 'Instala la CLI y consulta los comandos de generación y sus opciones.' : 'Install the CLI and explore generation commands and options.'],
		['guides/mcp', spanish ? 'Configura el servidor y consulta las entradas y salidas de sus herramientas.' : 'Set up the server and check the inputs and outputs of its tools.'],
	]);
	const essential = [...curated].map(([slug, description]) => {
		const page = pages.get(slug);
		if (!page) throw new Error(`Missing page ${slug} in the Kore build.`);
		return { ...page, description };
	});
	addGroup(spanish ? 'Portada' : 'Home', ['']);
	for (const { label, translations, items } of sidebar) addGroup(spanish ? translations?.es ?? label : label, slugsOf(items));
	addGroup(spanish ? 'Otras páginas' : 'Other pages', [...pages.keys()].sort());

	const header = [
		'# Kore',
		spanish ? '> Framework MVI para Kotlin y Compose Multiplatform. Kore 0.3.0 genera código con KSP y valida la arquitectura al compilar.'
			: '> MVI framework for Kotlin and Compose Multiplatform. Kore 0.3.0 generates code with KSP and checks the architecture at compile time.',
	].join('\n\n');
	const markdownInfo = spanish ? 'Cada página de documentación ofrece un `index.md` junto al HTML, anunciado en su cabecera.'
		: 'Each documentation page links to an `index.md` file alongside its HTML in the page head.';
	const renderGroup = ({ label, entries }) => [
		`## ${label}`,
		entries.map(({ title, description, url }) => `- [${title}](${url}): ${description}`).join('\n'),
	].join('\n\n');
	const rest = groups.map(({ label, entries }) => ({
		label,
		entries: entries.filter((page) => !essential.some(({ url }) => page.url === url)),
	}));
	const index = [
		{ label: spanish ? 'Para empezar' : 'Start here', entries: essential },
		...rest.filter(({ entries }) => entries.length),
	].map(renderGroup);
	const full = groups.flatMap(({ entries }) => entries.map(({ url, body }) => `URL: ${url}\n\n${body}`));
	await Promise.all([
		writeFile(new URL('llms.txt', dir), [header, markdownInfo, ...index].join('\n\n') + '\n'),
		writeFile(new URL('llms-full.txt', dir), [header, ...full].join('\n\n---\n\n') + '\n'),
	]);
}
