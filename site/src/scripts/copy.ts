import { ui } from '../lib/ui';

// Share one handler across all copy buttons on a page.
let installed = false;

export function installCopyButtons() {
	if (installed) return;
	installed = true;
	const t = ui(document.documentElement.lang);

	const status = document.createElement('span');
	status.className = 'kore-visually-hidden';
	status.setAttribute('role', 'status');
	document.body.append(status);

	document.addEventListener('click', async (event) => {
		const button = (event.target as Element | null)?.closest<HTMLButtonElement>('[data-kore-copy]');
		const text = button?.dataset.koreCopy;
		if (!button || text === undefined || button.disabled) return;
		const label = button.querySelector<HTMLElement>('[data-kore-copy-label]');
		const original = label?.textContent ?? '';
		button.disabled = true;
		status.textContent = '';
		try {
			await navigator.clipboard.writeText(text);
			button.dataset.copied = '';
			status.textContent = t.copied;
		} catch {
			status.textContent = t.copyFailed;
		}
		if (label) label.textContent = status.textContent;
		window.setTimeout(() => {
			if (label) label.textContent = original;
			delete button.dataset.copied;
			button.disabled = false;
		}, 1800);
	});
}
