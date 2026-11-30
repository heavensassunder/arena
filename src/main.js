'use strict';

const path = require('node:path');
const {
  app,
  BrowserWindow,
  Menu,
  Tray,
  shell,
  session,
  screen,
  ipcMain,
  globalShortcut,
  clipboard,
  nativeImage,
} = require('electron');

const { ConfigStore } = require('./config-store');
const {
  ARENA_HOME,
  isArenaUrl,
  isAuthUrl,
  isExternalProtocol,
  buildCleanUserAgent,
  resolveLaunchTarget,
} = require('./url-policy');

// Ensure proper Linux WM_CLASS and .desktop association before app ready
app.setName('arena-ai');
if (typeof app.setDesktopName === 'function') {
  app.setDesktopName('arena-ai.desktop');
}

// Native Wayland + PipeWire support on modern Linux desktops
app.commandLine.appendSwitch('ozone-platform-hint', 'auto');
app.commandLine.appendSwitch(
  'enable-features',
  'WaylandWindowDecorations,WebRTCPipeWireCapturer'
);

const ICON_PATH = path.join(__dirname, '..', 'assets', 'icons', '256x256.png');
const TRAY_ICON_PATH = path.join(__dirname, '..', 'assets', 'icons', 'tray-icon.png');
const PRELOAD_PATH = path.join(__dirname, 'preload.js');
const OFFLINE_PAGE = path.join(__dirname, 'offline.html');
const SESSION_PARTITION = 'persist:arena';

let mainWindow = null;
let tray = null;
let store = null;
let isQuitting = false;

function parseCliAction(argv) {
  const args = argv.slice(1);
  if (args.includes('--new-chat')) {
    return { url: ARENA_HOME, newChat: true };
  }
  for (const arg of args) {
    if (arg.startsWith('-')) continue;
    const resolved = resolveLaunchTarget(arg);
    if (resolved) {
      return { url: resolved, newChat: false };
    }
  }
  return null;
}

const gotSingleInstanceLock = app.requestSingleInstanceLock();
if (!gotSingleInstanceLock) {
  app.quit();
} else {
  app.on('second-instance', (_event, argv) => {
    const cliAction = parseCliAction(argv);
    if (mainWindow) {
      if (!mainWindow.isVisible()) {
        mainWindow.show();
      }
      if (mainWindow.isMinimized()) {
        mainWindow.restore();
      }
      mainWindow.focus();
      if (cliAction && cliAction.url) {
        mainWindow.loadURL(cliAction.url);
      }
    }
  });
}

function getValidatedBounds(savedBounds) {
  const width = Math.max(480, Number(savedBounds?.width) || 1280);
  const height = Math.max(420, Number(savedBounds?.height) || 840);

  if (typeof savedBounds?.x === 'number' && typeof savedBounds?.y === 'number') {
    const candidate = { x: savedBounds.x, y: savedBounds.y, width, height };
    const display = screen.getDisplayMatching(candidate);
    if (display) {
      const wa = display.workArea;
      const visibleX =
        candidate.x + candidate.width > wa.x + 60 && candidate.x < wa.x + wa.width - 60;
      const visibleY =
        candidate.y + candidate.height > wa.y + 60 && candidate.y < wa.y + wa.height - 60;
      if (visibleX && visibleY) {
        return candidate;
      }
    }
  }

  return { width, height };
}

function configureArenaSession(cleanUa) {
  const arenaSession = session.fromPartition(SESSION_PARTITION);
  arenaSession.setUserAgent(cleanUa);

  const allowedPermissions = new Set([
    'notifications',
    'clipboard-read',
    'clipboard-sanitized-write',
    'media',
    'mediaKeySystem',
    'fullscreen',
    'display-capture',
  ]);

  arenaSession.setPermissionRequestHandler((webContents, permission, callback, details) => {
    const reqUrl = details?.requestingUrl || webContents.getURL();
    if (isArenaUrl(reqUrl) && allowedPermissions.has(permission)) {
      callback(true);
      return;
    }
    callback(false);
  });
}

