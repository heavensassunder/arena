'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFileSync } = require('node:child_process');

const {
  ARENA_HOME,
  isArenaUrl,
  isAuthUrl,
  isExternalProtocol,
  buildCleanUserAgent,
  resolveLaunchTarget,
} = require('../src/url-policy');
const { ConfigStore } = require('../src/config-store');

test('isArenaUrl matches arena.ai domains and rejects external/spoofed hosts', () => {
  assert.equal(isArenaUrl('https://arena.ai'), true);
  assert.equal(isArenaUrl('https://arena.ai/c/12345'), true);
  assert.equal(isArenaUrl('https://www.arena.ai/leaderboard'), true);
  assert.equal(isArenaUrl('https://lmarena.ai'), true);
  assert.equal(isArenaUrl('https://beta.arena.ai'), true);

  assert.equal(isArenaUrl('https://notarena.ai'), false);
  assert.equal(isArenaUrl('https://arena.ai.evil.com'), false);
  assert.equal(isArenaUrl('javascript:alert(1)'), false);
  assert.equal(isArenaUrl(''), false);
});

test('isAuthUrl allows OAuth login pages while keeping normal GitHub repos external', () => {
  assert.equal(isAuthUrl('https://accounts.google.com/o/oauth2/v2/auth'), true);
  assert.equal(isAuthUrl('https://github.com/login/oauth/authorize?client_id=abc'), true);
  assert.equal(isAuthUrl('https://github.com/session'), true);
  assert.equal(isAuthUrl('https://challenges.cloudflare.com/turnstile/v0/api.js'), true);
  assert.equal(isAuthUrl('https://discord.com/oauth2/authorize'), true);

  // Clicking a GitHub repository link in chat should open externally in browser
  assert.equal(isAuthUrl('https://github.com/heavensassunder/arena'), false);
  assert.equal(isAuthUrl('https://discord.com/channels/123/456'), false);
  assert.equal(isAuthUrl('http://accounts.google.com/insecure'), false);
});

test('buildCleanUserAgent removes Electron and app tokens', () => {
  const raw =
    'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) arena-ai/1.0.0 Chrome/130.0.6723.191 Electron/33.4.11 Safari/537.36';
  const cleaned = buildCleanUserAgent(raw);
  assert.equal(cleaned.includes('Electron/'), false);
  assert.equal(cleaned.includes('arena-ai/'), false);
  assert.equal(cleaned.includes('Chrome/130.0.6723.191'), true);
});

test('resolveLaunchTarget converts arena:// deep links and arena URLs', () => {
  assert.equal(resolveLaunchTarget('arena://'), ARENA_HOME);
  assert.equal(resolveLaunchTarget('arena://leaderboard'), 'https://arena.ai/leaderboard');
  assert.equal(resolveLaunchTarget('https://arena.ai/chat'), 'https://arena.ai/chat');
  assert.equal(resolveLaunchTarget('https://example.com'), null);
});

test('isExternalProtocol permits only safe external schemes', () => {
  assert.equal(isExternalProtocol('https://docs.python.org'), true);
  assert.equal(isExternalProtocol('mailto:test@arena.ai'), true);
  assert.equal(isExternalProtocol('file:///etc/passwd'), false);
});

test('ConfigStore saves, reloads, and recovers from malformed files', () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'arena-cfg-'));
  try {
    const store = new ConfigStore(tmpDir);
    assert.equal(store.get('windowBounds').width, 1280);
    store.update({ alwaysOnTop: true, zoomFactor: 1.2 });

    const reloaded = new ConfigStore(tmpDir);
    assert.equal(reloaded.get('alwaysOnTop'), true);
    assert.equal(reloaded.get('zoomFactor'), 1.2);

    fs.writeFileSync(path.join(tmpDir, 'settings.json'), '{broken-json', 'utf8');
    const recovered = new ConfigStore(tmpDir);
    assert.equal(recovered.get('alwaysOnTop'), false);
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test('install.sh places Desktop front page icon, menu entry, icons, and uninstalls cleanly', () => {
  const fakeHome = fs.mkdtempSync(path.join(os.tmpdir(), 'arena-home-'));
  const repoDir = path.resolve(__dirname, '..');

  try {
    execFileSync('bash', [path.join(repoDir, 'install.sh'), '--lightweight'], {
      env: {
        ...process.env,
        HOME: fakeHome,
        XDG_DATA_HOME: path.join(fakeHome, '.local', 'share'),
        XDG_CONFIG_HOME: path.join(fakeHome, '.config'),
      },
    });

    const binFile = path.join(fakeHome, '.local', 'bin', 'arena-ai');
    const menuDesktop = path.join(
      fakeHome,
      '.local',
      'share',
      'applications',
      'arena-ai.desktop'
    );
    const frontDesktop = path.join(fakeHome, 'Desktop', 'arena-ai.desktop');
    const icon512 = path.join(
      fakeHome,
      '.local',
      'share',
      'icons',
      'hicolor',
      '512x512',
      'apps',
      'arena-ai.png'
    );

    assert.equal(fs.existsSync(binFile), true, 'CLI symlink should exist');
    assert.equal(fs.existsSync(menuDesktop), true, 'App menu .desktop should exist');
    assert.equal(fs.existsSync(frontDesktop), true, 'Desktop front page .desktop should exist');
    assert.equal(fs.existsSync(icon512), true, '512x512 hicolor icon should exist');

    const desktopContent = fs.readFileSync(frontDesktop, 'utf8');
    assert.match(desktopContent, /Name=Arena AI/);
    assert.match(desktopContent, /StartupWMClass=arena-ai/);
    assert.match(desktopContent, /512x512\.png/);

    const mode = fs.statSync(frontDesktop).mode & 0o111;
    assert.notEqual(mode, 0, 'Desktop front page launcher must be executable');

    execFileSync('bash', [path.join(repoDir, 'uninstall.sh'), '--purge'], {
      env: {
        ...process.env,
        HOME: fakeHome,
        XDG_DATA_HOME: path.join(fakeHome, '.local', 'share'),
        XDG_CONFIG_HOME: path.join(fakeHome, '.config'),
      },
    });

    assert.equal(fs.existsSync(frontDesktop), false, 'Desktop icon should be removed');
    assert.equal(fs.existsSync(menuDesktop), false, 'App menu entry should be removed');
  } finally {
    fs.rmSync(fakeHome, { recursive: true, force: true });
  }
});
