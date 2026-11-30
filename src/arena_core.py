#!/usr/bin/env python3
"""Core configuration, URL handling, and Linux environment helpers for Arena AI Browser."""

from __future__ import annotations

import copy
import glob
import html
import json
import os
import re
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

ARENA_HOME = "https://arena.ai"

ARENA_DOMAINS = {
    "arena.ai",
    "www.arena.ai",
    "lmarena.ai",
    "www.lmarena.ai",
    "chat.lmsys.org",
}

DEFAULT_SETTINGS: dict[str, Any] = {
    "width": 1280,
    "height": 840,
    "maximized": False,
    "zoom_level": 1.0,
    "always_on_top": False,
    "show_navbar": True,
    "remember_last_page": True,
    "last_url": ARENA_HOME,
}


def get_config_dir() -> Path:
    xdg = os.environ.get("XDG_CONFIG_HOME")
    base = Path(xdg) if xdg else Path.home() / ".config"
    return base / "arena-ai"


def get_data_dir() -> Path:
    xdg = os.environ.get("XDG_DATA_HOME")
    base = Path(xdg) if xdg else Path.home() / ".local" / "share"
    return base / "arena-ai"


class ConfigStore:
    """Atomic JSON configuration store for window geometry and browser preferences."""

    def __init__(self, config_dir: Path | str | None = None) -> None:
        self.config_dir = Path(config_dir) if config_dir else get_config_dir()
        self.file_path = self.config_dir / "settings.json"
        self.data: dict[str, Any] = self._load()

    def _load(self) -> dict[str, Any]:
        merged = copy.deepcopy(DEFAULT_SETTINGS)
        try:
            if self.file_path.is_file():
                parsed = json.loads(self.file_path.read_text(encoding="utf-8"))
                if isinstance(parsed, dict):
                    merged.update(parsed)
        except Exception:
            pass
        return merged

    def get(self, key: str, default: Any = None) -> Any:
        return self.data.get(key, default)

    def set(self, key: str, value: Any) -> None:
        self.data[key] = value
        self.save()

    def update(self, patch: dict[str, Any]) -> None:
        self.data.update(patch)
        self.save()

    def save(self) -> None:
        try:
            self.config_dir.mkdir(parents=True, exist_ok=True)
            tmp_path = self.file_path.with_suffix(".json.tmp")
            tmp_path.write_text(json.dumps(self.data, indent=2), encoding="utf-8")
            os.replace(tmp_path, self.file_path)
        except Exception:
            pass


def is_arena_url(raw_url: str | None) -> bool:
    if not raw_url or not isinstance(raw_url, str):
        return False
    try:
        parsed = urlparse(raw_url.strip())
    except Exception:
        return False
    if parsed.scheme not in ("https", "http"):
        return False
    host = (parsed.hostname or "").lower()
    if host in ARENA_DOMAINS:
        return True
    return host.endswith(".arena.ai") or host.endswith(".lmarena.ai")


def resolve_launch_url(argv: list[str], saved_url: str | None = None, remember: bool = True) -> str:
    """Resolve CLI arguments (arena://, --new-chat, https://...) or saved Arena URL."""
    for arg in argv[1:]:
        if arg == "--new-chat":
            return ARENA_HOME
        if arg.startswith("-"):
            continue
        if arg.startswith("arena://"):
            sub = arg[len("arena://") :].lstrip("/")
            return f"{ARENA_HOME}/{sub}" if sub else ARENA_HOME
        if arg.startswith(("https://", "http://")):
            return arg
    if remember and saved_url and is_arena_url(saved_url):
        return saved_url
    return ARENA_HOME


def normalize_navigation_input(raw_text: str) -> str:
    """Turn address-bar input into a navigable URL, defaulting bare paths to arena.ai."""
    text = (raw_text or "").strip()
    if not text:
        return ARENA_HOME
    if text.startswith(("https://", "http://")):
        return text
    if text.startswith("arena://"):
        sub = text[len("arena://") :].lstrip("/")
        return f"{ARENA_HOME}/{sub}" if sub else ARENA_HOME
    if text.startswith("/"):
        return f"{ARENA_HOME}{text}"
    # Domain-like input such as arena.ai/leaderboard or github.com/...
    if "." in text and " " not in text:
        return f"https://{text}"
    # Bare Arena section name (e.g. "leaderboard")
    clean = text.lstrip("/")
    return f"{ARENA_HOME}/{clean}"


def unique_download_path(downloads_dir: Path | str, suggested_name: str | None) -> Path:
    """Return a non-colliding file path inside downloads_dir."""
    folder = Path(downloads_dir)
    folder.mkdir(parents=True, exist_ok=True)

    raw_name = os.path.basename((suggested_name or "").strip()) or "arena-download"
    safe_name = re.sub(r"[\x00-\x1f/\\]+", "_", raw_name).strip(" .") or "arena-download"

    candidate = folder / safe_name
    if not candidate.exists():
        return candidate

    stem = candidate.stem
    suffix = candidate.suffix
    counter = 1
    while True:
        numbered = folder / f"{stem} ({counter}){suffix}"
        if not numbered.exists():
            return numbered
        counter += 1


def detect_x11_display() -> str | None:
    """Find an active X11 socket if DISPLAY was not exported in a terminal session."""
    sockets = sorted(glob.glob("/tmp/.X11-unix/X*"))
    for sock in sockets:
        num = os.path.basename(sock)[1:]
        if num.isdigit():
            return f":{num}"
    return None


