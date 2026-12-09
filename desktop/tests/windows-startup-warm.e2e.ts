import { test, expect, _electron as electron, type ElectronApplication } from '@playwright/test';
import { randomUUID } from 'node:crypto';
import { createServer, type ServerResponse } from 'node:http';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { setTimeout as wait } from 'node:timers/promises';
import { initialState, makeTab, StateStore } from '../src/main/state';
import { shellWindow } from './helpers/shell';

const desktop = path.resolve(fileURLToPath(new URL('..', import.meta.url)));
const page =
  '<!doctype html><meta charset="utf-8"><textarea id="prompt-textarea"></textarea>' +
  '<script>window.instance=crypto.randomUUID()</script>';

test('Windows cold start bounds history loading and keeps opened pages live', async ({}, info) => {
  test.skip(process.platform !== 'win32');
  const root = mkdtempSync(path.join(tmpdir(), 'studio-windows-startup-'));
  let app: ElectronApplication | undefined;
  let pauseActive = false;
  let pausedResponse: ServerResponse | undefined;
  const requests = new Map<string, number>();
  const server = createServer((request, response) => {
    response.setHeader('Content-Type', 'text/html;charset=utf-8');
    response.setHeader('Cache-Control', 'no-store');
    if (request.url?.startsWith('/fixture/')) requests.set(request.url, performance.now());
    if (pauseActive && request.url === '/fixture/0/0') {
      pausedResponse = response;
      return;
    }
    response.end(page);
  });
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  const address = server.address();
  if (!address || typeof address === 'string') throw Error('No synthetic fixture address');
  const origin = 'http://127.0.0.1:' + address.port;
  const data = path.join(root, 'data');
  const state = initialState(origin);
  const groups = [6, 5, 5, 5].map((count, index) => {
    const id = index === 0 ? state.activeProfileId : randomUUID();
    const tabs = Array.from({ length: count }, (_, tab) => ({
      ...makeTab(id, origin + '/fixture/' + index + '/' + tab),
      loaded: true
    }));
    return { profile: { ...state.profiles[0], id, name: 'Fixture ' + index, activeTabId: tabs[0].id }, tabs };
  });
  new StateStore(data, origin).commit((saved) => {
    Object.assign(saved, state, {
      profiles: groups.map(({ profile }) => profile),
      tabs: groups.flatMap(({ tabs }) => tabs)
    });
  });
  const launch = async () => {
    app = await electron.launch({
      args: [desktop],
      env: { ...process.env, PROFILES_E2E: '1', PROFILES_TEST_DATA: data, PROFILES_FIXTURE_ORIGIN: origin }
    });
    return shellWindow(app);
  };
  const quit = async () => {
    const closed = app!.waitForEvent('close');
    await app!.evaluate(({ app }) => app.quit());
    await closed;
    app = undefined;
  };
  const active = (code: string) =>
    app!.evaluate(({ BrowserWindow }, code) => {
      const window = BrowserWindow.getAllWindows().find(
        (win) => win.webContents.getURL() === 'app://shell/index.html'
      )!;
      const view = (window.contentView.children as Electron.WebContentsView[]).find((item) => item.getVisible());
      if (!view || !view.webContents.getURL().startsWith('http://127.0.0.1:')) return undefined;
      return view.webContents.mainFrame.executeJavaScript(code);
    }, code);
  const metric = () =>
    app!.evaluate(({ app, BrowserWindow }) => {
      const window = BrowserWindow.getAllWindows().find(
        (win) => win.webContents.getURL() === 'app://shell/index.html'
      )!;
      const processes = app.getAppMetrics();
      return {
        views: window.contentView.children.length,
        processes: processes.length,
        workingSetMiB: Math.round(processes.reduce((sum, process) => sum + process.memory.workingSetSize, 0) / 1024)
      };
    });

  try {
    const start = performance.now();
    let shell = await launch();
    await expect.poll(() => active('!!document.querySelector("#prompt-textarea")')).toBe(true);
    const firstUsableMs = Math.round(performance.now() - start);
    await expect.poll(() => requests.size).toBe(3);
    const samples = [];
    do {
      samples.push(await metric());
      await wait(350);
    } while (performance.now() - start < 16000);
    expect([...requests.keys()].sort()).toEqual(['/fixture/0/0', '/fixture/0/1', '/fixture/0/2']);
    expect(requests.get('/fixture/0/1')! - requests.get('/fixture/0/0')!).toBeGreaterThanOrEqual(1950);
    expect(requests.get('/fixture/0/2')! - requests.get('/fixture/0/1')!).toBeGreaterThanOrEqual(275);
    const peakViews = Math.max(...samples.map((sample) => sample.views));
    expect(peakViews).toBe(3);
    await info.attach('synthetic-startup-metrics', {
      contentType: 'application/json',
      body: JSON.stringify({
        accounts: 4,
        historicalTabs: 21,
        firstUsableMs,
        peakViews,
        peakProcesses: Math.max(...samples.map((sample) => sample.processes)),
        peakWorkingSetMiB: Math.max(...samples.map((sample) => sample.workingSetMiB))
      })
    });

    const originalInstance = await active('window.instance');
    await active('document.querySelector("textarea").value = "Local fixture draft"');
    await shell.evaluate((id) => window.profiles.command({ type: 'profile:activate', id }), groups[1].profile.id);
    await expect.poll(() => active('location.pathname')).toBe('/fixture/1/0');
    expect(requests.has('/fixture/1/1')).toBe(false);
    await shell.evaluate((id) => window.profiles.command({ type: 'profile:activate', id }), groups[0].profile.id);
    await expect.poll(() => active('window.instance')).toBe(originalInstance);
    expect(await active('document.querySelector("textarea").value')).toBe('Local fixture draft');

    await quit();
    requests.clear();
    pauseActive = true;
    shell = await launch();
    await expect.poll(() => Boolean(pausedResponse)).toBe(true);
    await shell.evaluate((id) => window.profiles.command({ type: 'profile:activate', id }), groups[1].profile.id);
    await expect.poll(() => active('location.pathname')).toBe('/fixture/1/0');
    pausedResponse!.end(page);
    await wait(2650);
    expect([...requests.keys()].sort()).toEqual(['/fixture/0/0', '/fixture/1/0']);
  } finally {
    pausedResponse?.end();
    await app?.close().catch(() => {});
    server.closeAllConnections();
    await new Promise<void>((resolve) => server.close(() => resolve()));
    rmSync(root, { recursive: true, force: true });
  }
});
