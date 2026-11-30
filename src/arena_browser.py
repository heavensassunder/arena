#!/usr/bin/env python3
"""Arena AI Personal Browser — Standalone Linux GTK3 + WebKit2GTK Desktop App."""

from __future__ import annotations

import os
import sys
from pathlib import Path
from urllib.parse import urlparse

from arena_core import (
    ARENA_HOME,
    ConfigStore,
    build_offline_html,
    get_data_dir,
    is_arena_url,
    normalize_navigation_input,
    prepare_runtime_env,
    resolve_launch_url,
    unique_download_path,
)

# Must run BEFORE importing Gtk / WebKit2 so sandbox & DMABUF flags apply
prepare_runtime_env()

import gi  # noqa: E402

gi.require_version("Gtk", "3.0")
gi.require_version("Gdk", "3.0")

_WEBKIT_LOADED = False
for _wk_ver in ("4.1", "4.0"):
    try:
        gi.require_version("WebKit2", _wk_ver)
        _WEBKIT_LOADED = True
        break
    except ValueError:
        continue

if not _WEBKIT_LOADED:
    raise ImportError("WebKit2 (4.1 or 4.0) GI bindings are not installed.")

from gi.repository import Gdk, GdkPixbuf, Gio, GLib, Gtk, Pango, WebKit2  # noqa: E402

APP_DIR = Path(__file__).resolve().parent.parent
ICON_256 = APP_DIR / "assets" / "icons" / "256x256.png"
ICON_32 = APP_DIR / "assets" / "icons" / "32x32.png"

APP_CSS = b"""
window.arena-window {
    background-color: #0b0d14;
    color: #e2e8f0;
}
.arena-navbar {
    background-color: #0e111a;
    border-bottom: 1px solid #1e2536;
    padding: 4px 8px;
}
.arena-nav-btn {
    background: transparent;
    border: 1px solid transparent;
    border-radius: 7px;
    color: #cbd5e1;
    padding: 4px 8px;
    min-height: 26px;
    min-width: 28px;
    box-shadow: none;
}
.arena-nav-btn:hover {
    background-color: #1b2234;
    color: #ffffff;
}
.arena-nav-btn:disabled {
    color: #475569;
}
.arena-nav-btn.active-toggle {
    background-color: rgba(56, 189, 248, 0.18);
    border-color: rgba(56, 189, 248, 0.45);
    color: #38bdf8;
}
.arena-url-entry {
    background-color: #151a28;
    border: 1px solid #232c42;
    border-radius: 8px;
    color: #e2e8f0;
    caret-color: #38bdf8;
    padding: 3px 10px;
    min-height: 26px;
    font-size: 13px;
}
.arena-url-entry:focus {
    border-color: #38bdf8;
    background-color: #111624;
}
.arena-progress trough {
    min-height: 2px;
    background-color: transparent;
    border: none;
}
.arena-progress progress {
    min-height: 2px;
    background-color: #38bdf8;
    border: none;
}
.arena-notebook header {
    background-color: #090c12;
    border-bottom: 1px solid #1b2234;
    padding: 2px 6px 0 6px;
}
.arena-notebook tab {
    background-color: #111623;
    border: 1px solid #1c2438;
    border-bottom: none;
    border-radius: 7px 7px 0 0;
    padding: 3px 8px;
    margin-right: 4px;
    color: #94a3b8;
}
.arena-notebook tab:checked {
    background-color: #1a2133;
    color: #ffffff;
    border-color: #2c3957;
}
.arena-subbar {
    background-color: #111623;
    border-top: 1px solid #1e2536;
    padding: 5px 10px;
    color: #e2e8f0;
}
"""


def _safe_set_property(obj: object, prop_name: str, value: object) -> None:
    try:
        obj.set_property(prop_name, value)  # type: ignore[attr-defined]
    except Exception:
        pass