function saveWindowState() {
  if (!mainWindow || mainWindow.isDestroyed()) return;
  const isMaximized = mainWindow.isMaximized();
  const patch = { isMaximized };
  if (!isMaximized && !mainWindow.isMinimized() && !mainWindow.isFullScreen()) {
    patch.windowBounds = mainWindow.getBounds();
  }
  const currentUrl = mainWindow.webContents.getURL();
  if (isArenaUrl(currentUrl)) {
    patch.lastUrl = currentUrl;
  }
  store.update(patch);
}

function toggleMainWindow() {
  if (!mainWindow || mainWindow.isDestroyed()) {
    createMainWindow();
    return;
  }
  if (mainWindow.isVisible() && mainWindow.isFocused()) {
    mainWindow.hide();
  } else {
    if (!mainWindow.isVisible()) {
      mainWindow.show();
    }
    if (mainWindow.isMinimized()) {
      mainWindow.restore();
    }
    mainWindow.focus();
  }
  rebuildTrayMenu();
}

function setAlwaysOnTop(enabled) {
  store.set('alwaysOnTop', enabled);
  if (mainWindow && !mainWindow.isDestroyed()) {
    mainWindow.setAlwaysOnTop(enabled);
  }
  rebuildAppMenu();
  rebuildTrayMenu();
}

function adjustZoom(delta) {
  if (!mainWindow || mainWindow.isDestroyed()) return;
  const current = mainWindow.webContents.getZoomFactor();
  const next = delta === 0 ? 1.0 : Math.min(2.5, Math.max(0.5, Number((current + delta).toFixed(2))));
  mainWindow.webContents.setZoomFactor(next);
  store.set('zoomFactor', next);
}

function attachContextMenu(win) {
  win.webContents.on('context-menu', (_event, params) => {
    const template = [];

    if (params.misspelledWord && Array.isArray(params.dictionarySuggestions)) {
      for (const suggestion of params.dictionarySuggestions.slice(0, 5)) {
        template.push({
          label: suggestion,
          click: () => win.webContents.replaceMisspelling(suggestion),
        });
      }
      if (params.dictionarySuggestions.length === 0) {
        template.push({ label: 'No spelling suggestions', enabled: false });
      }
      template.push({
        label: 'Add to Dictionary',
        click: () =>
          win.webContents.session.addWordToSpellCheckerDictionary(params.misspelledWord),
      });
      template.push({ type: 'separator' });
    }

    if (params.isEditable) {
      template.push(
        { role: 'undo' },
        { role: 'redo' },
        { type: 'separator' },
        { role: 'cut', enabled: params.editFlags.canCut },
        { role: 'copy', enabled: params.editFlags.canCopy },
        { role: 'paste', enabled: params.editFlags.canPaste },
        { role: 'selectAll' }
      );
    } else if (params.selectionText && params.selectionText.trim().length > 0) {
      template.push({ role: 'copy' }, { role: 'selectAll' });
    }

    if (params.linkURL) {
      if (template.length > 0) template.push({ type: 'separator' });
      template.push(
        {
          label: 'Open Link in Browser',
          click: () => {
            if (isExternalProtocol(params.linkURL)) {
              shell.openExternal(params.linkURL);
            }
          },
        },
        {
          label: 'Copy Link Address',
          click: () => clipboard.writeText(params.linkURL),
        }
      );
    }

    if (params.mediaType === 'image' && params.srcURL) {
      if (template.length > 0) template.push({ type: 'separator' });
      template.push(
        {
          label: 'Save Image As…',
          click: () => win.webContents.downloadURL(params.srcURL),
        },
        {
          label: 'Copy Image Address',
          click: () => clipboard.writeText(params.srcURL),
        }
      );
    }

    if (template.length > 0) template.push({ type: 'separator' });
    template.push(
      {
        label: 'Back',
        enabled: win.webContents.navigationHistory.canGoBack(),
        click: () => win.webContents.navigationHistory.goBack(),
      },
      {
        label: 'Forward',
        enabled: win.webContents.navigationHistory.canGoForward(),
        click: () => win.webContents.navigationHistory.goForward(),
      },
      {
        label: 'Reload',
        click: () => win.webContents.reload(),
      },
      { type: 'separator' },
      {
        label: 'Inspect Element',
        click: () => win.webContents.inspectElement(params.x, params.y),
      }
    );

    Menu.buildFromTemplate(template).popup({ window: win });
  });
}

