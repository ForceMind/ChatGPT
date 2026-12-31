import { test, expect, _electron as electron, type ElectronApplication } from '@playwright/test';
import { createServer } from 'node:http';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { shellWindow } from './helpers/shell';
test('Desktop library imports, selects a branch, searches and survives a restart', async () => {
  test.skip(!['win32', 'darwin'].includes(process.platform));
  const root = mkdtempSync(path.join(tmpdir(), 'library-windows-fixture-'));
  const source = path.join(root, 'conversations.json');
  const server = createServer((_req, res) => res.end('<title>Local fixture</title><textarea></textarea>'));
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  const address = server.address();
  if (!address || typeof address === 'string') throw Error('missing fixture origin');
  const origin = 'http://127.0.0.1:' + address.port;
  const answer = (text: string) => ({
    parent: 'prompt',
    message: { author: { role: 'assistant' }, content: { parts: [text] } }
  });
  writeFileSync(
    source,
    JSON.stringify([
      {
        id: 'test-conversation',
        title: '离线阅读测试',
        current_node: 'right',
        mapping: {
          prompt: { parent: null, message: { author: { role: 'user' }, content: { parts: ['测试问题'] } } },
          left: answer('左侧内容'),
          right: answer('右侧内容')
        }
      }
    ])
  );
  let app: ElectronApplication | undefined;
  async function launch() {
    app = await electron.launch({
      args: [path.resolve(fileURLToPath(new URL('..', import.meta.url)))],
      env: {
        ...process.env,
        PROFILES_E2E: '1',
        PROFILES_TEST_DATA: path.join(root, 'data'),
        PROFILES_FIXTURE_ORIGIN: origin
      }
    });
    const page = await shellWindow(app, { width: 1250, height: 820 });
    await page.getByRole('button', { name: '会话库', exact: true }).click();
    return page;
  }
  try {
    let page = await launch();
    await app!.evaluate(({ dialog }, file) => {
      dialog.showOpenDialog = async () => ({ canceled: false, filePaths: [file] });
    }, source);
    await page.locator('.cv-sidebar').getByRole('button', { name: '导入记录' }).click();
    await expect(page.getByRole('button', { name: '如何导出' })).toHaveAttribute('aria-pressed', 'true');
    await page.getByRole('button', { name: '前往 ChatGPT' }).click();
    await expect(page.locator('.conversation-library')).toHaveCount(0);
    await page.getByRole('button', { name: '会话库', exact: true }).click();
    await page.locator('.cv-sidebar').getByRole('button', { name: '导入记录' }).click();
    await page.getByRole('button', { name: '已有导出包' }).click();
    await expect(page.getByRole('dialog')).toContainText('选择官方导出包');
    await page.getByRole('button', { name: '选择本地文件' }).click();
    await expect(page.getByRole('dialog')).toContainText('核对导入范围');
    await page.getByRole('button', { name: '确认导入' }).click();
    await expect(page.getByRole('dialog')).toContainText('导入报告');
    await page.getByRole('button', { name: '进入会话库' }).click();
    await page.locator('.cv-list-item').first().click();
    await expect(page.locator('.cv-messages')).toContainText('右侧内容');
    await page.getByRole('button', { name: '上一分支' }).click();
    await expect(page.locator('.cv-messages')).toContainText('左侧内容');
    await expect(page.locator('.cv-messages')).not.toContainText('右侧内容');
    await app!.close();
    page = await launch();
    const search = page.getByLabel('搜索标题和消息');
    // The library chunk is loaded on demand after the panel IPC round trip.
    await expect(search).toBeVisible();
    await page.keyboard.press(process.platform === 'darwin' ? 'Meta+k' : 'Control+k');
    await expect(search).toBeFocused();
    await search.fill('左侧');
    await page.locator('.cv-list-item').filter({ hasText: '左侧内容' }).click();
    await expect(page.locator('.cv-messages')).toContainText('左侧内容');
    await page.getByRole('button', { name: '关闭会话库' }).click();
    await expect(page.locator('.conversation-library')).toHaveCount(0);
  } finally {
    await app?.close();
    server.close();
    rmSync(root, { recursive: true, force: true, maxRetries: 4, retryDelay: 250 });
  }
});
