import { test, expect, _electron as electron, type ElectronApplication } from '@playwright/test';
import { createServer, type Server } from 'node:http';
import { mkdtempSync, rmSync, readFileSync, readdirSync, writeFileSync, existsSync } from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import { fileURLToPath } from 'node:url';
import { shellWindow } from './helpers/shell';
const desktop = path.resolve(fileURLToPath(new URL('..', import.meta.url)));
test('Desktop keeps native pages through close/reopen, account/tab switches and undo; cold restart restores encrypted draft, reading anchor and workspace without sending', async ({}, info) => {
  test.skip(!['darwin', 'win32'].includes(process.platform));
  test.setTimeout(90000);
  const root = mkdtempSync(path.join(os.tmpdir(), 'profiles-recovery-'));
  let app: ElectronApplication | undefined,
    server: Server | undefined,
    serverDraft = '',
    delayMessages = false;
  try {
    server = createServer((_q, r) => {
      r.writeHead(200, { 'Content-Type': 'text/html;charset=utf-8' });
      r.end(
        `<!doctype html><meta charset="utf-8"><title>Local recovery fixture</title><style>body{margin:0}main{height:700px;overflow:auto}article{height:120px}textarea{width:70%;height:70px}dialog{width:400px}</style><header style="-webkit-app-region:drag;app-region:drag"><button aria-label="Search" onclick="document.querySelector('dialog').showModal();document.querySelector('dialog input').focus()">搜索</button></header><main>${delayMessages ? '' : Array.from({ length: 40 }, (_, i) => '<article data-message-id="message-' + i + '">本地阅读段落 ' + i + '</article>').join('')}</main><textarea id="prompt-textarea">${serverDraft}</textarea><button id="send" onclick="window.sent++">Send fixture only</button><dialog><input aria-label="Search field"><button onclick="this.closest('dialog').close()">关闭搜索</button></dialog><script>${delayMessages ? 'setTimeout(()=>{document.querySelector("main").innerHTML=' + JSON.stringify(Array.from({ length: 40 }, (_, i) => '<article data-message-id="message-' + i + '">本地阅读段落 ' + i + '</article>').join('')) + ';},1100);' : ''}window.instance=crypto.randomUUID();window.sent=0;window.beats=0;setInterval(()=>window.beats++,100);</script>`
      );
    });
    await new Promise<void>((r) => server!.listen(0, '127.0.0.1', r));
    const a = server.address();
    if (!a || typeof a === 'string') throw Error('no fixture');
    const origin = 'http://127.0.0.1:' + a.port;
    const launch = async () => {
      app = await electron.launch({
        args: [desktop],
        env: {
          ...process.env,
          PROFILES_E2E: '1',
          PROFILES_TEST_DATA: path.join(root, 'data'),
          PROFILES_FIXTURE_ORIGIN: origin
        }
      });
      return shellWindow(app);
    };
    const quit = async () => {
      const closing = app!.waitForEvent('close');
      await app!.evaluate(({ app }) => {
        app.quit();
      });
      await closing;
      app = undefined;
    };
    let shell = await launch();
    const state = () => shell.evaluate(() => window.profiles.snapshot());
    const contents = async () => {
      const s = await state();
      return s.profiles.find((p) => p.id === s.activeProfileId)!.activeTabId;
    };
    const visible = async <T = any>(code: string, requireVisible = false): Promise<T> =>
      app!.evaluate(
        ({ BrowserWindow }, { code, requireVisible }) => {
          const w = BrowserWindow.getAllWindows().find((w) => w.webContents.getURL() === 'app://shell/index.html')!;
          const views = w.contentView.children as Electron.WebContentsView[];
          const c = (views.find((v) => v.getVisible()) ?? (requireVisible ? undefined : views[0]))?.webContents;
          if (!c) return;
          return c.executeJavaScript(code);
        },
        { code, requireVisible }
      );
    const ready = async () => {
      await expect
        .poll(() =>
          app!.evaluate(
            ({ BrowserWindow }) =>
              (
                BrowserWindow.getAllWindows().find((w) => w.webContents.getURL() === 'app://shell/index.html')!
                  .contentView.children as Electron.WebContentsView[]
              ).filter((v) => v.webContents.getURL().startsWith('http:')).length
          )
        )
        .toBeGreaterThan(0);
      await expect.poll(() => visible('window.instance')).toBeTruthy();
    };
    await ready();
    await expect
      .poll(() => visible('getComputedStyle(document.querySelector("header")).getPropertyValue("-webkit-app-region")'))
      .toBe('no-drag');
    expect(
      await shell.locator('.drag-space').evaluate((e) => getComputedStyle(e).getPropertyValue('-webkit-app-region'))
    ).toBe('drag');
    const firstTab = await contents(),
      profile = (await state()).activeProfileId,
      instance = await visible('window.instance');
    const draft = '本地恢复草稿 alpha5 — do not send';
    await visible(
      'document.querySelector("textarea").value=' +
        JSON.stringify(draft) +
        ';document.querySelector("main").scrollTop=1234'
    );
    await shell.evaluate(() => window.profiles.command({ type: 'tab:new' }));
    await ready();
    await shell.evaluate((id) => window.profiles.command({ type: 'tab:activate', id }), firstTab);
    expect(await visible('window.instance')).toBe(instance);
    expect(await visible('document.querySelector("textarea").value')).toBe(draft);
    if (process.platform === 'darwin') {
      const windowId = await app!.evaluate(
        ({ BrowserWindow }) =>
          BrowserWindow.getAllWindows().find((w) => w.webContents.getURL() === 'app://shell/index.html')!.id
      );
      await app!.evaluate(({ BrowserWindow }) =>
        BrowserWindow.getAllWindows()
          .find((w) => w.webContents.getURL() === 'app://shell/index.html')!
          .close()
      );
      expect(
        await app!.evaluate(({ BrowserWindow }) =>
          BrowserWindow.getAllWindows()
            .find((w) => w.webContents.getURL() === 'app://shell/index.html')!
            .isVisible()
        )
      ).toBe(false);
      await app!.evaluate(({ app }) => {
        app.emit('activate');
      });
      expect(
        await app!.evaluate(
          ({ BrowserWindow }) =>
            BrowserWindow.getAllWindows().find((w) => w.webContents.getURL() === 'app://shell/index.html')!.id
        )
      ).toBe(windowId);
      expect(await visible('window.instance')).toBe(instance);
    }
    await shell.evaluate(() => document.querySelector<HTMLButtonElement>('.current-account')!.focus());
    await app!.evaluate(({ Menu }) => {
      const menu = Menu.getApplicationMenu()!.getMenuItemById('chat-search')!;
      menu.click();
    });
    await expect
      .poll(() =>
        visible(
          'document.querySelector("dialog").open&&document.activeElement===document.querySelector("dialog input")'
        )
      )
      .toBe(true);
    await visible('document.querySelector("dialog").close()');
    await visible(
      `document.querySelector('button[aria-label="Search"]').style.display='none';document.addEventListener('keydown',e=>{if((e.metaKey||e.ctrlKey)&&e.key.toLowerCase()==='k'){e.preventDefault();document.querySelector('dialog').showModal();document.querySelector('dialog input').focus();}});`
    );
    await shell.evaluate(() => document.querySelector<HTMLButtonElement>('.current-account')!.focus());
    await app!.evaluate(({ Menu }) => {
      Menu.getApplicationMenu()!.getMenuItemById('chat-search')!.click();
    });
    await expect.poll(() => visible('document.querySelector("dialog").open')).toBe(true);
    await visible('document.querySelector("dialog").close()');
    await shell.evaluate((id) => window.profiles.command({ type: 'tab:pin', id }), firstTab);
    await shell.evaluate((id) => window.profiles.command({ type: 'tab:close', id }), firstTab);
    await shell.evaluate(() => window.profiles.command({ type: 'tab:restore' }));
    expect(await contents()).toBe(firstTab);
    expect(await visible('window.instance')).toBe(instance);
    expect((await state()).tabs.find((t) => t.id === firstTab)?.pinned).toBe(true);
    await shell.getByRole('button', { name: '资产中心', exact: true }).click();
    await shell.locator('#wb-asset-search').fill('账号 A 的筛选');
    await shell.locator('[data-view="list"]').click();
    const sample = path.join(root, '恢复预览.md');
    writeFileSync(sample, '# 本地预览恢复\n\n只用于恢复验收。');
    await shell.evaluate(() => {
      const input = document.createElement('input');
      input.type = 'file';
      input.id = 'recovery-import';
      document.body.append(input);
      input.addEventListener('change', () => {
        (window as any).importTask = window.profiles
          .snapshot()
          .then((s) => window.profiles.workbench.importDropped(s.activeProfileId, [...input.files!]));
      });
    });
    await shell.locator('#recovery-import').setInputFiles(sample);
    await shell.evaluate(() => (window as any).importTask);
    await shell.locator('#wb-asset-search').fill('恢复预览');
    await expect(shell.locator('#wb-asset-grid [data-asset]')).toHaveCount(1);
    await shell.locator('#wb-asset-grid [data-asset]').click();
    await shell.locator('#wb-asset-detail [data-action="preview"]').first().click();
    await expect(
      shell.frameLocator('#wb-viewer iframe').getByRole('heading', { name: '本地预览恢复', exact: true })
    ).toBeVisible();
    await shell.evaluate(() =>
      window.profiles.command({ type: 'profile:add', name: 'Recovery B', email: '', color: '#5275a0' })
    );
    await ready();
    const otherProfile = (await state()).activeProfileId;
    await shell.getByRole('button', { name: '资产中心', exact: true }).click();
    await expect(shell.locator('#wb-asset-search')).toHaveValue('');
    await shell.locator('#wb-asset-search').fill('B only');
    await shell.evaluate((id) => window.profiles.command({ type: 'profile:activate', id }), profile);
    await expect(shell.locator('#wb-asset-search')).toHaveValue('恢复预览');
    await expect(
      shell.frameLocator('#wb-viewer iframe').getByRole('heading', { name: '本地预览恢复', exact: true })
    ).toBeVisible();
    await shell.screenshot({ path: info.outputPath(process.platform + '-restored-workspace.png') });
    await quit();
    const files: string[] = [];
    const walk = (dir: string) => {
      for (const e of readdirSync(dir, { withFileTypes: true })) {
        const f = path.join(dir, e.name);
        if (e.isDirectory()) walk(f);
        else if (e.name.endsWith('.bin')) files.push(f);
      }
    };
    walk(path.join(root, 'data', 'recovery'));
    expect(files.length).toBeGreaterThan(0);
    expect(files.every((f) => !readFileSync(f).includes(Buffer.from(draft)))).toBe(true);
    delayMessages = true;
    shell = await launch();
    await expect(shell.locator('#wb-asset-search')).toHaveValue('恢复预览');
    await expect(
      shell.frameLocator('#wb-viewer iframe').getByRole('heading', { name: '本地预览恢复', exact: true })
    ).toBeVisible();
    await shell.locator('#wb-modal-root [data-action="close-modal"]').click();
    await shell.locator('#wb-workbench [data-action="chat"]').click();
    await ready();
    await expect.poll(() => visible('document.querySelector("textarea").value')).toBe(draft);
    expect(await visible('window.instance')).not.toBe(instance);
    expect(await visible('document.querySelector("main").scrollTop')).toBe(1234);
    expect(await visible('window.sent')).toBe(0);
    await quit();
    delayMessages = false;
    serverDraft = '网页已有草稿，必须保留';
    shell = await launch();
    await ready();
    await expect.poll(() => visible('document.querySelector("textarea").value')).toBe(serverDraft);
    const localDraft = await app!.evaluate(async ({ Menu, dialog }) => {
      const old = dialog.showMessageBox;
      let result = '';
      dialog.showMessageBox = (async (_window: any, options: any) => {
        result = options.detail;
        return { response: 0, checkboxChecked: false };
      }) as typeof dialog.showMessageBox;
      try {
        Menu.getApplicationMenu()!.getMenuItemById('recovery-draft')!.click();
        await new Promise((r) => setImmediate(r));
      } finally {
        dialog.showMessageBox = old;
      }
      return result;
    });
    expect(localDraft).toBe(draft);
    expect(await visible('window.sent')).toBe(0);
    await shell.getByRole('button', { name: '资产中心', exact: true }).click();
    const oldView = (await state()).profiles.find((p) => p.id === profile)!.workspace!.workbench!;
    await app!.evaluate(({ dialog }) => {
      dialog.showMessageBox = (async () => ({ response: 1, checkboxChecked: false })) as typeof dialog.showMessageBox;
    });
    await shell.evaluate((id) => window.profiles.command({ type: 'profile:clear', id }), profile);
    await ready();
    await shell.evaluate(
      ({ id, view }) => window.profiles.saveWorkbench(id, { ...view, query: 'stale view must not return' }, 0),
      { id: profile, view: oldView }
    );
    expect((await state()).profiles.find((p) => p.id === profile)?.recoveryEpoch).toBe(1);
    expect((await state()).profiles.find((p) => p.id === profile)?.workspace?.workbench).toBeUndefined();
    expect(existsSync(path.join(root, 'data', 'recovery', profile, firstTab + '.bin'))).toBe(false);
    await shell.evaluate((id) => window.profiles.command({ type: 'profile:activate', id }), otherProfile);
    await ready();
    expect(await visible('window.sent')).toBe(0);
    // This restart intentionally creates fresh pages; account B's saved state survives clearing A.
    expect((await state()).profiles.some((p) => p.id === otherProfile)).toBe(true);
    await expect(shell.locator('#wb-asset-search')).toHaveValue('B only');
    const otherTab = (await state()).profiles.find((p) => p.id === otherProfile)!.activeTabId;
    expect(existsSync(path.join(root, 'data', 'recovery', otherProfile, otherTab + '.bin'))).toBe(true);
    await shell.evaluate(() => window.profiles.command({ type: 'panel' }));
    await expect.poll(() => visible('window.instance', true)).toBeTruthy();
    const authInstance = await visible('window.instance', true);
    await visible(
      `const password=document.createElement('input');password.type='password';password.value='LOCAL-FIXTURE-CREDENTIAL';document.body.append(password);password.focus();`,
      true
    );
    const authBefore = await visible(
      `({instance:window.instance,url:location.href,passwords:[...document.querySelectorAll('input[type="password"]')].map(e=>({rects:e.getClientRects().length,display:getComputedStyle(e).display}))})`,
      true
    );
    expect(authBefore.instance).toBe(authInstance);
    expect(authBefore.passwords[0]?.rects).toBeGreaterThan(0);
    expect((await state()).offline).toBeUndefined();
    writeFileSync(
      info.outputPath('auth-before-close.json'),
      JSON.stringify({ state: await state(), page: authBefore })
    );
    const closed = await shell.evaluate((id) => window.profiles.command({ type: 'tab:close', id }), otherTab);
    writeFileSync(info.outputPath('auth-close-reply.json'), JSON.stringify({ reply: closed, state: await state() }));
    expect(closed.ok).toBe(true);
    const restored = await shell.evaluate(() => window.profiles.command({ type: 'tab:restore' }));
    writeFileSync(
      info.outputPath('auth-restore-reply.json'),
      JSON.stringify({ reply: restored, state: await state() })
    );
    expect(restored.ok).toBe(true);
    await expect
      .poll(async () => {
        const page = await visible<{ instance?: string; hasPassword: boolean }>(
          '({instance:window.instance,hasPassword:!!document.querySelector("input[type=password]")})',
          true
        );
        return Boolean(page?.instance && page.instance !== authInstance && !page.hasPassword);
      })
      .toBe(true);
    await quit();
  } finally {
    await app?.close().catch(() => {});
    if (server) {
      server.closeAllConnections();
      await new Promise<void>((r) => server!.close(() => r()));
    }
    rmSync(root, { recursive: true, force: true });
  }
});
