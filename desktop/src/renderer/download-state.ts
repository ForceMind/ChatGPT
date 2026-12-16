import type { AssetItem } from '../shared/workbench';
export function bytes(n: number) {
  return n < 1024
    ? n + ' B'
    : n < 1048576
      ? (n / 1024).toFixed(1) + ' KB'
      : n < 1073741824
        ? (n / 1048576).toFixed(1) + ' MB'
        : (n / 1073741824).toFixed(2) + ' GB';
}
export const running = (a: AssetItem) => !!a.active || ['downloading', 'processing', 'paused'].includes(a.status);
export const percent = (a: AssetItem) =>
  a.totalBytes > 0 ? Math.min(100, Math.floor((100 * a.receivedBytes) / a.totalBytes)) : undefined;
export function transferText(a: AssetItem) {
  const sizes = bytes(a.receivedBytes) + (a.totalBytes ? ' / ' + bytes(a.totalBytes) : '');
  const remaining =
    a.speed && a.totalBytes > a.receivedBytes ? Math.ceil((a.totalBytes - a.receivedBytes) / a.speed) : 0;
  const speed = a.speed ? '  ·  ' + bytes(a.speed) + '/s' + (remaining ? '  ·  约 ' + remaining + ' 秒' : '') : '';
  switch (a.status) {
    case 'downloading':
      return sizes + speed;
    case 'processing':
      return '正在校验';
    case 'ready':
      return '已完成  ·  ' + bytes(a.size);
    case 'paused':
      return '已暂停  ·  ' + sizes;
    case 'cancelled':
      return '已取消';
    case 'interrupted':
      return '下载中断  ·  ' + sizes;
    case 'missing':
      return '文件丢失';
    case 'changed':
      return '文件已变更';
    default:
      return '下载失败';
  }
}
