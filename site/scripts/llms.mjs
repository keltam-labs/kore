// Usa las páginas renderizadas para incluir los ejemplos y los diagnósticos que aporta MDX.
// El menú de Astro fija el orden de las guías y los pasos del tutorial en ambos índices.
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

function plainText(node, url, codeBlocks) {
	if (node.nodeName === '#text') return node.value;
	if (['script', 'style', 'svg', 'button', 'footer'].includes(node.tagName)
		|| attr(node, 'aria-hidden') === 'true' || hasClass(node, 'sl-anchor-link')
		|| (node.tagName === 'figcaption' && hasClass(node.parentNode?.parentNode, 'expressive-code'))) return '';
	if (node.tagName === 'pre') {
		// HTML no conserva caracteres nulos, así que el marcador no se confunde con el contenido.
		const index = codeBlocks.push(codeText(node)) - 1;
		return `\n\n\0${index}\0\n\n`;
	}
	const render = (child) => plainText(child, url, codeBlocks);
	const children = node.childNodes ?? [];
	if (node.tagName === 'tr') {
		const cells = children.filter((child) => child.tagName === 'td' || child.tagName === 'th');
		return cells.map((cell) => render(cell).trim()).join(' | ') + '\n';
	}
	if (['table', 'thead', 'tbody', 'tfoot'].includes(node.tagName)) {
		const rows = children.filter((child) => child.tagName).map(render).join('');
		return node.tagName === 'table' ? `\n\n${rows.trim()}\n\n` : rows;
	}
	const content = children.map(render).join('');
	if (node.tagName === 'a' && attr(node, 'href') !== undefined && content.trim()) {
		return `[${content.trim()}](${new URL(attr(node, 'href'), url).href})`;
	}
	if (['h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'p', 'section'].includes(node.tagName)) return `\n\n${content.trim()}\n\n`;
	if (node.tagName === 'li') return `\n- ${content.trim()}\n`;
	if (node.tagName === 'br') return '\n';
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
				const pages = new Map();
				for (const file of files.filter((file) => file.isFile() && file.name === 'index.html')) {
					const slug = relative(root, file.parentPath).split(sep).join('/');
					const html = parse(await readFile(join(file.parentPath, file.name), 'utf8'));
					const main = find(html, (node) => node.tagName === 'main');
					const heading = main && find(main, (node) => node.tagName === 'h1');
					if (!heading) continue;
					const meta = find(html, (node) => node.tagName === 'meta' && attr(node, 'name') === 'description');
					const description = (attr(meta, 'content') ?? '').replace(/\s+/g, ' ').trim();
					const url = new URL(`${config.base.replace(/\/$/, '')}/${slug ? slug + '/' : ''}`, config.site).href;
					const title = plainText(heading, url, []).trim();
					const codeBlocks = [];
					const body = plainText(main, url, codeBlocks)
						.replace(/\n(?:[ \t]*\n){2,}/g, '\n\n').trim()
						.replace(/\0(\d+)\0/g, (_, index) => codeBlocks[index]);
					pages.set(slug, { title, description, url, body });
				}

				const groups = [];
				function addGroup(label, slugs) {
					const entries = slugs.map((slug) => {
						const page = pages.get(slug);
						if (!page) throw new Error(`Falta la página ${slug || '/'} en el build de Kore.`);
						pages.delete(slug);
						return page;
					});
					if (entries.length) groups.push({ label, entries });
				}
				addGroup('Inicio', ['']);
				for (const { label, items } of sidebar) addGroup(label, items.map(({ slug }) => slug));
				addGroup('Otras páginas', [...pages.keys()].sort());

				const header = '# Kore\n\n> Guía interactiva de Kore para Kotlin y Compose Multiplatform.';
				const index = groups.map(({ label, entries }) => [
					`## ${label}`,
					entries.map(({ title, description, url }) => `- [${title}](${url}): ${description}`).join('\n'),
				].join('\n\n'));
				const full = groups.flatMap(({ entries }) => entries.map(({ url, body }) => `URL: ${url}\n\n${body}`));
				await Promise.all([
					writeFile(new URL('llms.txt', dir), [header, ...index].join('\n\n') + '\n'),
					writeFile(new URL('llms-full.txt', dir), [header, ...full].join('\n\n---\n\n') + '\n'),
				]);
			},
		},
	};
}
