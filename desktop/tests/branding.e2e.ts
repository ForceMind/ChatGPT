import { test, expect, _electron as electron, type ElectronApplication } from '@playwright/test';
import { createServer } from 'node:http';
import { mkdtempSync, rmSync, readFileSync, writeFileSync, realpathSync } from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import { fileURLToPath } from 'node:url';
import { shellWindow } from './helpers/shell';
import { validManifest, versionParts } from '../src/shared/updates';
const desktop = path.resolve(fileURLToPath(new URL('..', import.meta.url)));

test('Studio display name preserves legacy internal identity and isolated storage', async ({}, info) => {
  test.skip(!['darwin', 'win32'].includes(process.platform));
  const root = mkdtempSync(path.join(os.tmpdir(), 'studio-brand-'));
  let app: ElectronApplication | undefined;
  const server = createServer((_q, r) =>
    r.end('<title>Local branding fixture</title><textarea id="prompt-textarea"></textarea>')
  );
  await new Promise<void>((r) => server.listen(0, '127.0.0.1', r));
  const address = server.address();
  if (!address || typeof address === 'string') throw Error('fixture');
  try {
    app = await electron.launch({
      args: [desktop],
      env: {
        ...process.env,
        PROFILES_E2E: '1',
        PROFILES_TEST_DATA: path.join(root, 'data'),
        PROFILES_FIXTURE_ORIGIN: 'http://127.0.0.1:' + address.port
      }
    });
    await shellWindow(app);
    await expect
      .poll(() =>
        app!.evaluate(({ BrowserWindow }) =>
          BrowserWindow.getAllWindows()
            .find((w) => w.webContents.getURL() === 'app://shell/index.html')
            ?.getTitle()
        )
      )
      .toMatch(/ — ChatGPT Studio$/);
    const state = await app.evaluate(({ app, Menu }) => ({
      internalName: app.getName(),
      userData: app.getPath('userData'),
      menu: Menu.getApplicationMenu()?.items[0].label
    }));
    expect(state.internalName).toBe('ChatGPT Profiles');
    expect(state.menu).toBe('ChatGPT Studio');
    expect(realpathSync(state.userData)).toBe(realpathSync(path.join(root, 'data')));
    writeFileSync(
      info.outputPath('branding.json'),
      JSON.stringify({ displayName: state.menu, internalName: state.internalName, isolatedStorage: true })
    );
  } finally {
    await app?.close().catch(() => {});
    server.closeAllConnections();
    await new Promise<void>((r) => server.close(() => r()));
    rmSync(root, { recursive: true, force: true });
  }
});

