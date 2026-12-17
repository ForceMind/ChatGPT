import { createHash } from 'node:crypto';
import { createReadStream } from 'node:fs';
import { lstat } from 'node:fs/promises';
import path from 'node:path';
import { crc32 } from 'node:zlib';
import * as yauzl from 'yauzl';
import type { Conversation, LibraryFile, LibraryNode } from '../../shared/conversations';

const MiB = 1024 * 1024;
const MAX_JSON_BYTES = 64 * MiB;
const MAX_PARSED_BYTES = 192 * MiB;
const MAX_ATTACHMENT_BYTES = 32 * MiB;
const MAX_SOURCE_BYTES = 1024 * MiB;
const MAX_ENTRY_COUNT = 20_000;
const MAX_FILES = 32;
const MAX_ROWS = 30_000;
const MAX_NODES = 50_000;
const conversationName = /^conversations(?:[-_](\d{1,6}))?\.json$/i;
const record = (value: unknown): Record<string, unknown> =>
  value && typeof value === 'object' && !Array.isArray(value) ? (value as Record<string, unknown>) : {};
const string = (value: unknown): string => (typeof value === 'string' ? value : '');
const nonempty = (value: unknown): string => string(value).trim();
const sha = (value: string): string => createHash('sha256').update(value).digest('hex');
type FileSource = { file: string; size: number; mtimeMs: number; ctimeMs: number; ino: number; dev: number };
type ZipLocation = { source: FileSource; entry: yauzl.Entry };

async function sourceOf(file: string): Promise<FileSource> {
  const stat = await lstat(file).catch(() => {
    throw Error('无法访问选定的本地文件。');
  });
  const { size, mtimeMs, ctimeMs, ino, dev } = stat;
  if (!stat.isFile() || size === 0 || size > MAX_SOURCE_BYTES) throw Error('请选择有效的本地 ZIP 或 JSON 文件。');
  return { file, size, mtimeMs, ctimeMs, ino, dev };
}

async function verifySource(source: FileSource) {
  const current = await sourceOf(source.file);
  if (
    current.size !== source.size ||
    current.ino !== source.ino ||
    current.dev !== source.dev ||
    current.mtimeMs !== source.mtimeMs ||
    current.ctimeMs !== source.ctimeMs
  )
    throw Error('源文件已改变，请重新选择后再导入。');
}

async function digestFile(source: FileSource): Promise<string> {
  const hash = createHash('sha256');
  let bytes = 0;
  for await (const chunk of createReadStream(source.file)) {
    bytes += chunk.length;
    if (bytes > source.size) throw Error('源文件已改变，请重新选择后再导入。');
    hash.update(chunk);
  }
  await verifySource(source);
  if (bytes !== source.size) throw Error('源文件已改变，请重新选择后再导入。');
  return hash.digest('hex');
}

async function readSourceJson(source: FileSource): Promise<Buffer> {
  const output = Buffer.alloc(source.size);
  let offset = 0;
  for await (const chunk of createReadStream(source.file)) {
    if (offset + chunk.length > output.length) throw Error('源文件已改变，请重新选择后再导入。');
    chunk.copy(output, offset);
    offset += chunk.length;
  }
  await verifySource(source);
  if (offset !== output.length) throw Error('源文件已改变，请重新选择后再导入。');
  return output;
}

async function openZip(file: string): Promise<yauzl.ZipFile> {
  return new Promise((resolve, reject) => {
    yauzl.open(
      file,
      { lazyEntries: true, autoClose: false, strictFileNames: true, validateEntrySizes: true },
      (error, zip) => (error || !zip ? reject(Error('无法读取 ZIP 文件。')) : resolve(zip))
    );
  });
}

