import { access, constants, copyFile, mkdir, writeFile } from 'node:fs/promises';
import routes from './legacy-routes.json' with { type: 'json' };

// Generate static files after Starlight has indexed the documentation.
export function redirects() {
	return {
		name: 'kore-legacy-routes',
		hooks: {
			async 'astro:build:done'({ dir }) {
				for (const [old, slug] of Object.entries(routes)) {
					await access(new URL(`es/${slug}/index.html`, dir));
					const destination = `/kore/es/${slug}/`;
					const folder = new URL(`${old}/`, dir);
					await mkdir(folder, { recursive: true });
					await copyFile(new URL(`es/${slug}/index.md`, dir), new URL('index.md', folder), constants.COPYFILE_EXCL);
					await writeFile(new URL('index.html', folder), `<!doctype html>
<html lang="es">
<head>
<meta charset="utf-8">
<title>Kore</title>
<link rel="canonical" href="https://docs.keltam.com${destination}">
<script>location.replace("${destination}" + location.search + location.hash);</script>
<meta http-equiv="refresh" content="0;url=${destination}">
</head>
<body><a href="${destination}">Kore</a></body>
</html>
`, { flag: 'wx' });
				}
			},
		},
	};
}
