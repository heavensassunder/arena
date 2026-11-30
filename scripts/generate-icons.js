#!/usr/bin/env node
'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { Resvg } = require('@resvg/resvg-js');

const ICONS_DIR = path.resolve(__dirname, '..', 'assets', 'icons');
const MASTER_SVG = path.join(ICONS_DIR, 'arena-ai.svg');
const TRAY_SVG = path.join(ICONS_DIR, 'tray-icon.svg');

const SIZES = [16, 24, 32, 48, 64, 128, 256, 512];

function renderSvgToPng(svgPath, size, outPath) {
  const svgBuffer = fs.readFileSync(svgPath);
  const resvg = new Resvg(svgBuffer, {
    fitTo: { mode: 'width', value: size },
    background: 'rgba(0, 0, 0, 0)',
  });
  const pngData = resvg.render().asPng();
  fs.writeFileSync(outPath, pngData);
}

function main() {
  fs.mkdirSync(ICONS_DIR, { recursive: true });

  for (const size of SIZES) {
    const filename = `${size}x${size}.png`;
    const outPath = path.join(ICONS_DIR, filename);
    renderSvgToPng(MASTER_SVG, size, outPath);
    console.log(`Generated ${filename}`);
  }

  // Standard icon.png (256x256) for Electron BrowserWindow icon
  renderSvgToPng(MASTER_SVG, 256, path.join(ICONS_DIR, 'icon.png'));
  console.log('Generated icon.png');

  // System tray icons
  renderSvgToPng(TRAY_SVG, 24, path.join(ICONS_DIR, 'tray-icon.png'));
  renderSvgToPng(TRAY_SVG, 48, path.join(ICONS_DIR, 'tray-icon@2x.png'));
  console.log('Generated tray-icon.png & tray-icon@2x.png');
}

main();
