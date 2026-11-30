#!/usr/bin/env python3
"""Unit and installer tests for Arena AI Personal Browser."""

from __future__ import annotations

import os
import py_compile
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPO_DIR = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO_DIR / "src"))

from arena_core import (  # noqa: E402
    ARENA_HOME,
    ConfigStore,
    build_offline_html,
    is_arena_url,
    normalize_navigation_input,
    prepare_runtime_env,
    resolve_launch_url,
    unique_download_path,
)


class ArenaBrowserCoreTests(unittest.TestCase):
    def test_is_arena_url(self) -> None:
        self.assertTrue(is_arena_url("https://arena.ai"))
        self.assertTrue(is_arena_url("https://www.arena.ai/leaderboard"))
        self.assertTrue(is_arena_url("https://lmarena.ai/c/123"))
        self.assertTrue(is_arena_url("https://beta.arena.ai"))

        self.assertFalse(is_arena_url("https://evil-arena.ai"))
        self.assertFalse(is_arena_url("https://arena.ai.attacker.com"))
        self.assertFalse(is_arena_url("javascript:alert(1)"))

    def test_resolve_launch_url(self) -> None:
        self.assertEqual(resolve_launch_url(["arena-ai"]), ARENA_HOME)
        self.assertEqual(
            resolve_launch_url(["arena-ai"], saved_url="https://arena.ai/leaderboard"),
            "https://arena.ai/leaderboard",
        )
        self.assertEqual(
            resolve_launch_url(["arena-ai", "--new-chat"], saved_url="https://arena.ai/leaderboard"),
            ARENA_HOME,
        )
        self.assertEqual(
            resolve_launch_url(["arena-ai", "arena://leaderboard"]),
            "https://arena.ai/leaderboard",
        )

    def test_normalize_navigation_input(self) -> None:
        self.assertEqual(normalize_navigation_input(""), ARENA_HOME)
        self.assertEqual(normalize_navigation_input("leaderboard"), "https://arena.ai/leaderboard")
        self.assertEqual(normalize_navigation_input("/c/abc"), "https://arena.ai/c/abc")
        self.assertEqual(normalize_navigation_input("arena.ai/battle"), "https://arena.ai/battle")
        self.assertEqual(normalize_navigation_input("https://github.com"), "https://github.com")

    def test_unique_download_path(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            first = unique_download_path(tmp, "code.zip")
            self.assertEqual(first.name, "code.zip")
            first.write_bytes(b"123")

            second = unique_download_path(tmp, "code.zip")
            self.assertEqual(second.name, "code (1).zip")

    def test_config_store_persistence_and_recovery(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            store = ConfigStore(tmp)
            self.assertEqual(store.get("width"), 1280)
            store.update({"always_on_top": True, "zoom_level": 1.25})

            reloaded = ConfigStore(tmp)
            self.assertTrue(reloaded.get("always_on_top"))
            self.assertEqual(reloaded.get("zoom_level"), 1.25)

            (Path(tmp) / "settings.json").write_text("{corrupt", encoding="utf-8")
            recovered = ConfigStore(tmp)
            self.assertFalse(recovered.get("always_on_top"))

    def test_offline_html_escapes_url(self) -> None:
        html_doc = build_offline_html("https://arena.ai/chat?x=1&y=2")
        self.assertIn("https://arena.ai/chat?x=1&amp;y=2", html_doc)

    def test_prepare_runtime_env_sets_at_bridge(self) -> None:
        prepare_runtime_env()
        self.assertEqual(os.environ.get("NO_AT_BRIDGE"), "1")

    def test_all_python_sources_compile_cleanly(self) -> None:
        for src_file in (
            REPO_DIR / "src" / "arena_core.py",
            REPO_DIR / "src" / "arena_browser.py",
            REPO_DIR / "src" / "arena_qt_browser.py",
        ):
            py_compile.compile(str(src_file), doraise=True)

    def test_installer_and_cli_flags(self) -> None:
        ver_out = subprocess.check_output(
            ["bash", str(REPO_DIR / "bin" / "arena-ai"), "--version"], text=True
        )
        self.assertIn("2.0.0", ver_out)

        with tempfile.TemporaryDirectory() as fake_home:
            env = {
                **os.environ,
                "HOME": fake_home,
                "XDG_DATA_HOME": str(Path(fake_home) / ".local" / "share"),
                "XDG_CONFIG_HOME": str(Path(fake_home) / ".config"),
            }
            subprocess.check_call(
                ["bash", str(REPO_DIR / "install.sh"), "--skip-deps"], env=env
            )

            desktop_icon = Path(fake_home) / "Desktop" / "arena-ai.desktop"
            app_menu = Path(fake_home) / ".local" / "share" / "applications" / "arena-ai.desktop"
            cli_bin = Path(fake_home) / ".local" / "bin" / "arena-ai"

            self.assertTrue(desktop_icon.is_file())
            self.assertTrue(app_menu.is_file())
            self.assertTrue(cli_bin.exists())
            self.assertTrue(os.access(desktop_icon, os.X_OK))

            content = desktop_icon.read_text(encoding="utf-8")
            self.assertIn("Name=Arena AI", content)
            self.assertIn("StartupWMClass=arena-ai", content)
            self.assertIn("512x512.png", content)

            subprocess.check_call(
                ["bash", str(REPO_DIR / "uninstall.sh"), "--purge"], env=env
            )
            self.assertFalse(desktop_icon.exists())
            self.assertFalse(app_menu.exists())


if __name__ == "__main__":
    unittest.main()
