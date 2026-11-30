'use strict';

const ARENA_HOME = 'https://arena.ai';

const ARENA_HOSTS = new Set([
  'arena.ai',
  'www.arena.ai',
  'lmarena.ai',
  'www.lmarena.ai',
  'chat.lmsys.org',
]);

const AUTH_HOST_PATTERNS = [
  /^accounts\.google\.com$/i,
  /^([a-z0-9-]+\.)?googleusercontent\.com$/i,
  /^github\.com$/i,
  /^api\.github\.com$/i,
  /^appleid\.apple\.com$/i,
  /^([a-z0-9-]+\.)?auth0\.com$/i,
  /^([a-z0-9-]+\.)?clerk\.accounts\.dev$/i,
  /^clerk\.arena\.ai$/i,
  /^challenges\.cloudflare\.com$/i,
  /^discord\.com$/i,
  /^login\.microsoftonline\.com$/i,
];

function parseUrlSafe(rawUrl) {
  if (typeof rawUrl !== 'string' || !rawUrl.trim()) {
    return null;
  }
  try {
    return new URL(rawUrl);
  } catch {
    return null;
  }
}

function isArenaUrl(rawUrl) {
  const parsed = parseUrlSafe(rawUrl);
  if (!parsed || (parsed.protocol !== 'https:' && parsed.protocol !== 'http:')) {
    return false;
  }
  const host = parsed.hostname.toLowerCase();
  if (ARENA_HOSTS.has(host)) {
    return true;
  }
  return host.endsWith('.arena.ai') || host.endsWith('.lmarena.ai');
}

function isAuthUrl(rawUrl) {
  const parsed = parseUrlSafe(rawUrl);
  if (!parsed || parsed.protocol !== 'https:') {
    return false;
  }
  const host = parsed.hostname.toLowerCase();
  const pathname = parsed.pathname.toLowerCase();

  // GitHub should only stay in-app for login/session/oauth flows, not normal repo browsing
  if (host === 'github.com') {
    return (
      pathname.startsWith('/login') ||
      pathname.startsWith('/session') ||
      pathname.startsWith('/sessions') ||
      pathname.startsWith('/settings/connections')
    );
  }

  // Discord only for OAuth2 flows
  if (host === 'discord.com') {
    return pathname.startsWith('/oauth2');
  }

  return AUTH_HOST_PATTERNS.some((pattern) => pattern.test(host));
}

function isExternalProtocol(rawUrl) {
  const parsed = parseUrlSafe(rawUrl);
  if (!parsed) {
    return false;
  }
  return ['http:', 'https:', 'mailto:'].includes(parsed.protocol);
}

/**
 * Strips Electron and app-specific tokens from Chromium's User-Agent string
 * so Google OAuth, GitHub OAuth, and Cloudflare Turnstile treat the app
 * like a standard Linux Chrome browser.
 */
function buildCleanUserAgent(rawUserAgent) {
  const fallback =
    'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36';
  if (typeof rawUserAgent !== 'string' || !rawUserAgent.trim()) {
    return fallback;
  }
  return rawUserAgent
    .replace(/\s*Electron\/[^\s]+/gi, '')
    .replace(/\s*arena-ai\/[^\s]+/gi, '')
    .replace(/\s*Arena\s*AI\/[^\s]+/gi, '')
    .replace(/\s{2,}/g, ' ')
    .trim();
}

/**
 * Converts arena:// deep links or CLI arguments into a safe https://arena.ai URL.
 */
function resolveLaunchTarget(arg) {
  if (typeof arg !== 'string' || !arg.trim()) {
    return null;
  }
  const trimmed = arg.trim();
  if (trimmed.startsWith('arena://')) {
    const subPath = trimmed.slice('arena://'.length).replace(/^\/+/, '');
    return subPath ? `${ARENA_HOME}/${subPath}` : ARENA_HOME;
  }
  if (isArenaUrl(trimmed)) {
    return trimmed;
  }
  return null;
}

module.exports = {
  ARENA_HOME,
  isArenaUrl,
  isAuthUrl,
  isExternalProtocol,
  buildCleanUserAgent,
  resolveLaunchTarget,
};
