'use strict';

const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('arenaDesktop', {
  isDesktopApp: true,
  platform: process.platform,
  reconnect: (targetUrl) => ipcRenderer.send('arena:reconnect', targetUrl),
});

let findHost = null;
let findInput = null;
let findCounter = null;
let isFindVisible = false;

function ensureFindBar() {
  if (findHost && document.documentElement.contains(findHost)) {
    return;
  }

  findHost = document.createElement('div');
  findHost.setAttribute('data-arena-desktop-find', 'true');
  const shadow = findHost.attachShadow({ mode: 'closed' });

  const style = document.createElement('style');
  style.textContent = `
    :host {
      all: initial;
    }
    .bar {
      position: fixed;
      top: 14px;
      right: 18px;
      z-index: 2147483647;
      display: none;
      align-items: center;
      gap: 6px;
      padding: 7px 10px;
      background: rgba(17, 21, 32, 0.96);
      color: #f1f5f9;
      border: 1px solid rgba(148, 163, 184, 0.24);
      border-radius: 11px;
      box-shadow: 0 12px 32px rgba(0, 0, 0, 0.45);
      backdrop-filter: blur(12px);
      font-family: -apple-system, BlinkMacSystemFont, "Inter", "Segoe UI", Roboto, Ubuntu, sans-serif;
      font-size: 13px;
    }
    .bar.open {
      display: flex;
    }
    input {
      width: 190px;
      background: rgba(255, 255, 255, 0.07);
      border: 1px solid rgba(148, 163, 184, 0.2);
      border-radius: 7px;
      padding: 5px 9px;
      color: #ffffff;
      font-size: 13px;
      outline: none;
    }
    input:focus {
      border-color: #38bdf8;
    }
    .count {
      min-width: 46px;
      text-align: center;
      color: #94a3b8;
      font-size: 12px;
      font-variant-numeric: tabular-nums;
      user-select: none;
    }
    button {
      appearance: none;
      border: none;
      background: transparent;
      color: #cbd5e1;
      width: 26px;
      height: 26px;
      border-radius: 6px;
      cursor: pointer;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      font-size: 13px;
    }
    button:hover {
      background: rgba(255, 255, 255, 0.1);
      color: #ffffff;
    }
  `;

  const bar = document.createElement('div');
  bar.className = 'bar';

  findInput = document.createElement('input');
  findInput.type = 'text';
  findInput.placeholder = 'Find in page…';
  findInput.spellcheck = false;

  findCounter = document.createElement('span');
  findCounter.className = 'count';
  findCounter.textContent = '0/0';

  const prevBtn = document.createElement('button');
  prevBtn.type = 'button';
  prevBtn.title = 'Previous match (Shift+Enter)';
  prevBtn.textContent = '▲';

  const nextBtn = document.createElement('button');
  nextBtn.type = 'button';
  nextBtn.title = 'Next match (Enter)';
  nextBtn.textContent = '▼';

  const closeBtn = document.createElement('button');
  closeBtn.type = 'button';
  closeBtn.title = 'Close (Esc)';
  closeBtn.textContent = '✕';

  const runSearch = (forward = true, findNext = false) => {
    const query = findInput.value;
    if (!query) {
      findCounter.textContent = '0/0';
      ipcRenderer.send('arena:stop-find');
      return;
    }
    ipcRenderer.send('arena:find-in-page', { query, forward, findNext });
  };

  findInput.addEventListener('input', () => runSearch(true, false));
  findInput.addEventListener('keydown', (event) => {
    if (event.key === 'Enter') {
      event.preventDefault();
      runSearch(!event.shiftKey, true);
    } else if (event.key === 'Escape') {
      event.preventDefault();
      hideFindBar();
    }
  });

  prevBtn.addEventListener('click', () => runSearch(false, true));
  nextBtn.addEventListener('click', () => runSearch(true, true));
  closeBtn.addEventListener('click', hideFindBar);

  bar.append(findInput, findCounter, prevBtn, nextBtn, closeBtn);
  shadow.append(style, bar);
  findHost._bar = bar;
  document.documentElement.appendChild(findHost);
}

function showFindBar() {
  ensureFindBar();
  isFindVisible = true;
  findHost._bar.classList.add('open');
  findInput.focus();
  findInput.select();
  if (findInput.value) {
    ipcRenderer.send('arena:find-in-page', {
      query: findInput.value,
      forward: true,
      findNext: false,
    });
  }
}

function hideFindBar() {
  if (!findHost) return;
  isFindVisible = false;
  findHost._bar.classList.remove('open');
  ipcRenderer.send('arena:stop-find');
}

ipcRenderer.on('arena:toggle-find', () => {
  if (!document.documentElement) return;
  if (isFindVisible && findHost && document.activeElement === findHost) {
    hideFindBar();
  } else {
    showFindBar();
  }
});

ipcRenderer.on('arena:find-result', (_event, result) => {
  if (!findCounter || !result) return;
  const total = result.matches || 0;
  const active = total > 0 ? result.activeMatchOrdinal || 0 : 0;
  findCounter.textContent = `${active}/${total}`;
});

window.addEventListener('keydown', (event) => {
  if (event.key === 'Escape' && isFindVisible) {
    hideFindBar();
  }
});