function rebuildAppMenu() {
  const alwaysOnTop = Boolean(store?.get('alwaysOnTop'));
  const closeToTray = Boolean(store?.get('closeToTray'));

  const template = [
    {
      label: 'Arena',
      submenu: [
        {
          label: 'New Chat',
          accelerator: 'CommandOrControl+N',
          click: () => mainWindow?.loadURL(ARENA_HOME),
        },
        {
          label: 'Find in Page…',
          accelerator: 'CommandOrControl+F',
          click: () => mainWindow?.webContents.send('arena:toggle-find'),
        },
        { type: 'separator' },
        {
          label: 'Always on Top',
          type: 'checkbox',
          checked: alwaysOnTop,
          accelerator: 'CommandOrControl+Shift+T',
          click: (item) => setAlwaysOnTop(item.checked),
        },
        {
          label: 'Minimize to Tray on Close',
          type: 'checkbox',
          checked: closeToTray,
          click: (item) => {
            store.set('closeToTray', item.checked);
            rebuildTrayMenu();
          },
        },
        { type: 'separator' },
        {
          label: 'Open Current Page in Browser',
          click: () => {
            const url = mainWindow?.webContents.getURL() || ARENA_HOME;
            if (isExternalProtocol(url)) {
              shell.openExternal(url);
            }
          },
        },
        { type: 'separator' },
        {
          label: 'Quit Arena AI',
          accelerator: 'CommandOrControl+Q',
          click: () => {
            isQuitting = true;
            app.quit();
          },
        },
      ],
    },
    {
      label: 'Edit',
      submenu: [
        { role: 'undo' },
        { role: 'redo' },
        { type: 'separator' },
        { role: 'cut' },
        { role: 'copy' },
        { role: 'paste' },
        { role: 'pasteAndMatchStyle' },
        { role: 'selectAll' },
      ],
    },
    {
      label: 'View',
      submenu: [
        {
          label: 'Back',
          accelerator: 'Alt+Left',
          click: () => {
            if (mainWindow?.webContents.navigationHistory.canGoBack()) {
              mainWindow.webContents.navigationHistory.goBack();
            }
          },
        },
        {
          label: 'Forward',
          accelerator: 'Alt+Right',
          click: () => {
            if (mainWindow?.webContents.navigationHistory.canGoForward()) {
              mainWindow.webContents.navigationHistory.goForward();
            }
          },
        },
        {
          label: 'Reload',
          accelerator: 'CommandOrControl+R',
          click: () => mainWindow?.webContents.reload(),
        },
        {
          label: 'Hard Reload',
          accelerator: 'CommandOrControl+Shift+R',
          click: () => mainWindow?.webContents.reloadIgnoringCache(),
        },
        { type: 'separator' },
        {
          label: 'Zoom In',
          accelerator: 'CommandOrControl+=',
          click: () => adjustZoom(0.1),
        },
        {
          label: 'Zoom In (Keypad)',
          accelerator: 'CommandOrControl+Plus',
          visible: false,
          click: () => adjustZoom(0.1),
        },
        {
          label: 'Zoom Out',
          accelerator: 'CommandOrControl+-',
          click: () => adjustZoom(-0.1),
        },
        {
          label: 'Reset Zoom',
          accelerator: 'CommandOrControl+0',
          click: () => adjustZoom(0),
        },
        { type: 'separator' },
        { role: 'togglefullscreen' },
        {
          label: 'Toggle Developer Tools',
          accelerator: 'CommandOrControl+Shift+I',
          click: () => mainWindow?.webContents.toggleDevTools(),
        },
      ],
    },
  ];

  Menu.setApplicationMenu(Menu.buildFromTemplate(template));
}

