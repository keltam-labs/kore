// Usa las páginas renderizadas para incluir los ejemplos y los diagnósticos que aporta MDX.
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

function plainText(node) {
	if (node.nodeName === '#text') return node.value;
	const classes = attr(node, 'class')?.split(/\s+/) ?? [];
	if (['script', 'style', 'svg', 'button'].includes(node.tagName)
		|| attr(node, 'aria-hidden') === 'true' || classes.includes('sl-anchor-link')) return '';
	const content = (node.childNodes ?? []).map(plainText).join('');
	if (['h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'p', 'pre', 'section'].includes(node.tagName)) return `\n\n${content.trim()}\n\n`;
	if (node.tagName === 'li') return `\n- ${content.trim()}\n`;
	if (node.tagName === 'tr') return `\n${content.trim()}\n`;
	if (node.tagName === 'td' || node.tagName === 'th') return `${content.trim()} | `;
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
					const title = plainText(heading).trim();
					const description = (attr(meta, 'content') ?? '').replace(/\s+/g, ' ').trim();
					const url = new URL(`${config.base.replace(/\/$/, '')}/${slug ? slug + '/' : ''}`, config.site).href;
					const body = plainText(main).replace(/\n(?:[ \t]*\n){2,}/g, '\n\n').trim();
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
