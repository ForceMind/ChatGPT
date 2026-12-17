import { createHash, randomUUID } from 'node:crypto';
import {
  constants,
  closeSync,
  linkSync,
  existsSync,
  fsyncSync,
  lstatSync,
  mkdirSync,
  openSync,
  readFileSync,
  readdirSync,
  realpathSync,
  renameSync,
  unlinkSync,
  writeFileSync,
  createWriteStream
} from 'node:fs';
import { open } from 'node:fs/promises';
import path from 'node:path';
import { Transform } from 'node:stream';
import { pipeline } from 'node:stream/promises';
import type { AssetKind, AssetLibrary, AssetRecord, AssetSource, AssetStatus, Generation } from '../shared/assets';
import { isChatURL } from './policy';

const MAX_INDEX_BYTES = 32 * 1024 * 1024;
const MAX_ASSETS = 20_000;
const statuses = new Set<AssetStatus>([
  'downloading',
  'paused',
  'processing',
  'ready',
  'interrupted',
  'cancelled',
  'failed',
  'missing',
  'changed'
]);
const kinds = new Set<AssetKind>(['image', 'web', 'document', 'data', 'audio', 'video', 'other']);
const activeStatuses = new Set<AssetStatus>(['downloading', 'paused', 'processing']);
const idPattern = /^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$/;
const object = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);
const isId = (v: unknown): v is string => typeof v === 'string' && idPattern.test(v);
const number = (v: unknown): v is number => Number.isSafeInteger(v) && (v as number) >= 0;
const label = (v: unknown, max: number): v is string =>
  typeof v === 'string' &&
  v.length > 0 &&
  v.length <= max &&
  !/[\u0000-\u001f\u007f\u202a-\u202e\u2066-\u2069]/.test(v);