function rebuildTrayMenu() {
  if (!tray) return;
  const visible = Boolean(mainWindow && !mainWindow.isDestroyed() && mainWindow.isVisible());
  const menu = Menu.buildFromTemplate([
    {
      label: visible ? 'Hide Arena AI' : 'Show Arena AI',
      click: () => toggleMainWindow(),
    },
    {
      label: 'New Chat',
      click: () => {
        if (!mainWindow || mainWindow.isDestroyed()) {
          createMainWindow(ARENA_HOME);
        } else {
          mainWindow.show();
          mainWindow.focus();
          mainWindow.loadURL(ARENA_HOME);
        }
      },
    },
    {
      label: 'Reload',
      click: () => mainWindow?.webContents.reload(),
    },
    { type: 'separator' },
    {
      label: 'Always on Top',
      type: 'checkbox',
      checked: Boolean(store?.get('alwaysOnTop')),
      click: (item) => setAlwaysOnTop(item.checked),
    },
    {
      label: 'Minimize to Tray on Close',
      type: 'checkbox',
      checked: Boolean(store?.get('closeToTray')),
      click: (item) => {
        store.set('closeToTray', item.checked);
        rebuildAppMenu();
      },
    },
    { type: 'separator' },
    {
      label: 'Quit Arena AI',
      click: () => {
        isQuitting = true;
        app.quit();
      },
    },
  ]);
  tray.setContextMenu(menu);
}

function setupTray() {
  try {
    const icon = nativeImage.createFromPath(TRAY_ICON_PATH);
    tray = new Tray(icon);
    tray.setToolTip('Arena AI');
    tray.on('click', () => toggleMainWindow());
    rebuildTrayMenu();
  } catch {
    tray = null;
  }
}