class ArenaBrowserWindow(Gtk.ApplicationWindow):
    """Dedicated standalone personal browser window for Arena.ai."""

    def __init__(self, app: Gtk.Application, store: ConfigStore, initial_url: str) -> None:
        super().__init__(application=app, title="Arena AI")
        self.store = store
        self.is_fullscreen = False
        self._updating_url_bar = False

        self.get_style_context().add_class("arena-window")
        self.set_wmclass("arena-ai", "Arena AI")
        self.set_role("arena-ai-browser")

        width = max(520, int(self.store.get("width", 1280)))
        height = max(440, int(self.store.get("height", 840)))
        self.set_default_size(width, height)
        self.set_position(Gtk.WindowPosition.CENTER)

        if ICON_256.is_file():
            try:
                Gtk.Window.set_default_icon_from_file(str(ICON_256))
                self.set_icon_from_file(str(ICON_256))
            except Exception:
                pass

        if bool(self.store.get("maximized", False)):
            self.maximize()

        self.always_on_top = bool(self.store.get("always_on_top", False))
        if self.always_on_top:
            self.set_keep_above(True)

        self.web_context = self._create_web_context()
        self.web_settings = self._create_web_settings()

        self._build_ui()
        self._bind_shortcuts()

        self.connect("configure-event", self._on_configure_event)
        self.connect("window-state-event", self._on_window_state_event)
        self.connect("delete-event", self._on_delete_event)

        self.open_tab(initial_url, switch_to=True)

    def _create_web_context(self) -> WebKit2.WebContext:
        profile_root = get_data_dir() / "profile"
        data_dir = profile_root / "data"
        cache_dir = profile_root / "cache"
        data_dir.mkdir(parents=True, exist_ok=True)
        cache_dir.mkdir(parents=True, exist_ok=True)

        ctx = None
        try:
            data_manager = WebKit2.WebsiteDataManager(
                base_data_directory=str(data_dir),
                base_cache_directory=str(cache_dir),
            )
            ctx = WebKit2.WebContext.new_with_website_data_manager(data_manager)
        except Exception:
            ctx = WebKit2.WebContext.get_default()

        try:
            cookie_mgr = ctx.get_cookie_manager()
            cookies_db = profile_root / "cookies.sqlite"
            cookie_mgr.set_persistent_storage(
                str(cookies_db), WebKit2.CookiePersistentStorage.SQLITE
            )
            cookie_mgr.set_accept_policy(WebKit2.CookieAcceptPolicy.ALWAYS)
        except Exception:
            pass

        try:
            ctx.set_cache_model(WebKit2.CacheModel.WEB_BROWSER)
        except Exception:
            pass

        ctx.connect("download-started", self._on_download_started)
        return ctx

    def _create_web_settings(self) -> WebKit2.Settings:
        settings = WebKit2.Settings()
        props = {
            "enable-javascript": True,
            "javascript-can-open-windows-automatically": True,
            "javascript-can-access-clipboard": True,
            "enable-webgl": True,
            "enable-smooth-scrolling": True,
            "enable-developer-extras": True,
            "enable-page-cache": True,
            "enable-html5-database": True,
            "enable-html5-local-storage": True,
            "enable-media-stream": True,
            "enable-mediasource": True,
            "enable-site-specific-quirks": True,
        }
        for key, val in props.items():
            _safe_set_property(settings, key, val)

        try:
            settings.set_user_agent_with_application_details("Version/17.6", "Safari/605.1.15")
        except Exception:
            pass
        return settings

    def _build_ui(self) -> None:
        root_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=0)
        self.add(root_box)

        # Compact Personal Browser Bar
        self.navbar = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=5)
        self.navbar.get_style_context().add_class("arena-navbar")

        if ICON_32.is_file():
            try:
                pix = GdkPixbuf.Pixbuf.new_from_file_at_scale(str(ICON_32), 20, 20, True)
                brand_img = Gtk.Image.new_from_pixbuf(pix)
                brand_img.set_margin_start(4)
                brand_img.set_margin_end(4)
                self.navbar.pack_start(brand_img, False, False, 0)
            except Exception:
                pass

        self.back_btn = self._make_nav_button("‹", "Back (Alt+Left)", self._on_back)
        self.fwd_btn = self._make_nav_button("›", "Forward (Alt+Right)", self._on_forward)
        self.reload_btn = self._make_nav_button("↻", "Reload (Ctrl+R)", self._on_reload)
        self.home_btn = self._make_nav_button("⌂", "Arena Home / New Chat (Ctrl+N)", self._on_home)

        self.navbar.pack_start(self.back_btn, False, False, 0)
        self.navbar.pack_start(self.fwd_btn, False, False, 0)
        self.navbar.pack_start(self.reload_btn, False, False, 0)
        self.navbar.pack_start(self.home_btn, False, False, 0)

        self.url_entry = Gtk.Entry()
        self.url_entry.get_style_context().add_class("arena-url-entry")
        self.url_entry.set_placeholder_text("https://arena.ai")
        self.url_entry.connect("activate", self._on_url_activate)
        self.navbar.pack_start(self.url_entry, True, True, 4)

        self.new_tab_btn = self._make_nav_button("+", "New Arena Tab (Ctrl+T)", lambda *_: self.open_tab(ARENA_HOME))
        self.find_btn = self._make_nav_button("⌕", "Find in Page (Ctrl+F)", lambda *_: self.toggle_find_bar())
        self.pin_btn = self._make_nav_button("📌", "Always on Top (Ctrl+Shift+T)", lambda *_: self.toggle_always_on_top())
        self.immersive_btn = self._make_nav_button(
            "▢", "Toggle Immersive App View (Ctrl+Shift+B)", lambda *_: self.toggle_navbar()
        )
        if self.always_on_top:
            self.pin_btn.get_style_context().add_class("active-toggle")

        self.navbar.pack_end(self.immersive_btn, False, False, 0)
        self.navbar.pack_end(self.pin_btn, False, False, 0)
        self.navbar.pack_end(self.find_btn, False, False, 0)
        self.navbar.pack_end(self.new_tab_btn, False, False, 0)

        root_box.pack_start(self.navbar, False, False, 0)

        # Slim Loading Progress Bar
        self.progress_bar = Gtk.ProgressBar()
        self.progress_bar.get_style_context().add_class("arena-progress")
        self.progress_bar.set_no_show_all(True)
        root_box.pack_start(self.progress_bar, False, False, 0)

        # Tabbed WebView Container (tab bar hidden when single tab is open!)
        self.notebook = Gtk.Notebook()
        self.notebook.get_style_context().add_class("arena-notebook")
        self.notebook.set_scrollable(True)
        self.notebook.set_show_border(False)
        self.notebook.set_show_tabs(False)
        self.notebook.connect("switch-page", self._on_tab_switched)
        root_box.pack_start(self.notebook, True, True, 0)

        # Find-in-page Bar
        self.find_bar = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        self.find_bar.get_style_context().add_class("arena-subbar")
        self.find_bar.set_no_show_all(True)

        find_lbl = Gtk.Label(label="Find:")
        self.find_entry = Gtk.Entry()
        self.find_entry.get_style_context().add_class("arena-url-entry")
        self.find_entry.set_placeholder_text("Search conversation…")
        self.find_entry.connect("changed", self._on_find_changed)
        self.find_entry.connect("activate", lambda *_: self._find_step(forward=True))
        self.find_entry.connect("key-press-event", self._on_find_key_press)

        prev_btn = self._make_nav_button("▲", "Previous (Shift+Enter)", lambda *_: self._find_step(forward=False))
        next_btn = self._make_nav_button("▼", "Next (Enter)", lambda *_: self._find_step(forward=True))
        close_find_btn = self._make_nav_button("✕", "Close (Esc)", lambda *_: self.hide_find_bar())

        self.find_bar.pack_start(find_lbl, False, False, 2)
        self.find_bar.pack_start(self.find_entry, False, False, 0)
        self.find_bar.pack_start(prev_btn, False, False, 0)
        self.find_bar.pack_start(next_btn, False, False, 0)
        self.find_bar.pack_end(close_find_btn, False, False, 0)
        root_box.pack_start(self.find_bar, False, False, 0)

        # Download Status Bar
        self.status_bar = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        self.status_bar.get_style_context().add_class("arena-subbar")
        self.status_bar.set_no_show_all(True)
        self.status_label = Gtk.Label(label="")
        self.status_label.set_xalign(0.0)
        self.status_label.set_ellipsize(Pango.EllipsizeMode.MIDDLE)
        dismiss_status_btn = self._make_nav_button("✕", "Dismiss", lambda *_: self.status_bar.hide())
        self.status_bar.pack_start(self.status_label, True, True, 4)
        self.status_bar.pack_end(dismiss_status_btn, False, False, 0)
        root_box.pack_start(self.status_bar, False, False, 0)

        self.show_all()
        if not bool(self.store.get("show_navbar", True)):
            self.navbar.hide()

    def _make_nav_button(self, text: str, tooltip: str, callback: object) -> Gtk.Button:
        btn = Gtk.Button(label=text)
        btn.set_tooltip_text(tooltip)
        btn.get_style_context().add_class("arena-nav-btn")
        btn.connect("clicked", callback)
        return btn

    def _bind_shortcuts(self) -> None:
        self.connect("key-press-event", self._on_window_key_press)

    def _on_window_key_press(self, _widget: Gtk.Widget, event: Gdk.EventKey) -> bool:
        state = event.state & Gtk.accelerator_get_default_mod_mask()
        ctrl = bool(state & Gdk.ModifierType.CONTROL_MASK)
        shift = bool(state & Gdk.ModifierType.SHIFT_MASK)
        alt = bool(state & Gdk.ModifierType.MOD1_MASK)
        key = Gdk.keyval_to_lower(event.keyval)

        if event.keyval == Gdk.KEY_F11:
            self.toggle_fullscreen()
            return True
        if event.keyval == Gdk.KEY_F5:
            self._on_reload()
            return True
        if event.keyval == Gdk.KEY_Escape and self.find_bar.get_visible():
            self.hide_find_bar()
            return True

        if alt and not ctrl:
            if event.keyval == Gdk.KEY_Left:
                self._on_back()
                return True
            if event.keyval == Gdk.KEY_Right:
                self._on_forward()
                return True

        if ctrl and shift:
            if key == Gdk.KEY_b:
                self.toggle_navbar()
                return True
            if key == Gdk.KEY_t:
                self.toggle_always_on_top()
                return True
            if key == Gdk.KEY_r:
                view = self.current_webview()
                if view:
                    view.reload_bypass_cache()
                return True
            if key == Gdk.KEY_i:
                view = self.current_webview()
                if view:
                    try:
                        view.get_inspector().show()
                    except Exception:
                        pass
                return True

        if ctrl and not shift:
            if key == Gdk.KEY_n:
                self._on_home()
                return True
            if key == Gdk.KEY_t:
                self.open_tab(ARENA_HOME, switch_to=True)
                return True
            if key == Gdk.KEY_w:
                self.close_current_tab()
                return True
            if key == Gdk.KEY_r:
                self._on_reload()
                return True
            if key == Gdk.KEY_f:
                self.toggle_find_bar()
                return True
            if key == Gdk.KEY_l:
                if not self.navbar.get_visible():
                    self.navbar.show()
                self.url_entry.grab_focus()
                self.url_entry.select_region(0, -1)
                return True
            if key in (Gdk.KEY_plus, Gdk.KEY_equal, Gdk.KEY_KP_Add):
                self.adjust_zoom(0.1)
                return True
            if key in (Gdk.KEY_minus, Gdk.KEY_KP_Subtract):
                self.adjust_zoom(-0.1)
                return True
            if key in (Gdk.KEY_0, Gdk.KEY_KP_0):
                self.adjust_zoom(0.0, reset=True)
                return True
            if key == Gdk.KEY_q:
                self.close()
                return True

        return False

    def _create_webview(self, related_view: WebKit2.WebView | None = None) -> WebKit2.WebView:
        if related_view is not None:
            view = WebKit2.WebView.new_with_related_view(related_view)
            view.set_settings(self.web_settings)
        else:
            view = WebKit2.WebView.new_with_context(self.web_context)
            view.set_settings(self.web_settings)

        # Dark obsidian canvas background so there is never a white flash on load
        try:
            view.set_background_color(Gdk.RGBA(0.043, 0.051, 0.078, 1.0))
        except Exception:
            pass

        saved_zoom = float(self.store.get("zoom_level", 1.0))
        try:
            view.set_zoom_level(saved_zoom)
        except Exception:
            pass

        view.connect("notify::uri", self._on_view_uri_changed)
        view.connect("notify::title", self._on_view_title_changed)
        view.connect("notify::estimated-load-progress", self._on_view_progress)
        view.connect("load-changed", self._on_view_load_changed)
        view.connect("load-failed", self._on_view_load_failed)
        view.connect("create", self._on_view_create_popup)
        view.connect("decide-policy", self._on_view_decide_policy)
        view.connect("permission-request", self._on_view_permission_request)
        view.connect("close", self._on_view_close_requested)
        return view

    def open_tab(
        self,
        url: str | None = ARENA_HOME,
        switch_to: bool = True,
        related_view: WebKit2.WebView | None = None,
    ) -> WebKit2.WebView:
        view = self._create_webview(related_view=related_view)
        view.show()

        tab_box = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        tab_label = Gtk.Label(label="Arena AI")
        tab_label.set_width_chars(16)
        tab_label.set_max_width_chars(24)
        tab_label.set_ellipsize(Pango.EllipsizeMode.END)
        tab_label.set_xalign(0.0)

        close_btn = Gtk.Button(label="×")
        close_btn.set_relief(Gtk.ReliefStyle.NONE)
        close_btn.connect("clicked", lambda *_: self._close_webview_tab(view))

        tab_box.pack_start(tab_label, True, True, 0)
        tab_box.pack_start(close_btn, False, False, 0)
        tab_box.show_all()

        view._tab_label = tab_label  # type: ignore[attr-defined]

        page_idx = self.notebook.append_page(view, tab_box)
        self.notebook.set_tab_reorderable(view, True)
        self._update_tab_bar_visibility()

        if switch_to:
            self.notebook.set_current_page(page_idx)

        if url:
            view.load_uri(url)

        return view

    def _close_webview_tab(self, view: WebKit2.WebView) -> None:
        idx = self.notebook.page_num(view)
        if idx == -1:
            return
        if self.notebook.get_n_pages() <= 1:
            view.load_uri(ARENA_HOME)
            return
        self.notebook.remove_page(idx)
        view.destroy()
        self._update_tab_bar_visibility()

    def close_current_tab(self) -> None:
        view = self.current_webview()
        if view:
            self._close_webview_tab(view)

    def _update_tab_bar_visibility(self) -> None:
        self.notebook.set_show_tabs(self.notebook.get_n_pages() > 1)

    def current_webview(self) -> WebKit2.WebView | None:
        idx = self.notebook.get_current_page()
        if idx < 0:
            return None
        return self.notebook.get_nth_page(idx)  # type: ignore[return-value]

    def _sync_controls_from_view(self, view: WebKit2.WebView | None) -> None:
        if not view:
            return
        self.back_btn.set_sensitive(view.can_go_back())
        self.fwd_btn.set_sensitive(view.can_go_forward())

        uri = view.get_uri() or ""
        if uri and not uri.startswith("about:"):
            self._updating_url_bar = True
            self.url_entry.set_text(uri)
            self._updating_url_bar = False
            if is_arena_url(uri):
                self.store.set("last_url", uri)

        title = view.get_title() or "Arena AI"
        self.set_title(title if "Arena" in title else f"{title} — Arena AI")

    # --- Browser actions ---

    def _on_back(self, *_args: object) -> None:
        view = self.current_webview()
        if view and view.can_go_back():
            view.go_back()

    def _on_forward(self, *_args: object) -> None:
        view = self.current_webview()
        if view and view.can_go_forward():
            view.go_forward()

    def _on_reload(self, *_args: object) -> None:
        view = self.current_webview()
        if view:
            if view.is_loading():
                view.stop_loading()
            else:
                view.reload()

    def _on_home(self, *_args: object) -> None:
        view = self.current_webview()
        if view:
            view.load_uri(ARENA_HOME)

    def _on_url_activate(self, entry: Gtk.Entry) -> None:
        if self._updating_url_bar:
            return
        target = normalize_navigation_input(entry.get_text())
        view = self.current_webview()
        if view:
            view.load_uri(target)
            view.grab_focus()

    def adjust_zoom(self, delta: float, reset: bool = False) -> None:
        view = self.current_webview()
        if not view:
            return
        current = view.get_zoom_level()
        next_zoom = 1.0 if reset else max(0.5, min(2.5, round(current + delta, 2)))
        for i in range(self.notebook.get_n_pages()):
            page_view = self.notebook.get_nth_page(i)
            if page_view:
                page_view.set_zoom_level(next_zoom)
        self.store.set("zoom_level", next_zoom)

    def toggle_always_on_top(self) -> None:
        self.always_on_top = not self.always_on_top
        self.set_keep_above(self.always_on_top)
        ctx = self.pin_btn.get_style_context()
        if self.always_on_top:
            ctx.add_class("active-toggle")
        else:
            ctx.remove_class("active-toggle")
        self.store.set("always_on_top", self.always_on_top)

    def toggle_navbar(self) -> None:
        visible = not self.navbar.get_visible()
        self.navbar.set_visible(visible)
        self.store.set("show_navbar", visible)

    def toggle_fullscreen(self) -> None:
        if self.is_fullscreen:
            self.unfullscreen()
        else:
            self.fullscreen()

    # --- Find in page ---

    def toggle_find_bar(self) -> None:
        if self.find_bar.get_visible() and self.find_entry.has_focus():
            self.hide_find_bar()
        else:
            self.find_bar.show()
            self.find_bar.show_all()
            self.find_entry.grab_focus()
            self.find_entry.select_region(0, -1)
            self._on_find_changed(self.find_entry)

    def hide_find_bar(self) -> None:
        self.find_bar.hide()
        view = self.current_webview()
        if view:
            view.get_find_controller().search_finish()
            view.grab_focus()

    def _on_find_changed(self, entry: Gtk.Entry) -> None:
        view = self.current_webview()
        if not view:
            return
        ctrl = view.get_find_controller()
        query = entry.get_text()
        if not query:
            ctrl.search_finish()
            return
        opts = WebKit2.FindOptions.CASE_INSENSITIVE | WebKit2.FindOptions.WRAP_AROUND
        ctrl.search(query, opts, 1000)

    def _find_step(self, forward: bool = True) -> None:
        view = self.current_webview()
        if not view or not self.find_entry.get_text():
            return
        ctrl = view.get_find_controller()
        if forward:
            ctrl.search_next()
        else:
            ctrl.search_previous()

    def _on_find_key_press(self, _entry: Gtk.Entry, event: Gdk.EventKey) -> bool:
        if event.keyval == Gdk.KEY_Escape:
            self.hide_find_bar()
            return True
        if event.keyval in (Gdk.KEY_Return, Gdk.KEY_KP_Enter):
            shift = bool(event.state & Gdk.ModifierType.SHIFT_MASK)
            self._find_step(forward=not shift)
            return True
        return False

    # --- WebKit2 signals ---

    def _on_tab_switched(self, _notebook: Gtk.Notebook, page: Gtk.Widget, _page_num: int) -> None:
        if isinstance(page, WebKit2.WebView):
            self._sync_controls_from_view(page)

    def _on_view_uri_changed(self, view: WebKit2.WebView, _pspec: object) -> None:
        if view is self.current_webview():
            self._sync_controls_from_view(view)

    def _on_view_title_changed(self, view: WebKit2.WebView, _pspec: object) -> None:
        title = view.get_title() or "Arena AI"
        lbl = getattr(view, "_tab_label", None)
        if lbl is not None:
            lbl.set_text(title)
        if view is self.current_webview():
            self._sync_controls_from_view(view)

    def _on_view_progress(self, view: WebKit2.WebView, _pspec: object) -> None:
        if view is not self.current_webview():
            return
        progress = view.get_estimated_load_progress()
        if 0.0 < progress < 1.0:
            self.progress_bar.set_fraction(progress)
            self.progress_bar.show()
        else:
            self.progress_bar.hide()

    def _on_view_load_changed(self, view: WebKit2.WebView, load_event: WebKit2.LoadEvent) -> None:
        if view is self.current_webview():
            if load_event == WebKit2.LoadEvent.STARTED:
                self.reload_btn.set_label("✕")
                self.progress_bar.set_fraction(0.12)
                self.progress_bar.show()
            elif load_event == WebKit2.LoadEvent.FINISHED:
                self.reload_btn.set_label("↻")
                self.progress_bar.hide()
            self._sync_controls_from_view(view)

    def _on_view_load_failed(
        self,
        view: WebKit2.WebView,
        _load_event: WebKit2.LoadEvent,
        failing_uri: str,
        error: GLib.Error,
    ) -> bool:
        # Ignore cancelled navigations (e.g. fast SPA redirects / OAuth handoffs)
        if error and getattr(error, "code", 0) == 302:
            return False
        if failing_uri and failing_uri.startswith(("https://", "http://")):
            view.load_html(build_offline_html(failing_uri), ARENA_HOME)
            return True
        return False

    def _on_view_create_popup(
        self, view: WebKit2.WebView, navigation_action: WebKit2.NavigationAction
    ) -> WebKit2.WebView:
        req = navigation_action.get_request()
        uri = req.get_uri() if req else None
        # Create related WebView to preserve window.opener for Google/GitHub OAuth popups
        return self.open_tab(url=uri, switch_to=True, related_view=view)

    def _on_view_decide_policy(
        self,
        view: WebKit2.WebView,
        decision: WebKit2.PolicyDecision,
        decision_type: WebKit2.PolicyDecisionType,
    ) -> bool:
        if decision_type == WebKit2.PolicyDecisionType.NEW_WINDOW_ACTION:
            nav_action = decision.get_navigation_action()  # type: ignore[attr-defined]
            req = nav_action.get_request() if nav_action else None
            uri = req.get_uri() if req else None
            if uri:
                self.open_tab(url=uri, switch_to=True, related_view=view)
                decision.ignore()
                return True
        return False

    def _on_view_permission_request(
        self, _view: WebKit2.WebView, request: WebKit2.PermissionRequest
    ) -> bool:
        req_type = type(request).__name__
        if any(
            allowed in req_type
            for allowed in ("Notification", "Clipboard", "MediaKey", "UserMedia", "WebsiteData")
        ):
            request.allow()
            return True
        return False

    def _on_view_close_requested(self, view: WebKit2.WebView) -> None:
        if self.notebook.get_n_pages() > 1:
            self._close_webview_tab(view)

    # --- Downloads ---

    def _on_download_started(self, _ctx: WebKit2.WebContext, download: WebKit2.Download) -> None:
        download.connect("decide-destination", self._on_download_decide_destination)
        download.connect("finished", self._on_download_finished)
        download.connect("failed", self._on_download_failed)

    def _on_download_decide_destination(
        self, download: WebKit2.Download, suggested_filename: str
    ) -> bool:
        downloads_dir = Path.home() / "Downloads"
        dest_path = unique_download_path(downloads_dir, suggested_filename)
        download._dest_path = dest_path  # type: ignore[attr-defined]
        download.set_destination(dest_path.as_uri())
        self._show_status(f"Downloading {dest_path.name}…")
        return True

    def _on_download_finished(self, download: WebKit2.Download) -> None:
        dest = getattr(download, "_dest_path", None)
        if dest:
            self._show_status(f"Saved to {dest}")

    def _on_download_failed(self, _download: WebKit2.Download, _error: object) -> None:
        self._show_status("Download interrupted.")

    def _show_status(self, message: str) -> None:
        self.status_label.set_text(message)
        self.status_bar.show()
        self.status_bar.show_all()

    # --- Window state persistence ---

    def _on_configure_event(self, _widget: Gtk.Widget, _event: Gdk.EventConfigure) -> bool:
        if not self.is_maximized() and not self.is_fullscreen:
            w, h = self.get_size()
            if w >= 400 and h >= 350:
                self.store.data["width"] = w
                self.store.data["height"] = h
        return False

    def _on_window_state_event(
        self, _widget: Gtk.Widget, event: Gdk.EventWindowState
    ) -> bool:
        self.is_fullscreen = bool(event.new_window_state & Gdk.WindowState.FULLSCREEN)
        is_max = bool(event.new_window_state & Gdk.WindowState.MAXIMIZED)
        self.store.data["maximized"] = is_max
        return False

    def _on_delete_event(self, *_args: object) -> bool:
        self.store.save()
        return False


