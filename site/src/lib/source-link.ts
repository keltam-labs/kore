import { execFileSync } from 'node:child_process';

function gitRevision() {
	try {
		return execFileSync('git', ['rev-parse', 'HEAD'], {
			encoding: 'utf8',
			stdio: ['ignore', 'pipe', 'ignore'],
		}).trim();
	} catch {
		return '';
	}
}

const revision = process.env.GITHUB_SHA?.trim() || gitRevision() || 'main';

export function sourceLink(path: string): string {
	return `https://github.com/gucodero/kore/blob/${revision}/${path.split('/').map(encodeURIComponent).join('/')}`;
}
