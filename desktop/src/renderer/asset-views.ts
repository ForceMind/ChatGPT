import type { AssetItem } from '../shared/workbench';
import { bytes, running, transferText, percent } from './download-state';
import { wbIcon as icon } from './workbench-icons';
export const esc = (v: unknown) =>
  String(v ?? '').replace(
    /[&<>"']/g,
    (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]!
  );
export const extraFilters = [
  { id: 'downloads', name: '下载管理', icon: 'download' },
  { id: 'recent', name: '最近添加', icon: 'clock' },
  { id: 'conversations', name: '按会话', icon: 'chat' },
  { id: 'groups', name: '按生成批次', icon: 'folder' },
  { id: 'archives', name: '压缩包', icon: 'document' },
  { id: 'unclassified', name: '未分类', icon: 'tag' }
];
const clean = (s: string) => s.replace(/ · [a-f0-9]{8}$/, '');
export const batchName = (a: AssetItem) =>
  a.generation ? clean(a.generation.folder).replace(/^\d{4}-\d\d-\d\d \d\d-\d\d /, '') : '未分类';
export const conversationName = (a: AssetItem) =>
  a.generation ? clean(a.generation.conversation) : a.source.title || '网页下载';
export function batches(items: AssetItem[]) {
  const result = new Map<string, AssetItem[]>();
  for (const a of items)
    if (a.generation && !a.trashedAt) {
      const key = a.generation.key;
      const files = result.get(key) || [];
      files.push(a);
      result.set(key, files);
    }
  return Array.from(result.values()).sort((a, b) => b[0].generation!.createdAt - a[0].generation!.createdAt);
}
export const downloadTabs = ['全部', '下载中', '已暂停', '已完成', '失败', '已取消'];
export function category(a: AssetItem) {
  switch (a.status) {
    case 'downloading':
    case 'processing':
      return '下载中';
    case 'paused':
      return '已暂停';
    case 'ready':
      return '已完成';
    case 'cancelled':
      return '已取消';
    default:
      return '失败';
  }
}
function control(a: AssetItem, id: string, label: string, primary = false) {
  return `<button class="${primary ? 'primary' : 'secondary'}" data-dl="${id}" data-id="${a.id}">${label}</button>`;
}
export function meter(a: AssetItem) {
  const pct = percent(a);
  return `<div class="meter" data-meter="${a.id}">${a.status === 'downloading' ? `<div><progress aria-label="下载进度" max="100" ${pct === undefined ? '' : 'value="' + pct + '"'}></progress><b>${pct === undefined ? '' : pct + '%'}</b></div>` : ''}<small>${transferText(a)}</small></div>`;
}
export function updateMeter(root: HTMLElement, a: AssetItem) {
  root.querySelectorAll<HTMLElement>(`[data-meter="${a.id}"]`).forEach((el) => {
    const bar = el.querySelector('progress'),
      pct = percent(a);
    if (bar) {
      if (pct === undefined) bar.removeAttribute('value');
      else bar.value = pct;
      el.querySelector('b')!.textContent = pct === undefined ? '' : pct + '%';
    }
    el.querySelector('small')!.textContent = transferText(a);
  });
}
export function transferButtons(a: AssetItem) {
  return (
    (a.status === 'downloading' ? control(a, 'pause', '暂停') : a.resumable ? control(a, 'resume', '继续') : '') +
    (a.active
      ? control(a, 'cancel', '取消')
      : a.status === 'ready'
        ? control(a, 'reveal', '定位')
        : !running(a) && a.source.conversationURL
          ? control(a, 'source', '返回对话')
          : '')
  );
}
export function transfers(rows: AssetItem[], selected?: string) {
  let last = '';
  return (
    rows
      .map((a) => {
        const d = new Date(a.createdAt),
          date = d.toDateString() === new Date().toDateString() ? '今天' : d.toLocaleDateString('zh-CN');
        const heading = last !== date ? `<h3>${date}</h3>` : '';
        last = date;
        return (
          heading +
          `<div class="transfer ${selected === a.id ? 'chosen' : ''}" data-state="${category(a)}"><button data-dl="detail" data-id="${a.id}">${a.thumbnailURL ? `<img loading="lazy" src="${esc(a.thumbnailURL)}" alt="">` : icon('document')}<span><strong>${esc(a.name)}</strong><small>${esc(conversationName(a))}</small></span>${meter(a)}</button><div class="transfer-ops">${transferButtons(a)}</div></div>`
        );
      })
      .join('') || '<div class="empty-detail">暂无符合条件的下载记录</div>'
  );
}
export function transferDetail(a: AssetItem, account: string) {
  return `<div class="detail-topline"><span>下载详情</span></div>
 <div class="detail-preview">${a.thumbnailURL ? `<img src="${esc(a.thumbnailURL)}" alt="">` : icon('document')}</div>
 <h3 class="detail-name">${esc(a.name)}</h3>${meter(a)}
 ${a.error ? `<p class="stage-notice">${esc(a.error)}</p>` : ''}
 <div class="detail-properties"><div class="property-row"><span>所属账号</span><span>${esc(account)}</span></div>
 <div class="property-row"><span>来源会话</span>${a.generation ? `<button class="source-link" data-dl="group" data-id="${a.id}">${esc(conversationName(a))} →</button>` : `<span>${esc(conversationName(a))}</span>`}</div>
 <div class="property-row"><span>生成批次</span><button class="source-link" data-dl="group" data-id="${a.id}">${esc(batchName(a))} →</button></div></div>
 <div class="batch-actions">${transferButtons(a)}${control(a, 'directory', '打开文件夹')}
 ${a.source.conversationURL && (a.status === 'ready' || running(a)) ? control(a, 'source', a.source.answerId ? '返回原始回答' : '返回来源会话') : ''}
 ${!running(a) ? control(a, 'clear-download', '清除下载记录') : ''}</div>`;
}
export function groupList(
  rows: AssetItem[],
  active: string | undefined,
  card: (a: AssetItem) => string,
  byChat: boolean
) {
  return (
    batches(rows)
      .map((files) => {
        const a = files[0];
        return `<section class="batch ${active === a.generation!.key ? 'chosen' : ''}"><header><button data-dl="batch" data-id="${a.id}">${icon('folder')}<strong>${byChat ? '' : esc(conversationName(a)) + ' / '}${esc(batchName(a))}</strong><small>${new Date(a.generation!.createdAt).toLocaleString('zh-CN', { month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit' })} · ${files.length} 个文件</small></button><button aria-label="添加未分类文件" title="添加未分类文件" data-dl="add" data-id="${a.id}">…</button></header><div class="batch-files">${files.map(card).join('')}</div></section>`;
      })
      .join('') || '<div class="empty-detail">暂无匹配批次。可从「未分类」选择文件归组。</div>'
  );
}
export function groupDetail(files: AssetItem[], profile: string) {
  const a = files.find((f) => f.source.kind === 'download') || files[0],
    g = a.generation!,
    images = files.filter((f) => f.thumbnailURL).slice(0, 2),
    origin =
      files.find((f) => f.source.answerId && f.source.conversationURL) || files.find((f) => f.source.conversationURL);
  return `<div class="detail-topline"><span>批次详情</span></div><div class="detail-preview batch-cover">${images.length ? images.map((f) => `<img src="${esc(f.thumbnailURL)}" alt="">`).join('') : icon('folder')}</div>
 <h3 class="detail-name">${esc(batchName(a))}</h3><p>${files.length} 个文件 · ${bytes(files.reduce((n, f) => n + f.size, 0))}</p>
 <div class="batch-actions">${control(a, 'send', '整组交给 GPT', true)}${control(a, 'directory', '打开文件夹')}</div>
 <div class="detail-properties"><div class="property-row"><span>来源会话</span><span>${esc(conversationName(a))}</span></div>
 <div class="property-row"><span>所属账号</span><span>${esc(profile)}</span></div>
 <div class="property-row"><span>归档时间</span><span>${new Date(g.createdAt).toLocaleString('zh-CN')}</span></div></div>
 ${origin ? control(origin, 'source', origin.source.answerId ? '返回原始回答' : '返回来源会话') : '<p>暂无来源链接</p>'}`;
}
