import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readdirSync, readFileSync, writeFileSync, unlinkSync, rmdirSync } from 'node:fs';
import { randomBytes } from 'node:crypto';
import path from 'node:path';
import os from 'node:os';
import { setImmediate as tick } from 'node:timers/promises';
import { Vault } from '../src/main/conversations/vault';
import { LibraryStore } from '../src/main/conversations/store';
import { unlock } from '../src/main/conversations/key';
import { validLibraryRequest } from '../src/main/conversations/client';
function fixture(id: string, workspace_id = 'team') {
  return {
    id,
    workspace_id,
    title: '本地测试绝密标题',
    current_node: 'b',
    update_time: 1700000000,
    mapping: {
      root: { parent: null, message: null },
      q: { parent: 'root', message: { author: { role: 'user' }, content: { parts: ['问'] } } },
      a: { parent: 'q', message: { author: { role: 'assistant' }, content: { parts: ['旧回答 api.parse()'] } } },
      b: {
        parent: 'q',
        message: {
          author: { role: 'assistant' },
          content: { parts: ['当前回答'] },
          metadata: { attachments: [{ id: 'file-one', name: '私有附件.txt', mime_type: 'text/plain' }] }
        }
      }
    }
  };
}
async function run(fn: (dir: string, key: Buffer) => Promise<void>) {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'library-tests-'));
  try {
    await fn(dir, randomBytes(32));
  } finally {
    for (const name of readdirSync(dir)) unlinkSync(path.join(dir, name));
    rmdirSync(dir);
  }
}
async function start(store: LibraryStore, file: string) {
  const { job } = await store.choose([file]);
  assert.ok(job);
  assert.ok(store.handle({ op: 'import', token: job.token, confirmed: false }).error);
  assert.equal(store.handle({ op: 'import', token: job.token, confirmed: true }).job?.stage, 'running');
}
async function finish(store: LibraryStore) {
  for (let n = 0; n < 200; n++) {
    await tick();
    const { job } = store.handle({ op: 'status' });
    if (job?.stage !== 'running') {
      assert.equal(job?.stage, 'done');
      return job;
    }
  }
  throw Error('Import did not settle');
}
test('protected local library, workspace isolation, branch search and idempotent reimport', () =>
  run(async (dir, key) => {
    const file = path.join(dir, 'private-export.json');
    writeFileSync(file, JSON.stringify([fixture('one'), fixture('one', 'second'), {}]));
    const db = new Vault(dir, Buffer.from(key));
    try {
      const store = new LibraryStore(db);
      const list = (text: string) => store.handle({ op: 'list', query: { workspace: 'team', text } });
      await start(store, file);
      const job = await finish(store);
      assert.equal(job.added, 2);
      assert.equal(job.failed, 1);
      assert.equal(job.missing, 2);
      assert.equal(list('').total, 1);
      const item = list('旧').items![0];
      assert.equal(item.match, 'a');
      assert.equal(list('API.parse()').total, 1);
      const scope = { workspace: 'team', id: item.id };
      const c = store.handle({ op: 'read', ...scope }).conversation!;
      assert.equal(c.leaves[item.branch!], 'a');
      assert.equal(c.current, 'b');
      assert.equal(c.nodes.find((n) => n.id === 'b')?.files[0].state, 'missing');
      assert.ok(store.handle({ op: 'read', ...scope, workspace: 'second' }).error);
      assert.ok(store.handle({ op: 'preview', ...scope, file: 'wrong' }).error);
      store.handle({ op: 'tags', ...scope, tags: ['保密标签'] });
      await start(store, file);
      assert.equal((await finish(store)).skipped, 2);
      assert.equal(list('保密标签').total, 1);
      writeFileSync(file, JSON.stringify([{ ...fixture('one'), title: 'stale', update_time: 100 }]));
      await start(store, file);
      assert.equal((await finish(store)).skipped, 1);
      assert.equal(list('stale').total, 0);
      assert.equal(store.handle({ op: 'report', ...scope }).job?.total, 3);
    } finally {
      db.close();
    }
    const bytes = readFileSync(path.join(dir, 'library.db'));
    for (const secret of ['本地测试绝密标题', '旧回答', '私有附件', '保密标签', 'private-export.json'])
      assert.equal(bytes.includes(Buffer.from(secret)), false);
    assert.throws(() => new Vault(dir, randomBytes(32)));
    const reopened = new Vault(dir, Buffer.from(key));
    try {
      assert.equal(
        new LibraryStore(reopened).handle({ op: 'list', query: { workspace: 'team', text: '保密标签' } }).total,
        1
      );
    } finally {
      reopened.close();
    }
  }));
test('pause, restart and resume from an atomic cursor without replaying committed rows', () =>
  run(async (dir, key) => {
    const file = path.join(dir, 'batch.json');
    writeFileSync(file, JSON.stringify(Array.from({ length: 12 }, (_, i) => fixture(String(i)))));
    let db = new Vault(dir, Buffer.from(key));
    try {
      let store = new LibraryStore(db);
      await start(store, file);
      await tick();
      const paused = store.handle({ op: 'pause' }).job!;
      assert.equal(paused.stage, 'paused');
      assert.ok(paused.added > 0 && paused.added < 12);
      await tick();
      db.close();
      db = new Vault(dir, Buffer.from(key));
      store = new LibraryStore(db);
      assert.equal(store.handle({ op: 'status' }).job?.token, '');
      await start(store, file);
      const done = await finish(store);
      assert.equal(done.added, 12);
      assert.equal(done.skipped, 0);
      assert.equal(store.handle({ op: 'list', query: { workspace: 'team', text: '' } }).total, 12);
      assert.throws(() =>
        db.atomic(() => {
          db.put('test', 'id', 'secret');
          throw Error('interrupted');
        })
      );
      assert.equal(db.get('test', 'id'), undefined);
    } finally {
      db.close();
    }
  }));
test('IPC refuses invalid input and a missing key never replaces an existing library', () =>
  run(async (dir) => {
    assert.equal(validLibraryRequest({ op: 'tags', id: 'bad', workspace: 'team', tags: [] }), false);
    assert.equal(validLibraryRequest({ op: 'list', query: { text: 'ok', workspace: 'team', offset: -1 } }), false);
    writeFileSync(path.join(dir, 'library.db'), 'synthetic');
    let sealCalled = false;
    await assert.rejects(
      unlock(path.dirname(dir), path.basename(dir), {
        seal: async () => {
          sealCalled = true;
          return Buffer.alloc(32);
        },
        unseal: async () => ''
      })
    );
    assert.equal(sealCalled, false);
  }));
