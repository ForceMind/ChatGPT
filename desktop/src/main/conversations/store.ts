import type {
  Conversation,
  LibraryQuery,
  LibraryItem,
  LibraryRequest,
  LibraryResult,
  ImportStatus,
  LibraryFile
} from '../../shared/conversations';
import { Vault } from './vault';
import { inspectFiles, normalize } from './importer';
import { randomUUID, createHash } from 'node:crypto';
import { basename } from 'node:path';
import { setImmediate as yieldTurn } from 'node:timers/promises';

type Source = Awaited<ReturnType<typeof inspectFiles>>;
type Job = ImportStatus & { digest: string; cursor: number };
type Summary = LibraryItem & { hasFiles: boolean };
const key = (id: string, file: string) => JSON.stringify([id, file]);
const summary = (c: Conversation): Summary => ({
  id: c.id,
  title: c.title,
  workspace: c.workspace,
  observed: c.observed,
  updated: c.updated,
  tags: c.tags,
  snippet: c.nodes.find((n) => n.text)?.text.slice(0, 100) ?? '',
  hasFiles: c.nodes.some((n) => n.files.length > 0)
});
const hash = (raw: unknown) => createHash('sha256').update(JSON.stringify(raw)).digest('hex');
function canReplace(old: Conversation, c: Conversation) {
  if (old.updated !== null && (c.updated === null || c.updated < old.updated)) return false;
  const next = new Map(c.nodes.map((n) => [n.id, n]));
  return old.nodes.every((n) => {
    const m = next.get(n.id);
    return m && (!n.text || m.text === n.text) && n.files.every((f) => m.files.some((g) => g.id === f.id));
  });
}
function preview(file: LibraryFile, bytes: Buffer): LibraryResult {
  if (bytes.length <= 8 * 1024 * 1024 && /^image\/(png|jpeg|webp|gif)$/.test(file.mime)) {
    return { preview: { image: 'data:' + file.mime + ';base64,' + bytes.toString('base64') } };
  }
  if (/^text\/|^application\/(json|xml)$/.test(file.mime) || /\.(csv|txt|md|json|log|html?)$/i.test(file.name)) {
    return {
      preview: {
        text: bytes.subarray(0, 512 * 1024).toString('utf8') + (bytes.length > 512 * 1024 ? '\n… 仅显示前 512 KiB' : '')
      }
    };
  }
  return { error: '此文件暂不支持安全预览。支持文本和 8 MiB 以内的常见图片。' };
}