def is_proot_or_container() -> bool:
    if any(
        os.environ.get(k)
        for k in ("PROOT_TMP_DIR", "PROOT_PID_FILE", "TERMUX_VERSION", "CONTAINER")
    ):
        return True
    if os.path.exists("/.dockerenv") or os.path.exists("/run/.containerenv"):
        return True
    # Check tracer/proot signature in /proc/self/status if readable
    try:
        status = Path("/proc/self/status").read_text(encoding="utf-8", errors="ignore")
        for line in status.splitlines():
            if line.startswith("TracerPid:"):
                pid = int(line.split(":", 1)[1].strip())
                if pid > 0:
                    return True
    except Exception:
        pass
    return False


def prepare_runtime_env() -> dict[str, str]:
    """Configure environment variables so WebKit2GTK and QtWebEngine run cleanly on root/PRoot/VNC/Wayland."""
    applied: dict[str, str] = {}

    def set_default(key: str, val: str) -> None:
        if key not in os.environ:
            os.environ[key] = val
            applied[key] = val

    set_default("NO_AT_BRIDGE", "1")

    # Auto-attach to active X11 display when launched from a root shell without $DISPLAY
    if not os.environ.get("DISPLAY") and not os.environ.get("WAYLAND_DISPLAY"):
        detected = detect_x11_display()
        if detected:
            set_default("DISPLAY", detected)

    is_root = hasattr(os, "geteuid") and os.geteuid() == 0
    in_sandbox_restricted_env = is_root or is_proot_or_container()

    if in_sandbox_restricted_env:
        set_default("WEBKIT_DISABLE_SANDBOX_THIS_IS_DANGEROUS", "1")
        set_default("QTWEBENGINE_DISABLE_SANDBOX", "1")
        existing_flags = os.environ.get("QTWEBENGINE_CHROMIUM_FLAGS", "")
        if "--no-sandbox" not in existing_flags:
            os.environ["QTWEBENGINE_CHROMIUM_FLAGS"] = (
                f"{existing_flags} --no-sandbox --disable-dev-shm-usage --disable-gpu-sandbox"
            ).strip()
            applied["QTWEBENGINE_CHROMIUM_FLAGS"] = os.environ["QTWEBENGINE_CHROMIUM_FLAGS"]

    # Disable DMA-BUF renderer on VNC / Xvfb / Termux-X11 / software Mesa without DRI render node
    has_dri_render = os.path.exists("/dev/dri/renderD128") and os.access(
        "/dev/dri/renderD128", os.R_OK | os.W_OK
    )
    if not has_dri_render or in_sandbox_restricted_env:
        set_default("WEBKIT_DISABLE_DMABUF_RENDERER", "1")

    return applied


def build_offline_html(target_url: str = ARENA_HOME) -> str:
    safe_url = html.escape(target_url if target_url.startswith(("https://", "http://")) else ARENA_HOME, quote=True)
    return f"""<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Arena AI — Waiting for Connection</title>
  <style>
    * {{ box-sizing: border-box; margin: 0; padding: 0; }}
    body {{
      min-height: 100vh;
      display: flex;
      align-items: center;
      justify-content: center;
      background: radial-gradient(circle at 50% 32%, #181e30 0%, #0b0d14 65%, #07080d 100%);
      color: #f1f5f9;
      font-family: -apple-system, BlinkMacSystemFont, "Inter", "Segoe UI", Ubuntu, sans-serif;
      padding: 24px;
    }}
    .card {{
      max-width: 420px;
      width: 100%;
      background: rgba(20, 25, 38, 0.92);
      border: 1px solid rgba(148, 163, 184, 0.18);
      border-radius: 18px;
      padding: 34px 30px;
      text-align: center;
      box-shadow: 0 22px 55px rgba(0, 0, 0, 0.55);
    }}
    .badge {{
      width: 60px;
      height: 60px;
      border-radius: 16px;
      margin: 0 auto 18px;
      background: linear-gradient(135deg, #1e2538, #0f131f);
      border: 1px solid rgba(56, 189, 248, 0.35);
      display: flex;
      align-items: center;
      justify-content: center;
      font-size: 28px;
      font-weight: 800;
      color: #ffffff;
    }}
    h1 {{ font-size: 1.3rem; margin-bottom: 10px; color: #ffffff; }}
    p {{ font-size: 0.92rem; line-height: 1.55; color: #94a3b8; margin-bottom: 22px; }}
    a.btn {{
      display: inline-block;
      text-decoration: none;
      border-radius: 10px;
      padding: 11px 22px;
      font-size: 0.92rem;
      font-weight: 600;
      background: linear-gradient(135deg, #6366f1 0%, #38bdf8 100%);
      color: #ffffff;
    }}
    .hint {{ margin-top: 16px; font-size: 0.78rem; color: #64748b; }}
  </style>
</head>
<body>
  <div class="card">
    <div class="badge">A</div>
    <h1>Unable to Reach Arena.ai</h1>
    <p>Check your internet connection. Arena AI Browser will automatically retry connecting in a few seconds.</p>
    <a class="btn" href="{safe_url}">Reconnect Now</a>
    <div class="hint">Retrying automatically…</div>
  </div>
  <script>
    setTimeout(function() {{
      window.location.href = "{safe_url}";
    }}, 5000);
  </script>
</body>
</html>"""