function safeEntry(entry: yauzl.Entry): string {
  const full = entry.fileName;
  const name = full.endsWith('/') ? full.slice(0, -1) : full;
  const mode = (entry.externalFileAttributes >>> 16) & 0o170000;
  if (
    !name ||
    name.length > 1024 ||
    [...name].some((char) => char.charCodeAt(0) < 32) ||
    name
      .split('/')
      .some(
        (part) =>
          !part ||
          part === '.' ||
          part === '..' ||
          /[\\:<>"|?*]/.test(part) ||
          /[. ]$/.test(part) ||
          /^(?:aux|con|nul|prn|com[1-9¹²³]|lpt[1-9¹²³])(?:\.|$)/i.test(part)
      ) ||
    (mode !== 0 && mode !== (full.endsWith('/') ? 0o040000 : 0o100000)) ||
    !!(entry.generalPurposeBitFlag & 1) ||
    ![0, 8].includes(entry.compressionMethod)
  )
    throw Error('ZIP 包含不安全的路径、特殊文件或不受支持的加密方式。');
  return name;
}

async function listEntries(zip: yauzl.ZipFile): Promise<yauzl.Entry[]> {
  return new Promise((resolve, reject) => {
    if (zip.entryCount > MAX_ENTRY_COUNT) {
      reject(Error('ZIP 文件条目过多。'));
      return;
    }
    const entries: yauzl.Entry[] = [];
    const seen = new Set<string>();
    let bytes = 0;
    zip.once('error', () => reject(Error('ZIP 文件的目录损坏。')));
    zip.once('end', () => resolve(entries));
    zip.on('entry', (entry: yauzl.Entry) => {
      try {
        const key = safeEntry(entry).normalize('NFC').toLowerCase();
        if (seen.has(key)) throw Error('ZIP 文件含重复条目。');
        seen.add(key);
        bytes += entry.uncompressedSize;
        if (!Number.isSafeInteger(bytes) || bytes > MAX_SOURCE_BYTES) throw Error('ZIP 展开后超过导入容量。');
        if (!entry.fileName.endsWith('/')) entries.push(entry);
        zip.readEntry();
      } catch (error) {
        reject(error);
      }
    });
    zip.readEntry();
  });
}

async function entryData(zip: yauzl.ZipFile, entry: yauzl.Entry, limit: number): Promise<Buffer> {
  if (!Number.isSafeInteger(entry.uncompressedSize) || entry.uncompressedSize > limit)
    throw Error('ZIP 条目超过导入容量。');
  return new Promise((resolve, reject) => {
    zip.openReadStream(entry, (error, stream) => {
      if (error || !stream) {
        reject(Error('无法读取 ZIP 条目。'));
        return;
      }
      const output = Buffer.alloc(entry.uncompressedSize);
      let offset = 0;
      stream.on('data', (chunk: Buffer) => {
        if (!Buffer.isBuffer(chunk) || offset + chunk.length > output.length) {
          reject(Error('ZIP 条目超出预期大小。'));
          stream.destroy();
          return;
        }
        chunk.copy(output, offset);
        offset += chunk.length;
      });
      stream.once('error', () => reject(Error('ZIP 条目损坏或展开大小异常。')));
      stream.once('end', () => {
        if (offset !== output.length || crc32(output) !== entry.crc32) {
          reject(Error('ZIP 条目校验失败。'));
          return;
        }
        resolve(output);
      });
    });
  });
}

function parseRows(content: Buffer): unknown[] {
  let value: unknown;
  try {
    value = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(content));
  } catch {
    throw Error('会话 JSON 无法解析。');
  }
  const envelope = record(value);
  if (Array.isArray(value)) return value;
  if (Array.isArray(envelope.conversations)) return envelope.conversations;
  if (Object.keys(record(envelope.mapping)).length > 0 || Array.isArray(envelope.messages)) return [value];
  throw Error('未找到受支持的会话记录。');
}

function checkShards(indexes: number[]) {
  if (indexes.length === 0) return;
  const sorted = [...indexes].sort((a, b) => a - b);
  if (sorted[0] > 1 || sorted.some((number, index) => number !== sorted[0] + index))
    throw Error('分片缺失或重复，请选择同一导出批次的全部分片。');
}