const fail = (): never => {
  throw new Error('资产索引格式无效，已停止覆盖现有数据。');
};
function requireId(value: string): void {
  if (!isId(value)) throw new Error('无效的资产或账号标识');
}
function mimeType(value: string): string {
  const clean = value.split(';', 1)[0].trim().toLowerCase();
  return clean.length <= 150 && /^[a-z0-9!#$&^_.+-]+\/[a-z0-9!#$&^_.+-]+$/.test(clean)
    ? clean
    : 'application/octet-stream';
}

export function safeAssetFilename(value: string, platform: string = process.platform): string {
  let result = path.posix
    .basename(value.replace(/\\/g, '/'))
    .normalize('NFC')
    .replace(/[\u0000-\u001f\u007f\u202a-\u202e\u2066-\u2069]/g, '_')
    .trim()
    .replace(/[. ]+$/g, '');
  if (platform === 'win32') {
    result = result.replace(/[<>:"|?*]/g, '_');
    if (/^(con|prn|aux|nul|conin\$|conout\$|com[1-9¹²³]|lpt[1-9¹²³])(?:\.|$)/i.test(result)) result = '_' + result;
  }
  if (!result || result === '.' || result === '..') result = '未命名文件';
  const extension = path.extname(result);
  const suffix = Buffer.byteLength(extension) <= 24 ? extension : '';
  let body = '';
  let bytes = Buffer.byteLength(suffix);
  for (const char of suffix ? result.slice(0, -suffix.length) : result) {
    const length = Buffer.byteLength(char);
    if (bytes + length > 180) break;
    body += char;
    bytes += length;
  }
  return (body || 'file') + suffix;
}
function safeStoredFilename(value: unknown): value is string {
  return (
    typeof value === 'string' &&
    value.length > 0 &&
    value === safeAssetFilename(value) &&
    !/[\\/]/.test(value) &&
    !value.startsWith('.')
  );
}
export function assetKind(filename: string, mime: string): AssetKind {
  const ext = path.extname(filename).toLowerCase();
  if (
    mime.startsWith('image/') ||
    ['.png', '.jpg', '.jpeg', '.webp', '.gif', '.svg', '.avif', '.heic', '.bmp', '.tif', '.tiff'].includes(ext)
  )
    return 'image';
  if (mime === 'text/html' || ['.html', '.htm'].includes(ext)) return 'web';
  if (mime.startsWith('audio/')) return 'audio';
  if (mime.startsWith('video/')) return 'video';
  if (
    [
      '.json',
      '.csv',
      '.tsv',
      '.yaml',
      '.yml',
      '.js',
      '.ts',
      '.tsx',
      '.jsx',
      '.css',
      '.sql',
      '.py',
      '.log',
      '.xml'
    ].includes(ext)
  )
    return 'data';
  if (
    mime.startsWith('text/') ||
    ['.pdf', '.md', '.txt', '.doc', '.docx', '.xls', '.xlsx', '.ppt', '.pptx', '.rtf'].includes(ext)
  )
    return 'document';
  return 'other';
}
function sourceURL(value?: string): string | undefined {
  if (!value || !isChatURL(value)) return undefined;
  const url = new URL(value);
  if (/^\/(auth|api)(\/|$)/.test(url.pathname)) return undefined;
  url.search = '';
  url.hash = '';
  return url.href;
}
function normalizeSource(value: AssetSource): AssetSource {
  if (!value || !['download', 'import', 'conversion'].includes(value.kind)) return fail();
  if (value.tabId !== undefined && !isId(value.tabId)) return fail();
  if (value.fromAssetId !== undefined && !isId(value.fromAssetId)) return fail();
  if ((value.kind === 'conversion') !== !!value.fromAssetId) return fail();
  for (const key of ['profileName', 'title', 'conversationURL', 'conversionFormat'] as const)
    if (value[key] !== undefined && typeof value[key] !== 'string') return fail();
  const clean = (v: string | undefined, max: number) =>
    v
      ?.replace(/[\u0000-\u001f\u007f\u202a-\u202e\u2066-\u2069]/g, ' ')
      .trim()
      .slice(0, max) || undefined;
  return {
    kind: value.kind,
    profileName: clean(value.profileName, 40),
    tabId: value.tabId,
    answerId:
      typeof value.answerId === 'string' && /^[a-zA-Z0-9_-]{1,120}$/.test(value.answerId) ? value.answerId : undefined,
    conversationURL: sourceURL(value.conversationURL),
    title: clean(value.title, 240),
    fromAssetId: value.fromAssetId,
    conversionFormat: clean(value.conversionFormat, 20)
  };
}

function part(s: string, limit: number) {
  const result = safeAssetFilename(Array.from(s.replace(/[\\/]/g, '_')).slice(0, limit).join(''), 'win32').replace(
    /^\.+/,
    '_'
  );
  return result || '未命名';
}
function validFolder(v: unknown): v is string {
  return safeStoredFilename(v) && v === safeAssetFilename(v, 'win32') && v.length <= 90;
}
function hash(value: string) {
  return createHash('sha256').update(value).digest('hex');
}
function conversationId(source: AssetSource) {
  return source.conversationURL && new URL(source.conversationURL).pathname.match(/\/c\/([\w-]+)\/?$/)?.[1];
}
function groupFor(asset: AssetRecord, existing: AssetRecord[], manual?: string): Generation | undefined {
  const { profileId, source, createdAt } = asset;
  const conversation = conversationId(source);
  if (!manual && (!conversation || !source.answerId)) return;
  const key = manual ? hash(randomUUID()) : hash([profileId, conversation, source.answerId].join('/'));
  const same = existing.find((a) => a.profileId === profileId && a.generation?.key === key)?.generation;
  if (same) return same;
  const prior =
    conversation &&
    existing.find(
      (a) => a.profileId === profileId && a.generation && conversationId(a.source) === conversation && a.source.answerId
    )?.generation;
  const d = new Date(createdAt);
  const stamp = [d.getFullYear(), d.getMonth() + 1, d.getDate(), d.getHours(), d.getMinutes()].map((i) =>
    String(i).padStart(2, '0')
  );
  const title = source.title?.replace(/^(ChatGPT\s*[-–—]\s*)|(\s*[-–—]\s*ChatGPT)$/gi, '') || '未命名会话';
  return {
    key,
    createdAt,
    conversation: prior ? prior.conversation : part(title, 24) + ' · ' + hash(conversation || key).slice(0, 8),
    folder:
      stamp.slice(0, 3).join('-') +
      ' ' +
      stamp.slice(3).join('-') +
      ' ' +
      part(manual || path.parse(asset.fileName).name, 18) +
      ' · ' +
      key.slice(0, 8)
  };
}
function folders(asset: AssetRecord): string[] {
  if (!asset.accountFolder) return [asset.profileId, asset.id];
  const g = asset.generation;
  return g
    ? [asset.accountFolder, g.conversation, g.folder, ...(asset.source.kind === 'conversion' ? ['转换'] : [])]
    : [asset.accountFolder, '未分类'];
}
export function validateAssetLibrary(value: unknown): AssetLibrary {
  if (!object(value) || value.schema !== 1 || !Array.isArray(value.assets) || value.assets.length > MAX_ASSETS)
    return fail();
  const ids = new Map<string, AssetRecord>();
  const locations = new Set<string>();
  const batches = new Map<string, string>();
  const records = value.assets.map((raw: unknown): AssetRecord => {
    if (
      !object(raw) ||
      !isId(raw.id) ||
      !isId(raw.profileId) ||
      ids.has(raw.id) ||
      !label(raw.name, 240) ||
      /[\\/]/.test(raw.name) ||
      !safeStoredFilename(raw.fileName) ||
      !label(raw.mime, 160) ||
      mimeType(raw.mime) !== raw.mime ||
      !kinds.has(raw.kind as AssetKind) ||
      !statuses.has(raw.status as AssetStatus)
    )
      return fail();
    if (
      !number(raw.size) ||
      !number(raw.receivedBytes) ||
      !number(raw.totalBytes) ||
      !number(raw.createdAt) ||
      !number(raw.updatedAt) ||
      !Array.isArray(raw.tags) ||
      raw.tags.length > 12 ||
      raw.tags.some((t) => !label(t, 32)) ||
      new Set(raw.tags).size !== raw.tags.length ||
      typeof raw.favorite !== 'boolean' ||
      !object(raw.source)
    )
      return fail();
    if (raw.trashedAt !== undefined && !number(raw.trashedAt)) return fail();
    if (raw.error !== undefined && !label(raw.error, 500)) return fail();
    if (raw.sha256 !== undefined && (typeof raw.sha256 !== 'string' || !/^[a-f0-9]{64}$/.test(raw.sha256)))
      return fail();
    if (raw.status === 'ready' && (!raw.sha256 || raw.receivedBytes !== raw.size || raw.totalBytes !== raw.size))
      return fail();
    const normalized = normalizeSource(raw.source as AssetSource);
    for (const key of [
      'profileName',
      'title',
      'tabId',
      'answerId',
      'conversationURL',
      'fromAssetId',
      'conversionFormat'
    ] as const)
      if (raw.source[key] !== undefined && raw.source[key] !== normalized[key]) return fail();
    if (normalized.kind === 'conversion' && !normalized.fromAssetId) return fail();
    if (normalized.kind !== 'conversion' && normalized.fromAssetId) return fail();
    const record: AssetRecord = {
      id: raw.id,
      profileId: raw.profileId,
      name: raw.name,
      fileName: raw.fileName,
      mime: raw.mime,
      kind: raw.kind as AssetKind,
      status: raw.status as AssetStatus,
      size: raw.size,
      receivedBytes: raw.receivedBytes,
      totalBytes: raw.totalBytes,
      createdAt: raw.createdAt,
      updatedAt: raw.updatedAt,
      tags: raw.tags as string[],
      favorite: raw.favorite,
      source: normalized
    };
    if (raw.sha256 !== undefined) record.sha256 = raw.sha256 as string;
    if (raw.trashedAt !== undefined) record.trashedAt = raw.trashedAt as number;
    if (raw.error !== undefined) record.error = raw.error as string;

    if (raw.cleared !== undefined) {
      if (typeof raw.cleared !== 'boolean' || normalized.kind !== 'download') return fail();
      record.cleared = raw.cleared;
    }
    if (raw.accountFolder !== undefined) {
      if (!validFolder(raw.accountFolder) || !raw.accountFolder.endsWith(' · ' + record.profileId.slice(0, 12)))
        return fail();
      record.accountFolder = raw.accountFolder;
    }
    const g = raw.generation;
    if (g !== undefined) {
      if (
        !record.accountFolder ||
        !object(g) ||
        !validFolder(g.conversation) ||
        !validFolder(g.folder) ||
        !number(g.createdAt) ||
        typeof g.key !== 'string' ||
        !/^[a-f0-9]{64}$/.test(g.key) ||
        !g.folder.endsWith(' · ' + g.key.slice(0, 8))
      )
        return fail();
      record.generation = { key: g.key, conversation: g.conversation, folder: g.folder, createdAt: g.createdAt };
      const identity = [record.profileId, record.accountFolder, g.conversation, g.folder, g.createdAt].join('/');
      if (batches.has(g.key) && batches.get(g.key) !== identity) return fail();
      batches.set(g.key, identity);
    }
    const location = [...folders(record), record.fileName].join('/').toLowerCase();
    if (locations.has(location)) return fail();
    locations.add(location);
    ids.set(record.id, record);
    return record;
  });
  const done = new Set<string>();
  for (const item of records) {
    let current: AssetRecord | undefined = item;
    const chain = new Set<string>();
    while (current && !done.has(current.id)) {
      if (chain.has(current.id)) return fail();
      chain.add(current.id);
      const parentId: string | undefined = current.source.fromAssetId;
      if (!parentId) break;
      const parent = ids.get(parentId);
      if (!parent || parent.profileId !== current.profileId) return fail();
      current = parent;
    }
    for (const id of chain) done.add(id);
  }
  return structuredClone({ schema: 1, assets: records });
}
function atomicJSON(file: string, value: AssetLibrary): void {
  const temporary = `${file}.${randomUUID()}.tmp`;
  let fd: number | undefined;
  try {
    fd = openSync(temporary, 'wx', 0o600);
    writeFileSync(fd, JSON.stringify(value) + '\n');
    fsyncSync(fd);
    closeSync(fd);
    fd = undefined;
    renameSync(temporary, file);
  } finally {
    if (fd !== undefined) closeSync(fd);
    if (existsSync(temporary)) unlinkSync(temporary);
  }
}

export class AssetStore {
  readonly directory: string;
  readonly filesDirectory: string;
  readonly indexFile: string;
  readonly backupFile: string;
  readonly recoveryNotice?: string;
  private current: AssetLibrary;
  constructor(
    dataDirectory: string,
    private readonly grouped = process.platform === 'win32' || process.platform === 'darwin'
  ) {
    if (!path.isAbsolute(dataDirectory)) throw new Error('资产数据目录必须为绝对路径');
    this.directory = path.join(dataDirectory, 'assets');
    mkdirSync(this.directory, { recursive: true, mode: 0o700 });
    if (lstatSync(this.directory).isSymbolicLink()) throw new Error('资产目录不能是符号链接');
    this.filesDirectory = path.join(realpathSync(this.directory), 'files');
    mkdirSync(this.filesDirectory, { recursive: true, mode: 0o700 });
    if (lstatSync(this.filesDirectory).isSymbolicLink()) throw new Error('资产文件目录不能是符号链接');
    this.indexFile = path.join(this.directory, 'library.json');
    this.backupFile = path.join(this.directory, 'library.backup.json');
    if (!existsSync(this.indexFile) && !existsSync(this.backupFile)) {
      if (readdirSync(this.filesDirectory).some((n) => !n.startsWith('._') && n !== '.DS_Store'))
        throw new Error('发现资产文件但索引和备份均缺失，请保留目录并恢复索引。');
      this.current = { schema: 1, assets: [] };
      atomicJSON(this.indexFile, this.current);
    } else {
      try {
        this.current = this.readIndex(this.indexFile);
      } catch {
        try {
          this.current = this.readIndex(this.backupFile);
        } catch {
          throw new Error('资产索引和备份均无法读取，原文件已保留，程序不会清空或重建资产库。');
        }
        if (existsSync(this.indexFile))
          renameSync(this.indexFile, path.join(this.directory, `library.corrupt-${Date.now()}-${randomUUID()}.json`));
        atomicJSON(this.indexFile, this.current);
        this.recoveryNotice = '已从有效备份恢复资产索引，损坏索引和全部文件均已保留。';
      }
    }
    if (this.current.assets.some((a) => activeStatuses.has(a.status))) {
      const next = this.read();
      for (const asset of next.assets)
        if (activeStatuses.has(asset.status)) {
          asset.status = 'interrupted';
          asset.error =
            asset.source.kind === 'conversion'
              ? '应用退出时转换尚未完成，原件已保留，可从原件重新转换。'
              : '应用退出时任务尚未完成，请从来源重新下载或导入。';
          asset.updatedAt = Date.now();
        }
      this.save(next);
    }
  }
  private readIndex(file: string): AssetLibrary {
    const stat = lstatSync(file);
    if (!stat.isFile() || stat.isSymbolicLink() || stat.size > MAX_INDEX_BYTES) return fail();
    return validateAssetLibrary(JSON.parse(readFileSync(file, 'utf8')));
  }
  read(): AssetLibrary {
    return structuredClone(this.current);
  }
  list(profileId: string): AssetRecord[] {
    requireId(profileId);
    return structuredClone(this.current.assets.filter((a) => a.profileId === profileId));
  }
  get(profileId: string, assetId: string): AssetRecord {
    requireId(profileId);
    requireId(assetId);
    const asset = this.current.assets.find((a) => a.id === assetId && a.profileId === profileId);
    if (!asset) throw new Error('该账号中不存在这份资产');
    return structuredClone(asset);
  }
  private save(next: AssetLibrary): void {
    if (
      lstatSync(this.directory).isSymbolicLink() ||
      realpathSync(this.directory) !== path.dirname(this.filesDirectory)
    )
      throw new Error('资产索引目录已改变，请先恢复目录。');
    const valid = validateAssetLibrary(next);
    if (Buffer.byteLength(JSON.stringify(valid)) > MAX_INDEX_BYTES)
      throw new Error('资产索引已达到容量上限，请先导出整理。');
    atomicJSON(this.backupFile, this.current);
    atomicJSON(this.indexFile, valid);
    this.current = valid;
  }
  private patch(profileId: string, assetId: string, change: (asset: AssetRecord) => void): AssetRecord {
    this.get(profileId, assetId);
    const next = this.read();
    const asset = next.assets.find((a) => a.id === assetId && a.profileId === profileId)!;
    change(asset);
    asset.updatedAt = Date.now();
    this.save(next);
    return this.get(profileId, assetId);
  }
  private folder(asset: AssetRecord, create = false): string {
    let folder = this.filesDirectory;
    if (lstatSync(folder).isSymbolicLink() || realpathSync(folder) !== this.filesDirectory)
      throw new Error('资产文件目录已改变，请先恢复目录。');
    for (const id of folders(asset)) {
      if (!validFolder(id)) return fail();
      folder = path.join(folder, id);
      if (create && !existsSync(folder)) mkdirSync(folder, { mode: 0o700 });
      const stat = lstatSync(folder);
      if (!stat.isDirectory() || stat.isSymbolicLink() || realpathSync(folder) !== folder)
        throw new Error('资产路径包含不安全的目录链接');
    }
    return folder;
  }
  private filePath(asset: AssetRecord, pending = false): string {
    if (!safeStoredFilename(asset.fileName)) return fail();
    const result = path.join(this.folder(asset), pending ? `.${asset.id}.part` : asset.fileName);
    if (lstatSync(result, { throwIfNoEntry: false })?.isSymbolicLink()) throw new Error('资产文件不能是符号链接');
    return result;
  }
  private account(profileId: string, name?: string) {
    return (
      this.current.assets.find((a) => a.profileId === profileId && a.accountFolder)?.accountFolder ||
      part(name || '账号', 18) + ' · ' + profileId.slice(0, 12)
    );
  }
  recentDownloads(profileId: string) {
    requireId(profileId);
    const all = this.current.assets
      .filter((a) => a.profileId === profileId && a.source.kind === 'download' && !a.trashedAt && !a.cleared)
      .reverse();
    const running = all.filter((a) => activeStatuses.has(a.status));
    return structuredClone([...running, ...all.filter((a) => !activeStatuses.has(a.status)).slice(0, 5)]);
  }
  directoryFor(profileId: string, id: string) {
    return this.folder(this.get(profileId, id));
  }
  downloadRoot(profileId: string, name: string) {
    requireId(profileId);
    const root = this.folder(
      { profileId, id: randomUUID(), accountFolder: this.account(profileId, name) } as AssetRecord,
      true
    );
    return path.dirname(root);
  }
  private allocate(asset: AssetRecord) {
    const dir = this.folder(asset, true);
    const names = new Set(
      [
        ...readdirSync(dir),
        ...this.current.assets.filter((a) => folders(a).join('/') === folders(asset).join('/')).map((a) => a.fileName)
      ].map((s) => s.toLowerCase())
    );
    const { name, ext } = path.parse(asset.fileName);
    // Leave room for Electron's temporary suffix on Windows.
    const limit = Math.max(32, 238 - dir.length);
    for (let i = 1; i <= MAX_ASSETS + 1; i++) {
      const suffix = (i === 1 ? '' : ' (' + i + ')') + (ext.length < 25 ? ext : '');
      const chars = Array.from(name);
      while (
        chars.length &&
        (chars.join('').length + suffix.length > limit || Buffer.byteLength(chars.join('') + suffix) > 180)
      )
        chars.pop();
      const candidate = safeAssetFilename((chars.join('') || 'file') + suffix);
      if (!names.has(candidate.toLowerCase()) && !lstatSync(path.join(dir, candidate), { throwIfNoEntry: false })) {
        if (asset.name === asset.fileName) asset.name = candidate;
        asset.fileName = candidate;
        return;
      }
    }
    throw Error('文件名冲突过多，请清理目标目录');
  }
  clearDownload(profileId: string, id: string) {
    const a = this.get(profileId, id);
    if (a.source.kind !== 'download' || activeStatuses.has(a.status)) throw Error('仅能清除已结束的下载记录');
    this.patch(profileId, id, (item) => {
      item.cleared = true;
    });
  }
  async classify(
    profileId: string,
    id: string,
    targetId: string | undefined,
    name: string | undefined,
    allowed: () => boolean
  ) {
    const original = await this.verifyFile(profileId, id);
    const asset = this.get(profileId, id);
    if (!this.grouped || asset.generation || asset.source.kind !== 'download' || !allowed())
      throw Error('请重新选择当前账号未分类的下载');
    if (targetId) {
      const target = this.get(profileId, targetId);
      if (target.trashedAt || !target.generation) throw Error('目标批次已变化');
      asset.generation = target.generation;
      asset.accountFolder = target.accountFolder;
    } else {
      if (typeof name !== 'string' || !label(name.trim(), 48)) throw Error('请填写批次名称');
      asset.accountFolder = this.account(profileId, asset.source.profileName);
      asset.generation = groupFor(asset, this.current.assets, name.trim());
    }
    this.allocate(asset);
    const dest = this.filePath(asset);
    // Publish a second name first. Failure cannot remove the original bytes.
    linkSync(original, dest);
    try {
      this.patch(profileId, id, (a) => Object.assign(a, asset));
    } catch (error) {
      unlinkSync(dest);
      throw error;
    }
    try {
      atomicJSON(this.backupFile, this.current);
      unlinkSync(original);
    } catch {
      throw Error('批次已保存，旧文件仍保留。请检查原目录。');
    }
  }
  reserve(profileId: string, filename: string, mime: string, source: AssetSource, totalBytes = 0): AssetRecord {
    requireId(profileId);
    if (!number(totalBytes)) throw new Error('文件大小无效');
    if (this.current.assets.length >= MAX_ASSETS) throw new Error('资产数量已达到上限，请先导出整理。');
    const cleanSource = normalizeSource(source);
    if (cleanSource.kind === 'conversion') {
      const parent = this.get(profileId, cleanSource.fromAssetId || '');
      if (parent.status !== 'ready' || parent.trashedAt !== undefined) throw new Error('请先恢复并检查原始文件');
    }
    let fileName = safeAssetFilename(filename);
    if (fileName.startsWith('.')) fileName = safeAssetFilename('file-' + fileName.replace(/^\.+/, ''));
    const now = Date.now();
    const asset: AssetRecord = {
      id: randomUUID(),
      profileId,
      name: fileName,
      fileName,
      mime: mimeType(mime),
      kind: assetKind(fileName, mimeType(mime)),
      status: cleanSource.kind === 'download' ? 'downloading' : 'processing',
      size: 0,
      receivedBytes: 0,
      totalBytes,
      createdAt: now,
      updatedAt: now,
      tags: [],
      favorite: false,
      source: cleanSource
    };
    if (this.grouped && cleanSource.kind === 'download') {
      asset.accountFolder = this.account(profileId, cleanSource.profileName);
      asset.generation = groupFor(asset, this.current.assets);
    } else if (this.grouped && cleanSource.fromAssetId) {
      const parent = this.get(profileId, cleanSource.fromAssetId);
      if (parent.generation) {
        asset.accountFolder = parent.accountFolder;
        asset.generation = parent.generation;
      }
    }
    if (asset.accountFolder) this.allocate(asset);
    else this.folder(asset, true);
    const next = this.read();
    next.assets.push(asset);
    this.save(next);
    return this.get(profileId, asset.id);
  }
  pendingPath(profileId: string, assetId: string): string {
    const asset = this.get(profileId, assetId);
    if (!activeStatuses.has(asset.status) || asset.trashedAt !== undefined) throw new Error('资产当前不接受写入');
    return this.filePath(asset, true);
  }
  progress(
    profileId: string,
    assetId: string,
    receivedBytes: number,
    totalBytes: number,
    status: 'downloading' | 'paused' | 'interrupted'
  ): AssetRecord {
    const asset = this.get(profileId, assetId);
    if (!['downloading', 'paused', 'interrupted'].includes(asset.status)) return asset;
    if (!number(receivedBytes) || !number(totalBytes)) throw new Error('下载进度无效');
    if (status === 'downloading' && asset.status === status) {
      const live = this.current.assets.find((a) => a.id === assetId && a.profileId === profileId)!;
      Object.assign(live, { receivedBytes, totalBytes, updatedAt: Date.now() });
      return structuredClone(live);
    }
    return this.patch(profileId, assetId, (a) => {
      a.receivedBytes = receivedBytes;
      a.totalBytes = totalBytes;
      a.status = status;
    });
  }
  fail(
    profileId: string,
    assetId: string,
    status: 'failed' | 'cancelled' | 'interrupted',
    message: string
  ): AssetRecord {
    const asset = this.get(profileId, assetId);
    if (asset.status === 'ready') return asset;
    return this.patch(profileId, assetId, (a) => {
      a.status = status;
      a.error =
        message.replace(/[\u0000-\u001f\u007f\u202a-\u202e\u2066-\u2069]/g, ' ').slice(0, 500) ||
        '文件操作失败，请重试。';
    });
  }
  private async digest(file: string): Promise<{ size: number; sha256: string }> {
    const handle = await open(file, constants.O_RDONLY | (constants.O_NOFOLLOW || 0));
    try {
      const before = await handle.stat();
      if (!before.isFile()) throw new Error('只支持普通资产文件');
      const hash = createHash('sha256');
      let bytes = 0;
      for await (const chunk of handle.createReadStream({ autoClose: false })) {
        hash.update(chunk);
        bytes += chunk.length;
      }
      const after = await handle.stat();
      if (bytes !== before.size || before.size !== after.size || before.mtimeMs !== after.mtimeMs)
        throw new Error('文件在校验时发生变化，请重新导入');
      return { size: bytes, sha256: hash.digest('hex') };
    } finally {
      await handle.close();
    }
  }
  async complete(profileId: string, assetId: string): Promise<AssetRecord> {
    const asset = this.get(profileId, assetId);
    if (!activeStatuses.has(asset.status) && asset.status !== 'interrupted')
      throw new Error('资产任务已结束，不能重复完成');
    this.patch(profileId, assetId, (a) => {
      a.status = 'processing';
    });
    const pending = this.filePath(asset, true);
    try {
      const digest = await this.digest(pending);
      const latest = this.get(profileId, assetId);
      if (latest.status !== 'processing' || latest.trashedAt !== undefined) throw new Error('资产任务已取消');
      const destination = this.filePath(latest);
      if (existsSync(destination)) throw new Error('目标资产文件已存在，已停止覆盖');
      // Windows FlushFileBuffers requires a handle opened for writing.
      const fd = openSync(
        pending,
        (process.platform === 'win32' ? constants.O_RDWR : constants.O_RDONLY) | (constants.O_NOFOLLOW || 0)
      );
      try {
        fsyncSync(fd);
      } finally {
        closeSync(fd);
      }
      if (latest.accountFolder) {
        linkSync(pending, destination);
        unlinkSync(pending);
      } else renameSync(pending, destination);
      return this.patch(profileId, assetId, (a) => {
        a.status = 'ready';
        a.size = digest.size;
        a.receivedBytes = digest.size;
        a.totalBytes = digest.size;
        a.sha256 = digest.sha256;
        delete a.error;
      });
    } catch (error) {
      if (this.get(profileId, assetId).status === 'processing')
        this.fail(profileId, assetId, 'failed', error instanceof Error ? error.message : '文件校验或归档失败');
      throw error;
    }
  }
  async importFile(
    profileId: string,
    sourceFile: string,
    source: AssetSource = { kind: 'import' },
    name?: string,
    mime = 'application/octet-stream'
  ): Promise<AssetRecord> {
    if (!path.isAbsolute(sourceFile)) throw new Error('导入文件必须来自原生文件选择结果');
    if (source.kind === 'download') throw new Error('下载文件应从下载事件归档');
    // O_NOFOLLOW is unavailable on Windows. Check both the selected path and
    // the opened file identity so a symlink or replacement cannot supply bytes.
    const selected = lstatSync(sourceFile);
    if (selected.isSymbolicLink())
      throw Object.assign(new Error('ELOOP: 不支持导入符号链接，请选择原始文件'), { code: 'ELOOP' });
    const handle = await open(sourceFile, constants.O_RDONLY | (constants.O_NOFOLLOW || 0));
    let asset: AssetRecord | undefined;
    try {
      const before = await handle.stat(),
        current = lstatSync(sourceFile);
      if (!before.isFile() || !selected.isFile()) throw new Error('不支持导入目录或设备文件');
      if (
        current.isSymbolicLink() ||
        selected.dev !== before.dev ||
        selected.ino !== before.ino ||
        current.dev !== before.dev ||
        current.ino !== before.ino
      )
        throw new Error('导入来源发生变化，已停止读取');
      asset = this.reserve(profileId, name || path.basename(sourceFile), mime, source, before.size);
      const destination = this.pendingPath(profileId, asset.id);
      let copied = 0;
      const counter = new Transform({
        transform(chunk: Buffer, _encoding, callback) {
          copied += chunk.length;
          callback(null, chunk);
        }
      });
      await pipeline(
        handle.createReadStream({ autoClose: false }),
        counter,
        createWriteStream(destination, { flags: 'wx', mode: 0o600 })
      );
      const after = await handle.stat();
      if (copied !== before.size || before.size !== after.size || before.mtimeMs !== after.mtimeMs)
        throw new Error('导入过程中文件发生变化，原文件未修改，请重试');
      return await this.complete(profileId, asset.id);
    } catch (error) {
      if (asset && activeStatuses.has(this.get(profileId, asset.id).status))
        this.fail(profileId, asset.id, 'failed', error instanceof Error ? error.message : '导入失败，原文件已保留');
      throw error;
    } finally {
      await handle.close();
    }
  }
  resolveFile(profileId: string, assetId: string): string {
    const asset = this.get(profileId, assetId);
    if (asset.status !== 'ready' || asset.trashedAt !== undefined) throw new Error('资产尚未就绪，或已移入回收站');
    const result = this.filePath(asset);
    const stat = lstatSync(result);
    if (!stat.isFile() || stat.isSymbolicLink()) throw new Error('资产文件已丢失或被替换，请重新导入');
    return result;
  }
  async verifyFile(profileId: string, assetId: string): Promise<string> {
    const asset = this.get(profileId, assetId);
    let file: string;
    try {
      file = this.resolveFile(profileId, assetId);
    } catch (error) {
      if (asset.status === 'ready' && asset.trashedAt === undefined)
        this.patch(profileId, assetId, (a) => {
          a.status = 'missing';
          a.error = '资产文件已丢失或被替换，请重新导入。';
        });
      throw error;
    }
    let result: { size: number; sha256: string };
    try {
      result = await this.digest(file);
    } catch (error) {
      const latest = this.get(profileId, assetId);
      if (latest.status === 'ready' && latest.trashedAt === undefined)
        this.patch(profileId, assetId, (a) => {
          a.status = 'changed';
          a.error = '文件校验失败或正在变化，请重新导入后使用。';
        });
      throw error;
    }
    if (result.size !== asset.size || result.sha256 !== asset.sha256) {
      this.patch(profileId, assetId, (a) => {
        a.status = 'changed';
        a.error = '资产文件已在应用外发生变化，请重新导入后使用。';
      });
      throw new Error('文件摘要与归档记录不一致，已停止读取或发送');
    }
    const latest = this.get(profileId, assetId);
    if (latest.status !== 'ready' || latest.trashedAt !== undefined) throw new Error('资产状态已改变，请重新选择');
    return this.resolveFile(profileId, assetId);
  }
  rename(profileId: string, assetId: string, name: string): AssetRecord {
    const asset = this.get(profileId, assetId);
    const clean = name.trim();
    if (!label(clean, 240) || /[\\/]/.test(clean) || clean === '.' || clean === '..')
      throw new Error('文件名不能为空，也不能包含路径或控制字符');
    if (path.extname(clean).toLowerCase() !== path.extname(asset.fileName).toLowerCase())
      throw new Error('请保留文件扩展名，使用“转换格式”创建其他格式');
    return this.patch(profileId, assetId, (a) => {
      a.name = clean;
    });
  }
  setTags(profileId: string, assetId: string, tags: string[]): AssetRecord {
    if (!Array.isArray(tags) || tags.length > 12 || tags.some((t) => !label(t, 32)))
      throw new Error('最多支持 12 个标签，每个标签最多 32 个字符');
    return this.patch(profileId, assetId, (a) => {
      a.tags = [...new Set(tags.map((t) => t.trim()).filter(Boolean))];
    });
  }
  setFavorite(profileId: string, assetId: string, favorite: boolean): AssetRecord {
    if (typeof favorite !== 'boolean') throw new Error('收藏状态无效');
    return this.patch(profileId, assetId, (a) => {
      a.favorite = favorite;
    });
  }
  editMany(profileId: string, ids: string[], changes: { favorite?: boolean; trashed?: boolean }): void {
    if (!Array.isArray(ids) || !ids.length || ids.length > 1000 || new Set(ids).size !== ids.length)
      throw new Error('请选择 1–1000 个不同的资产');
    if (changes.favorite !== undefined && typeof changes.favorite !== 'boolean') throw new Error('收藏状态无效');
    if (changes.trashed !== undefined && typeof changes.trashed !== 'boolean') throw new Error('回收站状态无效');
    if (changes.trashed === undefined && changes.favorite === undefined) throw new Error('未指定需要修改的资产状态');
    const owned = ids.map((id) => this.get(profileId, id));
    if (changes.trashed && owned.some((a) => activeStatuses.has(a.status)))
      throw new Error('请先取消所选资产中正在进行的下载或转换');
    const next = this.read(),
      selected = new Set(ids),
      now = Date.now();
    for (const asset of next.assets)
      if (asset.profileId === profileId && selected.has(asset.id)) {
        if (changes.favorite !== undefined) asset.favorite = changes.favorite;
        if (changes.trashed !== undefined) {
          if (changes.trashed) asset.trashedAt = now;
          else delete asset.trashedAt;
        }
        asset.updatedAt = now;
      }
    this.save(next);
  }
  setTrashed(profileId: string, assetId: string, trashed: boolean): AssetRecord {
    if (typeof trashed !== 'boolean') throw new Error('回收站状态无效');
    const asset = this.get(profileId, assetId);
    if (trashed && activeStatuses.has(asset.status)) throw new Error('请先取消正在进行的下载或转换');
    return this.patch(profileId, assetId, (a) => {
      if (trashed) a.trashedAt = Date.now();
      else delete a.trashedAt;
    });
  }
}
