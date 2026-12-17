import assert from 'node:assert/strict';
import { mkdtemp, readdir, rmdir, unlink, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { crc32 } from 'node:zlib';
import { inspectFiles, normalize, workspaceOf } from '../src/main/conversations/importer';

function fixture() {
  return {
    id: 'fixture-c',
    title: '计划回顾',
    workspace_id: 'fixture-space',
    update_time: 1770000000,
    current_node: 'b',
    mapping: {
      root: { parent: null, children: ['question'], message: null },
      question: { message: { author: { role: 'user' }, content: { parts: ['计划'] } } },
      a: {
        parent: 'question',
        message: {
          author: { role: 'assistant' },
          content: { parts: ['旧回答', { content_type: 'future-content' }] }
        }
      },
      b: {
        parent: 'question',
        message: {
          author: { role: 'assistant' },
          create_time: 1770000000.25,
          content: { parts: ['新回答'] },
          metadata: {
            attachments: [
              { id: 'file-fixture', name: 'plan.txt', mime_type: 'text/plain', size: 4 },
              { url: 'https://example.invalid/image.jpg', filename: 'outside.jpg' }
            ]
          }
        }
      }
    }
  };
}

async function temp(run: (dir: string) => Promise<void>) {
  const folder = await mkdtemp(path.join(os.tmpdir(), 'library-import-fixture-'));
  try {
    await run(folder);
  } finally {
    for (const name of await readdir(folder)) await unlink(path.join(folder, name));
    await rmdir(folder);
  }
}

function zip(entries: Array<[name: string, bytes: string]>) {
  // Construct tiny ZIPs with stored entries so the tests require no real exports or OS tool.
  const records: Buffer[] = [];
  const index: Buffer[] = [];
  let offset = 0;
  for (const [name, bytes] of entries) {
    const filename = Buffer.from(name);
    const data = Buffer.from(bytes);
    const crc = crc32(data);
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50);
    local.writeUInt16LE(20, 4);
    local.writeUInt16LE(0x0800, 6);
    local.writeUInt32LE(crc, 14);
    local.writeUInt32LE(data.length, 18);
    local.writeUInt32LE(data.length, 22);
    local.writeUInt16LE(filename.length, 26);
    records.push(local, filename, data);

    const central = Buffer.alloc(46);
    central.writeUInt32LE(0x02014b50);
    central.writeUInt16LE(20, 4);
    central.writeUInt16LE(20, 6);
    central.writeUInt16LE(0x0800, 8);
    central.writeUInt32LE(crc, 16);
    central.writeUInt32LE(data.length, 20);
    central.writeUInt32LE(data.length, 24);
    central.writeUInt16LE(filename.length, 28);
    central.writeUInt32LE(offset, 42);
    index.push(central, filename);
    offset += local.length + filename.length + data.length;
  }
  const directory = Buffer.concat(index);
  const end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50);
  end.writeUInt16LE(entries.length, 8);
  end.writeUInt16LE(entries.length, 10);
  end.writeUInt32LE(directory.length, 12);
  end.writeUInt32LE(offset, 16);
  return Buffer.concat([...records, directory, end]);
}

test('mapping import preserves separate branches, infers the empty root edge, and preserves time precision', () => {
  const input = fixture();
  const { current, leaves, nodes, updated, id, issues } = normalize(input);
  assert.equal(current, 'b');
  assert.deepEqual(leaves, ['a', 'b']);
  assert.equal(nodes.find((node) => node.id === 'question')?.parent, 'root');
  assert.equal(nodes.find((node) => node.id === 'b')?.parent, 'question');
  assert.equal(nodes.find((node) => node.id === 'b')?.time, 1770000000250);
  assert.match(nodes.find((node) => node.id === 'a')?.text ?? '', /暂不可阅读/);
  assert.equal(updated, 1770000000000);
  assert.deepEqual(issues, []);
  assert.equal(normalize({ ...input, title: '修改标题' }).id, id);
  assert.notEqual(normalize({ ...input, workspace_id: 'other-space' }).id, id);
  assert.equal(workspaceOf({ title: '未知归属' }), 'unknown');
});

test('cycles and dangling parent links retain a reachable branch with errors', () => {
  const result = normalize({
    current_node: 'missing',
    mapping: {
      a: { parent: 'b' },
      b: { parent: 'a' },
      c: { parent: 'missing' }
    }
  });
  assert.equal(result.issues.length, 3);
  assert.equal(result.leaves.length, 2);
  for (const leaf of result.leaves) {
    const checked = new Set<string>();
    let at: string | null = leaf;
    while (at) {
      assert.ok(!checked.has(at));
      checked.add(at);
      at = result.nodes.find((node) => node.id === at)?.parent ?? null;
    }
  }
});

test('JSON shards can be inspected out of order, with format and gap checks and a full-source digest', async () => {
  await temp(async (dir) => {
    const one = path.join(dir, 'conversations-000.json');
    const two = path.join(dir, 'conversations-001.json');
    const bad = path.join(dir, 'conversations-003.json');
    const json = JSON.stringify([fixture()]);
    await writeFile(one, json);
    await writeFile(two, JSON.stringify([{ ...fixture(), id: 'fixture-other' }]));
    await writeFile(bad, json);

    const batch = await inspectFiles([two, one]);
    assert.equal(batch.parts, 2);
    assert.equal(batch.rows.length, 2);
    assert.deepEqual(batch.workspaces, ['fixture-space']);
    assert.equal(batch.digest, (await inspectFiles([one, two])).digest);
    await assert.rejects(inspectFiles([one, bad]), /分片缺失/);

    await writeFile(one, json + '\n');
    assert.notEqual((await inspectFiles([one, two])).digest, batch.digest);
    await writeFile(one, 'broken');
    await assert.rejects(inspectFiles([one]), /无法解析/);
  });
});

test('only uniquely referenced archive attachments are read, and external files are never resolved', async () => {
  await temp(async (dir) => {
    const source = path.join(dir, 'sample.zip');
    const payload: [string, string] = ['conversations.json', JSON.stringify([fixture()])];
    await writeFile(source, zip([payload, ['file-fixture-plan.txt', 'plan']]));
    const batch = await inspectFiles([source]);
    const files = normalize(batch.rows[0]).nodes.find((node) => node.id === 'b')?.files ?? [];
    assert.equal(files.length, 2);
    assert.equal(files[0].name, 'plan.txt');
    assert.equal(files[1].state, 'reference-only');
    assert.equal((await batch.attachment(files[0]))?.toString(), 'plan');
    assert.equal(await batch.attachment(files[1]), undefined);

    await writeFile(source, zip([payload, ['a/file-fixture-plan.txt', 'plan'], ['b/file-fixture-copy.txt', 'copy']]));
    await assert.rejects(batch.attachment(files[0]), /源文件已改变/);
    assert.equal(await (await inspectFiles([source])).attachment(files[0]), undefined);
  });
});

test('unsupported archive names and corrupt conversation payloads give bounded import errors', async () => {
  await temp(async (dir) => {
    const source = path.join(dir, 'invalid.zip');
    const payload: [string, string] = ['conversations.json', JSON.stringify([fixture()])];
    await writeFile(source, zip([payload, ['CON.txt', 'fixture']]));
    await assert.rejects(inspectFiles([source]), /不安全/);

    const damaged = zip([payload]);
    damaged[30 + Buffer.byteLength(payload[0]) + 5] ^= 1;
    await writeFile(source, damaged);
    await assert.rejects(inspectFiles([source]), /校验失败/);
  });
});
