import { Worker } from 'node:worker_threads';
import path from 'node:path';
import { createHash } from 'node:crypto';
import { unlock, type Protector } from './key';
import type { LibraryRequest, LibraryResult } from '../../shared/conversations';

const denied = { error: '会话库已关闭或账号已切换，请重新打开。' };
const failure = { error: '本机会话库不可用，请检查系统加密服务、密钥和磁盘空间。原有数据已保留。' };
const string = (v: unknown, max = 512) => typeof v === 'string' && v.length <= max;
export function validLibraryRequest(r: LibraryRequest) {
  if (!r || typeof r !== 'object') return false;
  switch (r.op) {
    case 'list': {
      const q = r.query;
      return (
        !!q &&
        string(q.workspace) &&
        string(q.text, 1024) &&
        [q.role, q.tag, q.date].every((v) => v === undefined || string(v)) &&
        (q.files === undefined || typeof q.files === 'boolean') &&
        (q.offset === undefined || (Number.isSafeInteger(q.offset) && q.offset >= 0))
      );
    }
    case 'read':
    case 'open':
    case 'report':
    case 'tags':
    case 'preview':
      return (
        typeof r.id === 'string' &&
        /^[0-9a-f]{64}$/.test(r.id) &&
        string(r.workspace) &&
        !!r.workspace &&
        (r.op !== 'preview' || (typeof r.file === 'string' && /^[0-9a-f]{64}$/.test(r.file))) &&
        (r.op !== 'tags' ||
          (Array.isArray(r.tags) && r.tags.length <= 50 && r.tags.every((t) => string(t, 60) && t.trim())))
      );
    case 'import':
      return string(r.token, 64) && r.confirmed === true;
    case 'export-page':
    case 'export-help':
    case 'choose':
    case 'pause':
    case 'cancel':
    case 'status':
      return true;
    default:
      return false;
  }
}
export class LibraryClient {
  private pending = new Map<number, (value: LibraryResult) => void>();
  private seq = 0;
  private worker?: Worker;
  private ready?: Promise<void>;
  private closed = false;
  constructor(
    readonly profile: string,
    private root: string,
    private protector: Protector
  ) {}
  private async init() {
    const profile = createHash('sha256').update(this.profile).digest('hex');
    const data = await unlock(this.root, profile, this.protector);
    try {
      if (this.closed) return;
      const w = new Worker(path.join(__dirname, 'library-worker.cjs'), { workerData: data });
      this.worker = w;
      w.on('message', ({ seq, result }) => {
        this.pending.get(seq)?.(result);
        this.pending.delete(seq);
      });
      const failed = () => {
        if (this.worker !== w) return;
        this.worker = undefined;
        this.ready = undefined;
        this.finish(failure);
      };
      w.on('error', failed);
      w.on('exit', failed);
    } finally {
      data.key.fill(0);
    }
  }
  private finish(result: LibraryResult) {
    for (const resolve of this.pending.values()) resolve(result);
    this.pending.clear();
  }
  close() {
    this.closed = true;
    this.finish(denied);
    void this.worker?.terminate();
    this.worker = undefined;
  }
  async call(r: LibraryRequest, paths?: string[]): Promise<LibraryResult> {
    if (this.closed || !validLibraryRequest(r)) return denied;
    try {
      await (this.ready ??= this.init());
      if (this.closed || !this.worker) return denied;
      const seq = ++this.seq;
      return new Promise<LibraryResult>((resolve) => {
        this.pending.set(seq, resolve);
        this.worker!.postMessage({ seq, r, paths });
      });
    } catch {
      this.ready = undefined;
      return failure;
    }
  }
}
