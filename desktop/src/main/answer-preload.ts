import { ipcRenderer } from 'electron';

// Isolated sandbox: no page-facing API, no message text, no background scraping.
function remember(event: MouseEvent) {
  if (!event.isTrusted || !(event.target instanceof Element)) return;
  const node = event.target;
  const anchor = node.closest('a');
  const image = node.closest('img');
  const control = node.closest('button,[role=button]');
  const message = node.closest('[data-message-author-role="assistant"][data-message-id]');
  const candidates = node
    .closest('article,[data-testid^="conversation-turn-"]')
    ?.querySelectorAll('[data-message-author-role="assistant"][data-message-id]');
  const answer = message || (candidates?.length === 1 ? candidates[0] : undefined);
  const id = answer?.getAttribute('data-message-id');
  const target = event.type === 'contextmenu' ? image?.currentSrc : anchor?.href || image?.currentSrc;
  const name = anchor?.download || (anchor?.textContent || '').trim().split('/').pop();
  const downloadButton =
    control &&
    /download|下载/i.test(
      [control.getAttribute('aria-label'), control.getAttribute('data-testid'), control.textContent].join(' ')
    );
  if (!id || (!target && !downloadButton)) return;
  ipcRenderer.send(
    'asset:answer',
    id,
    target && target.length < 8192 ? target : undefined,
    name?.slice(0, 240),
    !!downloadButton
  );
}
if (
  window === window.top &&
  (location.hostname === 'chatgpt.com' || location.hostname === 'chat.openai.com' || location.hostname === '127.0.0.1')
) {
  window.addEventListener('click', remember, true);
  window.addEventListener('contextmenu', remember, true);
}