test('Studio website renders canonical pages and preserves legacy update feeds', async ({}, info) => {
  test.skip(process.platform !== 'darwin');
  const root = mkdtempSync(path.join(os.tmpdir(), 'studio-website-')),
    site = path.resolve(desktop, '../site');
  let app: ElectronApplication | undefined;
  const server = createServer((q, r) => {
    const name = new URL(q.url || '/', 'http://localhost').pathname;
    const file = path.resolve(site, '.' + (name === '/' ? '/index.html' : name));
    if (!file.startsWith(site + path.sep)) {
      r.writeHead(403);
      r.end();
      return;
    }
    try {
      r.setHeader(
        'Content-Type',
        (
          {
            '.html': 'text/html;charset=utf-8',
            '.js': 'text/javascript',
            '.css': 'text/css',
            '.svg': 'image/svg+xml',
            '.png': 'image/png',
            '.json': 'application/json',
            '.txt': 'text/plain;charset=utf-8'
          } as Record<string, string>
        )[path.extname(file)] || 'application/octet-stream'
      );
      r.end(readFileSync(file));
    } catch {
      r.writeHead(404);
      r.end();
    }
  });
  await new Promise<void>((r) => server.listen(0, '127.0.0.1', r));
  const address = server.address();
  if (!address || typeof address === 'string') throw Error('fixture');
  const publicOrigin = process.env.STUDIO_VERIFY_ORIGIN;
  if (
    publicOrigin &&
    ![
      'https://chatgpt-studio.pages.dev',
      'https://chatgpt.xincreates.com',
      'https://chatgpt-profiles.pages.dev'
    ].includes(publicOrigin)
  )
    throw Error('Unexpected website verification origin');
  const origin = publicOrigin || 'http://127.0.0.1:' + address.port,
    entry = path.join(root, 'main.cjs');
  const feed = JSON.parse(readFileSync(path.join(site, 'updates/macos.json'), 'utf8'));
  expect(validManifest(feed)).toBe(true);
  const versionFor = (platform: string) =>
    readFileSync(path.join(site, 'index.html'), 'utf8').match(
      new RegExp('<article\\b[^>]*data-os="' + platform + '"[^>]*>[\\s\\S]*?<span class="version">v([^<]+)<\\/span>')
    )?.[1];
  const platformVersions = {
    macos: versionFor('macos'),
    windows: versionFor('windows'),
    android: versionFor('android')
  };
  for (const version of [platformVersions.macos, platformVersions.windows]) {
    expect(typeof version).toBe('string');
    expect(versionParts(version!)).toBeDefined();
  }
  const androidFeed = JSON.parse(readFileSync(path.join(site, 'updates/android.json'), 'utf8'));
  expect(platformVersions.android).toMatch(/^\d{4}\.\d{2}\.\d{2}-\d{4}$/);
  expect(platformVersions.android).toBe(androidFeed.versionName);
  expect(platformVersions.macos).toBe(feed.version);
  const manifest = (version: string) => {
    const record = JSON.parse(readFileSync(path.join(desktop, '../docs/releases', version + '.json'), 'utf8'));
    if (!record.platform || !Array.isArray(record.artifacts)) return record;
    // Single-platform receipts carry the platform once, with URL and size per asset.
    expect(record.version).toBe(version);
    const artifacts = record.artifacts.map((item: { url: string; size: number; sha256: string }) => {
      const file = path.basename(new URL(item.url).pathname);
      expect(item.url).toBe('https://github.com/ForceMind/ChatGPT/releases/download/v' + version + '/' + file);
      return { ...item, platform: record.platform, bytes: item.size, file };
    });
    if (record.platform !== 'android' || record.versionMetadata) return { ...record, artifacts };
    // The Dec 17 compact receipt omits package metadata. Pin the independent
    // production build values here, never derive them from the feed under test.
    expect(version).toBe('2026.12.17-1215');
    expect(record.checks.productionSignatureVerified).toBe(true);
    expect(artifacts).toHaveLength(1);
    return {
      ...artifacts[0],
      versionMetadata: { versionName: version, versionCode: 3000050 },
      package: 'com.forcemind.chatgpt.profiles',
      certificateSHA256: '8b6eef928fded91f291ad954e20976b2cc6011b55e8cbec0152695fe1f05cf19'
    };
  };
  const mac = manifest(platformVersions.macos!),
    windows = manifest(platformVersions.windows!);
  const android = manifest(platformVersions.android!);
  expect(android.versionMetadata.versionName).toBe(platformVersions.android);
  expect(android.versionMetadata.versionCode).toBe(androidFeed.versionCode);
  expect(android.package).toBe(androidFeed.packageName);
  expect(android.url).toBe(androidFeed.url);
  expect(android.sha256).toBe(androidFeed.sha256);
  expect(android.bytes).toBe(androidFeed.size);
  expect(android.certificateSHA256).toBe(androidFeed.certificateSHA256);
  const release = {
    artifacts: [
      ...mac.artifacts.filter(
        (item: { platform: string; file: string; purpose?: string }) =>
          item.platform.toLowerCase() === 'macos' &&
          item.purpose !== 'legacy-updater' &&
          /^ChatGPT-Studio-.*\.(dmg|zip)$/.test(item.file)
      ),
      ...windows.artifacts.filter(
        (item: { platform: string; purpose?: string }) =>
          item.platform.toLowerCase() === 'windows' && (item.purpose === 'installer' || item.purpose === 'portable')
      ),
      {
        file: android.file,
        platform: 'android',
        sha256: android.sha256,
        url: android.url
      }
    ]
  };
  // Unified release manifests store filenames; derive each platform's public URL from its version.
  release.artifacts = release.artifacts.map((item: { file: string; platform: string }) => ({
    ...item,
    platform: item.platform.toLowerCase(),
    url:
      item.platform === 'android'
        ? android.url
        : 'https://github.com/ForceMind/ChatGPT/releases/download/v' +
          platformVersions[item.platform.toLowerCase() as keyof typeof platformVersions] +
          '/' +
          item.file
  }));
  expect(release.artifacts).toHaveLength(5);
  const updateFile = mac.artifacts.find((item: { file: string }) => feed.files.arm64?.url.endsWith('/' + item.file));
  expect(updateFile.sha256).toBe(feed.files.arm64?.sha256);
  expect(updateFile.bytes).toBe(feed.files.arm64?.size);
  writeFileSync(
    entry,
    "const {app,BrowserWindow}=require('electron');require('node:fs').mkdirSync(process.env.STUDIO_SITE_DATA,{recursive:true});app.setPath('userData',process.env.STUDIO_SITE_DATA);app.whenReady().then(()=>{const win=new BrowserWindow({width:1440,height:1000,webPreferences:{sandbox:true,contextIsolation:true,nodeIntegration:false}});win.loadURL(process.env.STUDIO_SITE_ORIGIN)});"
  );
  try {
    app = await electron.launch({
      args: [entry],
      env: { ...process.env, STUDIO_SITE_DATA: path.join(root, 'data'), STUDIO_SITE_ORIGIN: origin }
    });
    const page = await app.firstWindow();
    const errors: string[] = [];
    page.on('pageerror', (error) => errors.push(error.message));
    await expect(page).toHaveTitle(/ChatGPT Studio/);
    await expect(page.getByRole('link', { name: 'ChatGPT Studio 首页', exact: true })).toBeVisible();
    await expect(page.locator('.hero-build')).toContainText(feed.version);
    for (const version of Object.values(platformVersions))
      await expect(page.locator('.hero-build')).toContainText(version!);
    for (const [platform, version] of Object.entries(platformVersions))
      await expect(page.locator('article[data-os="' + platform + '"] .version')).toHaveText('v' + version);
    const canonical = 'https://chatgpt-studio.pages.dev';
    if (publicOrigin) {
      const landed = publicOrigin === 'https://chatgpt-profiles.pages.dev' ? canonical : publicOrigin;
      await expect.poll(() => new URL(page.url()).origin).toBe(landed);
      await expect(page.locator('link[rel="canonical"]')).toHaveAttribute('href', canonical + '/');
      if (publicOrigin === 'https://chatgpt-profiles.pages.dev') {
        await page.goto(publicOrigin + '/?source=legacy-check#downloads');
        await expect.poll(() => new URL(page.url()).origin).toBe(canonical);
        expect(new URL(page.url()).hash).toBe('#downloads');
        await page.goto(canonical + '/');
      }
      if (publicOrigin === 'https://chatgpt.xincreates.com') {
        expect(new URL(page.url()).origin).toBe(publicOrigin);
        const status = await app.evaluate(
          async ({ session }, base) =>
            (
              await session
                .fromPartition('studio-custom-domain-check')
                .fetch(base + '/', { credentials: 'omit', redirect: 'error' })
            ).status,
          publicOrigin
        );
        expect(status).toBe(200);
      }
    }
    const repositoryLinks = await page
      .locator('a[href^="https://github.com/ForceMind/ChatGPT"]')
      .evaluateAll((links) =>
        links.map((a) => (a as HTMLAnchorElement).href).filter((href) => !href.includes('/releases/download/'))
      );
    expect(repositoryLinks).toEqual([]);
    expect(await page.locator('a[href="/license.txt"]').count()).toBeGreaterThan(0);
    expect(await page.locator('a[href^="mailto:me@xincreates.com"]').count()).toBeGreaterThan(0);
    for (const item of release.artifacts) {
      expect(await page.locator('a[href="' + item.url + '"]').count()).toBe(1);
      expect(await page.locator('a[href="https://gh-proxy.org/' + item.url + '"]').count()).toBe(1);
      expect(await page.locator('[data-copy="' + item.sha256 + '"]').count()).toBe(1);
    }
    const androidURL = release.artifacts.find((item: { platform: string }) => item.platform === 'android').url;
    const androidURLs = await page
      .locator('#download-android a[href$=".apk"]')
      .evaluateAll((links) => links.map((link) => link.getAttribute('href')));
    expect(androidURLs).toEqual([androidURL, 'https://gh-proxy.org/' + androidURL]);
    for (const [width, height] of [
      [1440, 1000],
      [390, 844]
    ]) {
      await app.evaluate(
        ({ BrowserWindow }, size) => BrowserWindow.getAllWindows()[0].setContentSize(size[0], size[1]),
        [width, height]
      );
      await expect.poll(() => page.evaluate(() => innerWidth)).toBe(width);
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      await page.screenshot({ path: info.outputPath('studio-website-' + width + '.png') });
      await page.getByRole('tab', { name: 'Android', exact: true }).click();
      for (const view of ['tabs', 'tablet', 'assets', 'skills']) {
        await page.locator('[data-android-view="' + view + '"]').click();
        await expect(page.locator('[data-android-view="' + view + '"]')).toHaveAttribute('aria-pressed', 'true');
        await expect
          .poll(() =>
            page
              .locator('#product-image')
              .evaluate((image: HTMLImageElement) => image.complete && image.naturalWidth > 0)
          )
          .toBe(true);
        expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
        if (view === 'tabs' || view === 'tablet')
          await page
            .locator('#product-panel')
            .screenshot({ path: info.outputPath('studio-android-' + view + '-' + width + '.png') });
      }
    }
    await app.evaluate(({ BrowserWindow }) => BrowserWindow.getAllWindows()[0].setContentSize(1440, 1000));
    const zip = release.artifacts.find((a: { file: string }) => a.file.endsWith('-mac-arm64.zip'));
    await page.locator('article[data-os="macos"] details.checksums > summary').click();
    await page.locator('[data-copy="' + zip.sha256 + '"]').click();
    await expect.poll(() => app!.evaluate(({ clipboard }) => clipboard.readText())).toBe(zip.sha256);
    await page.screenshot({ path: info.outputPath('studio-downloads-1440.png') });
    const routedOrigin = new URL(page.url()).origin;
    const userAgent = await app.evaluate(({ BrowserWindow }) =>
      BrowserWindow.getAllWindows()[0].webContents.getUserAgent()
    );
    const androidUA =
      'Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36';
    await app.evaluate(({ BrowserWindow }, ua) => {
      const w = BrowserWindow.getAllWindows()[0];
      w.setContentSize(390, 844);
      w.webContents.setUserAgent(ua);
    }, androidUA);
    const visibleCard = async (platform: string) =>
      page.evaluate((platform) => {
        const r = document.querySelector('#download-' + platform)!.getBoundingClientRect(),
          header = document.querySelector('header')!.getBoundingClientRect();
        return r.top >= header.bottom && r.top < 140;
      }, platform);
    await page.goto(routedOrigin + '/?platform-check=android#downloads');
    expect(await page.evaluate(() => navigator.userAgent)).toContain('Android');
    await expect.poll(() => new URL(page.url()).hash).toBe('#download-android');
    await expect(page.locator('#primary-download')).toHaveAttribute('href', '#download-android');
    await expect(page.locator('#download-android .version')).toHaveText('v' + androidFeed.versionName);
    await expect(page.locator('#download-android > a')).toHaveAttribute(
      'href',
      release.artifacts.find((a: { platform: string }) => a.platform === 'android').url
    );
    await expect.poll(() => visibleCard('android')).toBe(true);
    writeFileSync(
      info.outputPath('mobile-route-geometry.json'),
      JSON.stringify(
        await page.evaluate(() => ({
          userAgent: navigator.userAgent,
          width: innerWidth,
          hash: location.hash,
          cardTop: document.querySelector('#download-android')!.getBoundingClientRect().top,
          headerBottom: document.querySelector('header')!.getBoundingClientRect().bottom,
          scrollPadding: getComputedStyle(document.documentElement).scrollPaddingTop,
          cardScrollMargin: getComputedStyle(document.querySelector('#download-android')!).scrollMarginTop
        }))
      )
    );
    await expect(page.getByRole('tab', { name: 'Android', exact: true })).toHaveAttribute('aria-selected', 'true');
    await page.screenshot({ path: info.outputPath('studio-android-download-390.png') });
    await app.evaluate(({ BrowserWindow }) => BrowserWindow.getAllWindows()[0].setContentSize(915, 600));
    await page.goto(routedOrigin + '/?platform-check=android-wide#downloads');
    await expect.poll(() => new URL(page.url()).hash).toBe('#download-android');
    await expect.poll(() => visibleCard('android')).toBe(true);
    await app.evaluate(({ BrowserWindow }) => BrowserWindow.getAllWindows()[0].setContentSize(390, 844));
    await page.goto(routedOrigin + '/');
    await page.locator('#primary-download').click();
    await expect.poll(() => new URL(page.url()).hash).toBe('#download-android');
    await expect.poll(() => visibleCard('android')).toBe(true);
    await page.goto(routedOrigin + '/#download-windows');
    await expect.poll(() => visibleCard('windows')).toBe(true);
    expect(new URL(page.url()).hash).toBe('#download-windows');
    await app.evaluate(({ BrowserWindow }) =>
      BrowserWindow.getAllWindows()[0].webContents.setUserAgent(
        'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148 Safari/604.1'
      )
    );
    await page.goto(routedOrigin + '/?platform-check=ios');
    expect(await page.evaluate(() => navigator.userAgent)).toContain('iPhone');
    await expect(page.locator('#primary-download')).toHaveAttribute('href', '#downloads');
    await expect(page.locator('#primary-download')).toContainText('查看客户端下载');
    expect(await page.locator('.download-card.recommended').count()).toBe(0);
    await app.evaluate(({ BrowserWindow }, ua) => {
      const w = BrowserWindow.getAllWindows()[0];
      w.webContents.setUserAgent(ua);
      w.setContentSize(1440, 1000);
    }, userAgent);
    await page.goto(routedOrigin + '/');
    const remoteFeed = await app.evaluate(async ({ session }, origin) => {
      const response = await session.fromPartition('studio-feed-public-check').fetch(origin + '/updates/macos.json', {
        credentials: 'omit',
        redirect: 'error',
        headers: { Accept: 'application/json' }
      });
      return {
        status: response.status,
        contentType: response.headers.get('content-type'),
        text: await response.text()
      };
    }, origin);
    expect(remoteFeed.status).toBe(200);
    expect(remoteFeed.contentType).toContain('application/json');
    expect(JSON.parse(remoteFeed.text)).toEqual(feed);
    const windowsFeed = JSON.parse(readFileSync(path.join(site, 'updates/windows/alpha.yml'), 'utf8'));
    expect(windowsFeed.version).toBe(platformVersions.windows);
    expect(windowsFeed.files).toHaveLength(2);
    for (const file of windowsFeed.files) {
      const artifact = release.artifacts.find((a: { url: string }) => a.url === file.url);
      expect(artifact).toBeTruthy();
      expect(file.sha256).toBe(artifact.sha256);
      expect(file.size).toBe(artifact.bytes);
      expect(file.sha512).toBe(artifact.sha512);
    }
    const windowsOrigin = new URL(page.url()).origin;
    const fetchedWindows = await app.evaluate(async ({ session }, base) => {
      const response = await session
        .fromPartition('studio-windows-feed-check')
        .fetch(base + '/updates/windows/alpha.yml', { credentials: 'omit', redirect: 'error' });
      return { status: response.status, text: await response.text() };
    }, windowsOrigin);
    expect(fetchedWindows.status).toBe(200);
    expect(JSON.parse(fetchedWindows.text)).toEqual(windowsFeed);
    await expect(page.locator('[data-milestone="desktop-alpha21"]')).toContainText('121');
    await expect(page.locator('[data-milestone="desktop-alpha21"]')).toContainText('32');
    const licenseOrigin = new URL(page.url()).origin;
    const remoteLicense = await app.evaluate(async ({ session }, base) => {
      const response = await session
        .fromPartition('studio-license-check')
        .fetch(base + '/license.txt', { credentials: 'omit', redirect: 'error' });
      return { status: response.status, text: await response.text() };
    }, licenseOrigin);
    expect(remoteLicense.status).toBe(200);
    expect(remoteLicense.text).toBe(readFileSync(path.join(desktop, '../LICENSE'), 'utf8'));
    writeFileSync(
      info.outputPath('site-verification.json'),
      JSON.stringify({
        origin,
        landedOrigin: new URL(page.url()).origin,
        licenseOrigin,
        platformVersions,
        macosUpdateVersion: feed.version,
        downloadFiles: release.artifacts.length,
        acceleratedFiles: release.artifacts.length,
        widths: [1440, 390],
        mobilePlatformRouting: {
          android: true,
          sharedDownloadAnchor: true,
          explicitPlatformRespected: true,
          unsupportedDevicesGeneric: true
        },
        checksumCopy: true,
        credentiallessElectronFeed: true,
        legacyPageRedirect: publicOrigin === 'https://chatgpt-profiles.pages.dev',
        customDomainServedDirectly: publicOrigin === 'https://chatgpt.xincreates.com',
        repositoryNavigationAbsent: true,
        rootLicenseMatchesWebsite: true,
        publicCommercialContact: true,
        errors
      })
    );
    expect(errors).toEqual([]);
  } finally {
    await app?.close().catch(() => {});
    server.closeAllConnections();
    await new Promise<void>((r) => server.close(() => r()));
    rmSync(root, { recursive: true, force: true });
  }
});
