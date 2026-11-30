'use strict';

const fs = require('node:fs');
const path = require('node:path');

const DEFAULT_SETTINGS = Object.freeze({
  windowBounds: {
    width: 1280,
    height: 840,
  },
  isMaximized: false,
  zoomFactor: 1.0,
  alwaysOnTop: false,
  closeToTray: true,
  spellcheck: true,
  rememberLastPage: true,
  lastUrl: 'https://arena.ai',
  globalShortcut: 'CommandOrControl+Shift+A',
});

class ConfigStore {
  constructor(configDir) {
    this.configDir = configDir;
    this.filePath = path.join(configDir, 'settings.json');
    this.data = this._load();
  }

  _load() {
    try {
      if (!fs.existsSync(this.filePath)) {
        return structuredClone(DEFAULT_SETTINGS);
      }
      const raw = fs.readFileSync(this.filePath, 'utf8');
      const parsed = JSON.parse(raw);
      return {
        ...structuredClone(DEFAULT_SETTINGS),
        ...parsed,
        windowBounds: {
          ...DEFAULT_SETTINGS.windowBounds,
          ...(parsed && typeof parsed.windowBounds === 'object' ? parsed.windowBounds : {}),
        },
      };
    } catch {
      return structuredClone(DEFAULT_SETTINGS);
    }
  }

  get(key) {
    return this.data[key];
  }

  set(key, value) {
    this.data[key] = value;
    this.save();
  }

  update(patch) {
    Object.assign(this.data, patch);
    this.save();
  }

  save() {
    try {
      fs.mkdirSync(this.configDir, { recursive: true });
      const tmpPath = `${this.filePath}.tmp`;
      fs.writeFileSync(tmpPath, JSON.stringify(this.data, null, 2), 'utf8');
      fs.renameSync(tmpPath, this.filePath);
    } catch {
      // Ignore transient disk write errors
    }
  }
}

module.exports = {
  ConfigStore,
  DEFAULT_SETTINGS,
};