function createMainWindow(overrideUrl) {
  const bounds = getValidatedBounds(store.get('windowBounds'));

  mainWindow = new BrowserWindow({
    ...bounds,
    minWidth: 460,
    minHeight: 420,
    title: 'Arena AI',
    icon: ICON_PATH,
    backgroundColor: '#0b0d14',
    show: false,
    autoHideMenuBar: true,
    alwaysOnTop: Boolean(store.get('alwaysOnTop')),
    webPreferences: {
      preload: PRELOAD_PATH,
      partition: SESSION_PARTITION,
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
      spellcheck: Boolean(store.get('spellcheck')),
    },
  });

  if (store.get('isMaximized')) {
    mainWindow.maximize();
  }

  mainWindow.once('ready-to-show', () => {
    const savedZoom = Number(store.get('zoomFactor')) || 1.0;
    mainWindow.webContents.setZoomFactor(savedZoom);
    mainWindow.show();
    rebuildTrayMenu();
  });

  // Handle target="_blank" and window.open()
  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    if (isAuthUrl(url)) {
      return {
        action: 'allow',
        overrideBrowserWindowOptions: {
          width: 520,
          height: 680,
          title: 'Sign in — Arena AI',
          icon: ICON_PATH,
          parent: mainWindow,
          autoHideMenuBar: true,
          backgroundColor: '#0b0d14',
          webPreferences: {
            partition: SESSION_PARTITION,
            contextIsolation: true,
            nodeIntegration: false,
            sandbox: true,
          },
        },
      };
    }

    if (isArenaUrl(url)) {
      mainWindow.loadURL(url);
      return { action: 'deny' };
    }

    if (isExternalProtocol(url)) {
      shell.openExternal(url);
    }
    return { action: 'deny' };
  });

  // Keep in-window navigation restricted to Arena + OAuth flows
  mainWindow.webContents.on('will-navigate', (event, url) => {
    if (url.startsWith('file://') || isArenaUrl(url) || isAuthUrl(url)) {
      return;
    }
    event.preventDefault();
    if (isExternalProtocol(url)) {
      shell.openExternal(url);
    }
  });

  // Persist current Arena URL on SPA navigation
  mainWindow.webContents.on('did-navigate-in-page', (_event, url) => {
    if (isArenaUrl(url)) {
      store.set('lastUrl', url);
    }
  });

  // Show sleek offline page when network fails
  mainWindow.webContents.on(
    'did-fail-load',
    (_event, errorCode, _errorDescription, validatedURL, isMainFrame) => {
      if (!isMainFrame || errorCode === -3) return; // Ignore aborted loads & subframes
      if (validatedURL && validatedURL.startsWith('file://')) return;
      const target = isArenaUrl(validatedURL) ? validatedURL : ARENA_HOME;
      mainWindow.loadFile(OFFLINE_PAGE, { query: { target } });
    }
  );

  mainWindow.webContents.on('found-in-page', (_event, result) => {
    mainWindow.webContents.send('arena:find-result', result);
  });

  attachContextMenu(mainWindow);

  mainWindow.on('resize', saveWindowState);
  mainWindow.on('move', saveWindowState);
  mainWindow.on('show', rebuildTrayMenu);
  mainWindow.on('hide', rebuildTrayMenu);

  mainWindow.on('close', (event) => {
    saveWindowState();
    if (!isQuitting && tray && store.get('closeToTray')) {
      event.preventDefault();
      mainWindow.hide();
      rebuildTrayMenu();
    }
  });

  mainWindow.on('closed', () => {
    mainWindow = null;
  });

  const savedUrl = store.get('rememberLastPage') ? store.get('lastUrl') : ARENA_HOME;
  const startUrl = overrideUrl || (isArenaUrl(savedUrl) ? savedUrl : ARENA_HOME);
  mainWindow.loadURL(startUrl);
}

function setupIpc() {
  ipcMain.on('arena:reconnect', (_event, targetUrl) => {
    if (!mainWindow || mainWindow.isDestroyed()) return;
    const safeUrl = isArenaUrl(targetUrl) ? targetUrl : ARENA_HOME;
    mainWindow.loadURL(safeUrl);
  });

  ipcMain.on('arena:find-in-page', (_event, payload) => {
    if (!mainWindow || mainWindow.isDestroyed() || !payload?.query) return;
    mainWindow.webContents.findInPage(String(payload.query), {
      forward: payload.forward !== false,
      findNext: Boolean(payload.findNext),
    });
  });

  ipcMain.on('arena:stop-find', () => {
    if (!mainWindow || mainWindow.isDestroyed()) return;
    mainWindow.webContents.stopFindInPage('clearSelection');
  });
}

app.whenReady().then(() => {
  store = new ConfigStore(app.getPath('userData'));

  const cleanUa = buildCleanUserAgent(app.userAgentFallback);
  app.userAgentFallback = cleanUa;
  configureArenaSession(cleanUa);

  if (!app.isDefaultProtocolClient('arena')) {
    app.setAsDefaultProtocolClient('arena');
  }

  setupIpc();
  rebuildAppMenu();
  setupTray();

  const hotkey = store.get('globalShortcut');
  if (hotkey) {
    try {
      globalShortcut.register(hotkey, () => toggleMainWindow());
    } catch {
      // Ignore if shortcut is already claimed by desktop environment
    }
  }

  const cliAction = parseCliAction(process.argv);
  createMainWindow(cliAction?.url);

  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) {
      createMainWindow();
    } else {
      mainWindow?.show();
      mainWindow?.focus();
    }
  });
});

app.on('before-quit', () => {
  isQuitting = true;
});

app.on('will-quit', () => {
  globalShortcut.unregisterAll();
});

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') {
    app.quit();
  }
});