export class LibraryStore {
  private source?: Source;
  private job?: Job;
  private active = false;
  private catalog = new Map<string, Summary>();
  constructor(private vault: Vault) {
    for (const item of vault.all<Summary>('summary')) this.catalog.set(item.id, item);
    const last = vault.get<Job>('state', 'latest');
    if (last) {
      this.job = { ...last, token: '', stage: last.stage === 'running' ? 'paused' : last.stage };
    }
  }
  private status(): LibraryResult {
    const j = this.job;
    if (!j) return {};
    const { digest, cursor, ...job } = j;
    return { job: structuredClone(job) };
  }
  private save(job: Job) {
    this.vault.put('job', job.digest, job);
    this.vault.put('state', 'latest', job);
  }
  async choose(paths: string[]) {
    if (this.active) return { error: '请先等待当前任务结束。' };
    const source = await inspectFiles(paths);
    source.digest = hash([source.digest, source.rows.map(hash)]);
    const old = this.vault.get<Job>('job', source.digest);
    this.source = source;
    this.job = {
      digest: source.digest,
      cursor: 0,
      stage: 'ready',
      total: source.rows.length,
      added: 0,
      skipped: 0,
      failed: 0,
      missing: 0,
      errors: [],
      name: paths.length === 1 ? basename(paths[0]) : paths.length + ' 个来源文件',
      bytes: source.bytes,
      parts: source.parts,
      workspaces: source.workspaces,
      token: randomUUID()
    };
    if (old && old.stage !== 'done' && old.cursor > 0) {
      this.job = { ...old, token: this.job.token, stage: 'ready' };
    }
    return this.status();
  }
  private async importOne(source: Source, j: Job) {
    const raw = source.rows[j.cursor];
    const next = { ...j, errors: [...j.errors], cursor: j.cursor + 1 };
    let c: Conversation;
    try {
      c = normalize(raw);
    } catch {
      next.failed++;
      if (next.errors.length < 50) next.errors.push('第 ' + next.cursor + ' 条记录缺少有效消息或结构异常。');
      this.vault.atomic(() => this.save(next));
      Object.assign(j, next);
      return;
    }
    const old = this.vault.get<Conversation>('conversation', c.id);
    const revision = hash(raw);
    const blobs = new Map<string, Buffer>();
    const previous = new Map(old?.nodes.flatMap((n) => n.files.map((f) => [f.id, f] as const)));
    let bytes = 0;
    const skip = old && !canReplace(old, c);
    if (!skip)
      for (const node of c.nodes)
        for (const file of node.files) {
          const prior = previous.get(file.id);
          if (prior?.state === 'available') {
            Object.assign(file, prior);
            continue;
          }
          if (file.state === 'available') {
            try {
              const data = blobs.get(file.id) ?? (await source.attachment(file));
              if (!data) file.state = 'missing';
              else if (!blobs.has(file.id) && bytes + data.length > 96 * 1024 * 1024) file.state = 'failed';
              else {
                if (!blobs.has(file.id)) bytes += data.length;
                file.size = data.length;
                blobs.set(file.id, data);
              }
            } catch {
              file.state = 'failed';
            }
          }
          if (file.state !== 'available') next.missing++;
        }
    if (j.stage !== 'running') return;
    const same = old && this.vault.get<string>('current', c.id) === revision && !blobs.size;
    if (skip || same) {
      next.skipped++;
      if (skip && next.errors.length < 50)
        next.errors.push('第 ' + next.cursor + ' 条记录较旧或与已有消息冲突，保留已有会话。');
    } else next.added++;
    c.tags = old?.tags ?? [];
    c.batch = j.digest;
    this.vault.atomic(() => {
      this.vault.put('raw', revision, { parser: 1, raw });
      if (!skip && !same) {
        for (const [file, data] of blobs) this.vault.write('file', key(c.id, file), data);
        this.vault.put('conversation', c.id, c);
        this.vault.put('summary', c.id, summary(c));
        this.vault.put('current', c.id, revision);
      }
      this.save(next);
    });
    if (!skip && !same) this.catalog.set(c.id, summary(c));
    Object.assign(j, next);
  }
  private async run(source: Source, j: Job) {
    try {
      while (j.stage === 'running' && j.cursor < source.rows.length) {
        await this.importOne(source, j);
        await yieldTurn();
      }
      if (j.stage === 'running') j.stage = 'done';
      this.vault.atomic(() => this.save(j));
      if (j.stage !== 'paused') this.source = undefined;
    } catch {
      j.stage = 'failed';
      j.errors.push('写入失败，请检查磁盘空间和资料库，重新选择原文件可恢复。');
      try {
        this.vault.atomic(() => this.save(j));
      } catch {
        /* The last committed cursor remains authoritative. */
      }
    } finally {
      this.active = false;
    }
  }
  private list(q: LibraryQuery): LibraryResult {
    const all = [...this.catalog.values()];
    const workspaces = [...new Set(all.map((c) => c.workspace))].sort();
    const scope = q.workspace || workspaces[0];
    const rows = all
      .filter((c) => c.workspace === scope)
      .sort((a, b) => (b.updated ?? b.observed) - (a.updated ?? a.observed));
    const tags = [...new Set(rows.flatMap((c) => c.tags))].sort();
    const needle = q.text.trim().toLowerCase();
    const items: LibraryItem[] = [];
    let total = 0;
    const add = (item: LibraryItem) => {
      if (total++ >= (q.offset ?? 0) && items.length < 60) items.push(item);
    };
    for (const s of rows) {
      if ((q.tag && !s.tags.includes(q.tag)) || (q.files && !s.hasFiles)) continue;
      if (q.date && (!s.updated || new Date(s.updated).toLocaleDateString('sv-SE') !== q.date)) continue;
      if (!needle && !q.role) {
        add(s);
        continue;
      }
      const c = this.vault.get<Conversation>('conversation', s.id)!;
      let found = false;
      const branches = new Map<string, number>();
      const nodes = new Map(c.nodes.map((n) => [n.id, n]));
      c.leaves.forEach((leaf, index) => {
        let node = nodes.get(leaf);
        while (node && !branches.has(node.id)) {
          branches.set(node.id, index);
          node = node.parent ? nodes.get(node.parent) : undefined;
        }
      });
      for (const n of c.nodes) {
        if (q.role && n.role !== q.role) continue;
        const text = [n.text, ...n.files.map((f) => f.name)].join(' ');
        const at = text.toLowerCase().indexOf(needle);
        if (at < 0) continue;
        found = true;
        add({ ...s, snippet: text.slice(Math.max(0, at - 25), at + 95), match: n.id, branch: branches.get(n.id) });
      }
      if (!found && !q.role && [s.title, ...s.tags].some((v) => v.toLowerCase().includes(needle))) add(s);
    }
    return { items, total, workspaces, tags };
  }
  handle(r: LibraryRequest): LibraryResult {
    if (r.op === 'list') return this.list(r.query);
    if (r.op === 'status') return this.status();
    if (r.op === 'choose') return {};
    if (r.op === 'pause' || r.op === 'cancel' || r.op === 'import') {
      const j = this.job;
      if (!j) return { error: '请先选择来源。' };
      if (r.op === 'import') {
        if (
          !r.confirmed ||
          !r.token ||
          r.token !== j.token ||
          !this.source ||
          this.active ||
          !['ready', 'paused', 'failed'].includes(j.stage)
        )
          return { error: '请重新核对来源和账号。' };
        this.vault.atomic(() => this.save({ ...j, stage: 'running' }));
        j.stage = 'running';
        this.active = true;
        void this.run(this.source, j);
      } else if (r.op === 'cancel') {
        if (j.stage === 'ready') {
          this.job = undefined;
          this.source = undefined;
          return {};
        }
        if (j.stage !== 'done') {
          j.stage = 'cancelled';
          this.source = undefined;
          this.vault.atomic(() => this.save(j));
        }
      } else if (j.stage === 'running') {
        j.stage = 'paused';
        this.vault.atomic(() => this.save(j));
      }
      return this.status();
    }
    if (!('id' in r)) return {};
    const c = this.vault.get<Conversation>('conversation', r.id);
    if (!c || c.workspace !== r.workspace) return { error: '当前工作区没有此会话。' };
    if (r.op === 'report') {
      const report = c.batch && this.vault.get<Job>('job', c.batch);
      if (!report) return { error: '没有对应的导入报告。' };
      const { cursor, digest, ...job } = report;
      return { job: { ...job, token: '' } };
    }
    if (r.op === 'tags') {
      c.tags = [...new Set(r.tags.map((tag) => tag.trim()).filter(Boolean))];
      this.vault.atomic(() => {
        this.vault.put('conversation', c.id, c);
        this.vault.put('summary', c.id, summary(c));
      });
      this.catalog.set(c.id, summary(c));
    }
    if (r.op === 'preview') {
      const file = c.nodes.flatMap((n) => n.files).find((f) => f.id === r.file && f.state === 'available');
      const data = file && this.vault.read('file', key(c.id, file.id));
      return file && data ? preview(file, data) : { error: '导出包没有可用的本地文件。' };
    }
    return { conversation: c };
  }
}