function fileReference(value: string) {
  // Stable references can appear as an opaque ID, a file-service URI or a sandbox export path.
  const reference = value.replace(/^(?:file-service|sediment):\/\//, '').replace(/^sandbox:\/mnt\/data\//, '');
  if (!reference || reference.length > 1024 || reference.includes('\\') || /^https?:/i.test(reference)) return '';
  return reference;
}

function zipReferenceKeys(name: string): string[] {
  const nameOnly = name.split('/').at(-1)!;
  const candidate = new Set([name, nameOnly, nameOnly.replace(/\.[^.]+$/, '')]);
  const fileId = nameOnly.match(/^(file[-_][a-zA-Z0-9]+)(?:[-_.]|$)/)?.[1];
  if (fileId) candidate.add(fileId);
  return [...candidate].map(sha);
}

export async function inspectFiles(paths: string[]) {
  if (!paths.length || paths.length > MAX_FILES || new Set(paths).size !== paths.length)
    throw Error('请选择 1 至 32 个不同的本地文件。');
  const sources = await Promise.all(paths.map(sourceOf));
  const bytes = sources.reduce((count, source) => count + source.size, 0);
  if (bytes > MAX_SOURCE_BYTES) throw Error('导出包总大小超过导入容量。');

  const rows: unknown[] = [];
  const digests: string[] = [];
  const shardIndexes: number[] = [];
  const attachments = new Map<string, ZipLocation | null>();
  let parsedBytes = 0;
  let parts = 0;
  let entriesSeen = 0;

  const consume = (payload: Buffer) => {
    const found = parseRows(payload);
    if (rows.length + found.length > MAX_ROWS) throw Error('会话数量超过本次导入容量。');
    for (const row of found) rows.push(row);
    parts++;
  };
  const reservePart = (size: number) => {
    parsedBytes += size;
    if (size > MAX_JSON_BYTES || parsedBytes > MAX_PARSED_BYTES) throw Error('会话 JSON 超过本次导入容量。');
  };
  for (const source of sources) {
    const extension = path.extname(source.file).toLowerCase();
    if (extension !== '.json' && extension !== '.zip') throw Error('仅支持官方导出的 ZIP 或 JSON 文件。');

    digests.push(await digestFile(source));
    if (extension === '.json') {
      const number = path.basename(source.file).match(conversationName)?.[1];
      if (number !== undefined) shardIndexes.push(Number(number));
      reservePart(source.size);
      const payload = await readSourceJson(source);
      consume(payload);
      continue;
    }

    const zip = await openZip(source.file);
    try {
      const entries = await listEntries(zip);
      entriesSeen += entries.length;
      if (entriesSeen > MAX_ENTRY_COUNT) throw Error('归档条目总数超过导入容量。');

      const jsonEntries = entries.filter((entry) => conversationName.test(path.posix.basename(entry.fileName)));
      if (jsonEntries.length === 0) throw Error('ZIP 中没有找到 conversations.json 或会话分片。');
      checkShards(
        jsonEntries.flatMap((entry) => {
          const suffix = path.posix.basename(entry.fileName).match(conversationName)?.[1];
          return suffix === undefined ? [] : [Number(suffix)];
        })
      );
      for (const entry of jsonEntries) {
        reservePart(entry.uncompressedSize);
        consume(await entryData(zip, entry, MAX_JSON_BYTES));
      }
      const jsonNames = new Set(jsonEntries.map((entry) => entry.fileName));
      for (const entry of entries) {
        if (jsonNames.has(entry.fileName) || entry.uncompressedSize > MAX_ATTACHMENT_BYTES) continue;
        for (const id of zipReferenceKeys(entry.fileName))
          attachments.set(id, attachments.has(id) ? null : { source, entry });
      }
      await verifySource(source);
    } finally {
      zip.close();
    }
  }
  checkShards(shardIndexes);

  async function attachment(file: LibraryFile): Promise<Buffer | undefined> {
    const location = attachments.get(file.id);
    if (!location) return undefined;
    const { source, entry } = location;
    await verifySource(source);
    const zip = await openZip(source.file);
    try {
      const data = await entryData(zip, entry, MAX_ATTACHMENT_BYTES);
      await verifySource(source);
      return data;
    } finally {
      zip.close();
    }
  }

  return {
    parts,
    bytes,
    rows,
    digest: sha(JSON.stringify(digests.sort())),
    workspaces: [...new Set(rows.map(workspaceOf))].sort(),
    attachment
  };
}

export function workspaceOf(raw: unknown): string {
  const source = record(raw);
  const workspace = nonempty(source.workspace_id) || nonempty(record(source.workspace).id);
  return workspace && workspace.length <= 200 ? workspace : 'unknown';
}

function timestamp(value: unknown): number | null {
  if (typeof value === 'string' && /^\d{4}-\d{2}-\d{2}T/.test(value)) {
    const parsed = Date.parse(value);
    return Number.isFinite(parsed) ? parsed : null;
  }
  if (typeof value !== 'number' || !Number.isFinite(value) || value < 0) return null;
  const millis = Math.round(value >= 100_000_000_000 ? value : value * 1000);
  return millis <= 8_640_000_000_000_000 ? millis : null;
}

function fileOf(raw: unknown): LibraryFile | undefined {
  const value = record(raw);
  const pointer = nonempty(value.asset_pointer) || nonempty(value.file_id) || nonempty(value.id) || nonempty(value.url);
  const reference = fileReference(pointer);
  const hint = nonempty(value.name) || nonempty(value.filename);
  if (!pointer && !hint) return;
  const name = (hint || reference || '未命名附件').replace(/\\/g, '/').split('/').at(-1) || '未命名附件';
  const mime = nonempty(value.mime_type) || nonempty(value.mimeType) || 'application/octet-stream';
  const size = value.size_bytes ?? value.size;
  return {
    id: sha(reference || pointer || JSON.stringify(raw)),
    name: name.slice(0, 260),
    mime,
    size: typeof size === 'number' && Number.isSafeInteger(size) && size >= 0 ? size : 0,
    state: reference ? 'available' : pointer ? 'reference-only' : 'missing'
  };
}

function messageFields(message: Record<string, unknown>): Omit<LibraryNode, 'id' | 'parent'> {
  const role = nonempty(record(message.author).role) || nonempty(message.role) || 'unknown';
  const content = message.content;
  const structured = record(content);
  const metadata = record(message.metadata);
  const files = new Map<string, LibraryFile>();
  const addFile = (item: unknown) => {
    const file = fileOf(item);
    if (file && !files.has(file.id)) files.set(file.id, file);
  };
  if (Array.isArray(metadata.attachments)) metadata.attachments.forEach(addFile);
  if (Array.isArray(message.attachments)) message.attachments.forEach(addFile);
  let text = '';
  if (typeof content === 'string') text = content;
  else if (Array.isArray(structured.parts) || Array.isArray(content)) {
    const parts = (Array.isArray(content) ? content : structured.parts) as unknown[];
    text = parts
      .map((part) => {
        if (typeof part === 'string') return part;
        const value = record(part);
        if (
          value.asset_pointer ||
          value.file_id ||
          value.type === 'file' ||
          value.content_type === 'image_asset_pointer'
        ) {
          addFile(part);
          return '';
        }
        if (typeof value.text === 'string') return value.text;
        return '[此内容类型暂不可阅读]';
      })
      .filter(Boolean)
      .join('\n\n');
  } else if (typeof structured.text === 'string') text = structured.text;
  else if (content !== null && content !== undefined) text = '[此内容类型暂不可阅读]';
  return { role, text, time: timestamp(message.create_time ?? message.created_at), files: [...files.values()] };
}

function nodesOf(source: Record<string, unknown>, issues: Set<string>): LibraryNode[] {
  const mapping = Object.entries(record(source.mapping));
  const fallback = Array.isArray(source.messages) ? source.messages : [];
  if (Math.max(mapping.length, fallback.length) > MAX_NODES) throw Error('单个会话的消息过多。');
  if (mapping.length === 0 && fallback.length === 0) throw Error('此记录缺少有效的消息。');

  const nodes = new Map<string, LibraryNode>();
  if (mapping.length) {
    const inferred = new Map<string, string | null>();
    for (const [id, raw] of mapping) {
      const children = record(raw).children;
      if (!Array.isArray(children)) continue;
      for (const child of children)
        if (typeof child === 'string')
          inferred.set(child, inferred.has(child) && inferred.get(child) !== id ? null : id);
    }
    for (const [id, raw] of mapping) {
      const node = record(raw);
      const declared = node.parent;
      const parent = declared === null ? null : nonempty(declared) || inferred.get(id) || null;
      if (declared === undefined && inferred.has(id) && inferred.get(id) === null)
        issues.add('部分节点的父节点存在冲突。');
      nodes.set(id, {
        id,
        parent,
        ...messageFields(record(node.message))
      });
    }
  } else {
    let previous: string | null = null;
    for (const [index, raw] of fallback.entries()) {
      const message = record(raw);
      const declared = nonempty(message.id);
      const id = declared && !nodes.has(declared) ? declared : 'local-message-' + index;
      const parent = message.parent_id === null ? null : nonempty(message.parent_id) || previous;
      if (nodes.has(id)) throw Error('扁平消息记录包含冲突的节点编号。');
      nodes.set(id, { id, parent, ...messageFields(message) });
      previous = id;
    }
    issues.add('来源仅提供扁平消息，分支覆盖未确认。');
  }

  const checked = new Set<string>();
  for (const start of nodes.values()) {
    if (checked.has(start.id)) continue;
    let node: LibraryNode | undefined = start;
    const chain = new Set<string>();
    while (node && !checked.has(node.id)) {
      chain.add(node.id);
      if (!node.parent) break;
      if (chain.has(node.parent)) {
        node.parent = null;
        issues.add('检测到循环分支，已保留可读部分。');
        break;
      }
      const parent: LibraryNode | undefined = nodes.get(node.parent);
      if (!parent) {
        node.parent = null;
        issues.add('部分分支缺少父消息。');
      }
      node = parent;
    }
    for (const id of chain) checked.add(id);
  }
  return [...nodes.values()];
}

export function normalize(raw: unknown): Conversation {
  const source = record(raw);
  const issues = new Set<string>();
  const nodes = nodesOf(source, issues);
  const parents = new Set(nodes.map((node) => node.parent));
  const leaves = nodes
    .filter((node) => !parents.has(node.id))
    .sort((a, b) => (a.time ?? 0) - (b.time ?? 0))
    .map((node) => node.id);

  const reportedCurrent = nonempty(source.current_node);
  const currentExists = nodes.some((node) => node.id === reportedCurrent);
  if (!currentExists) issues.add(reportedCurrent ? '来源中的当前分支不存在。' : '来源未标明当前分支。');
  if (currentExists && !leaves.includes(reportedCurrent)) leaves.push(reportedCurrent);
  const current = currentExists ? reportedCurrent : leaves.at(-1)!;
  const workspace = workspaceOf(raw);
  const remoteId = nonempty(source.conversation_id) || nonempty(source.id) || null;
  const id = sha(JSON.stringify([workspace, remoteId ?? sha(JSON.stringify(raw))]));

  return {
    id,
    remoteId,
    title: nonempty(source.title) || '未命名会话',
    workspace,
    updated: timestamp(source.update_time ?? source.updated_at),
    observed: Date.now(),
    nodes,
    current,
    leaves,
    issues: [...issues],
    tags: []
  };
}