class ArenaApplication(Gtk.Application):
    def __init__(self, argv: list[str]) -> None:
        has_dbus = bool(os.environ.get("DBUS_SESSION_BUS_ADDRESS"))
        flags = Gio.ApplicationFlags.HANDLES_COMMAND_LINE
        if not has_dbus:
            flags |= Gio.ApplicationFlags.NON_UNIQUE

        super().__init__(application_id="ai.arena.browser", flags=flags)
        self._initial_argv = argv
        self.store = ConfigStore()
        self.main_window: ArenaBrowserWindow | None = None

    def do_startup(self) -> None:
        Gtk.Application.do_startup(self)
        GLib.set_prgname("arena-ai")
        GLib.set_application_name("Arena AI")

        screen = Gdk.Screen.get_default()
        if screen is not None:
            provider = Gtk.CssProvider()
            provider.load_from_data(APP_CSS)
            Gtk.StyleContext.add_provider_for_screen(
                screen, provider, Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION
            )

    def do_command_line(self, command_line: Gio.ApplicationCommandLine) -> int:
        args = command_line.get_arguments() or self._initial_argv
        target_url = resolve_launch_url(
            args,
            saved_url=self.store.get("last_url"),
            remember=bool(self.store.get("remember_last_page", True)),
        )

        if self.main_window is None:
            self.main_window = ArenaBrowserWindow(self, self.store, target_url)
            self.main_window.present()
        else:
            if "--new-chat" in args[1:] or any(
                a.startswith(("arena://", "https://", "http://")) for a in args[1:]
            ):
                self.main_window.open_tab(target_url, switch_to=True)
            self.main_window.present()
        return 0


def main(argv: list[str] | None = None) -> int:
    args = argv if argv is not None else sys.argv
    app = ArenaApplication(args)
    return app.run(args)


if __name__ == "__main__":
    raise SystemExit(main())
