#!/usr/bin/env python3
"""Arena AI Personal Browser — QtWebEngine Secondary Native Engine."""

from __future__ import annotations

import sys
from pathlib import Path

from arena_core import (
    ARENA_HOME,
    ConfigStore,
    get_data_dir,
    is_arena_url,
    normalize_navigation_input,
    prepare_runtime_env,
    resolve_launch_url,
    unique_download_path,
)

prepare_runtime_env()

try:
    from PyQt6.QtCore import Qt, QUrl
    from PyQt6.QtGui import QAction, QIcon, QKeySequence
    from PyQt6.QtWebEngineCore import QWebEnginePage, QWebEngineProfile, QWebEngineSettings
    from PyQt6.QtWebEngineWidgets import QWebEngineView
    from PyQt6.QtWidgets import (
        QApplication,
        QHBoxLayout,
        QLineEdit,
        QMainWindow,
        QProgressBar,
        QPushButton,
        QTabWidget,
        QVBoxLayout,
        QWidget,
    )

    IS_PYQT6 = True
except ImportError:
    from PyQt5.QtCore import Qt, QUrl  # type: ignore[no-redef]
    from PyQt5.QtGui import QIcon, QKeySequence  # type: ignore[no-redef]
    from PyQt5.QtWebEngineWidgets import (  # type: ignore[no-redef]
        QWebEnginePage,
        QWebEngineProfile,
        QWebEngineSettings,
        QWebEngineView,
    )
    from PyQt5.QtWidgets import (  # type: ignore[no-redef]
        QAction,
        QApplication,
        QHBoxLayout,
        QLineEdit,
        QMainWindow,
        QProgressBar,
        QPushButton,
        QTabWidget,
        QVBoxLayout,
        QWidget,
    )

    IS_PYQT6 = False

APP_DIR = Path(__file__).resolve().parent.parent
ICON_256 = APP_DIR / "assets" / "icons" / "256x256.png"

QT_STYLESHEET = """
QMainWindow, QWidget#arenaRoot {
    background-color: #0b0d14;
    color: #e2e8f0;
}
QWidget#arenaNavbar {
    background-color: #0e111a;
    border-bottom: 1px solid #1e2536;
}
QPushButton {
    background-color: transparent;
    color: #cbd5e1;
    border: 1px solid transparent;
    border-radius: 6px;
    padding: 4px 9px;
    font-size: 13px;
}
QPushButton:hover {
    background-color: #1b2234;
    color: #ffffff;
}
QLineEdit {
    background-color: #151a28;
    border: 1px solid #232c42;
    border-radius: 7px;
    color: #e2e8f0;
    padding: 4px 10px;
    font-size: 13px;
}
QLineEdit:focus {
    border-color: #38bdf8;
}
QProgressBar {
    border: none;
    background-color: transparent;
    max-height: 2px;
}
QProgressBar::chunk {
    background-color: #38bdf8;
}
QTabWidget::pane {
    border: none;
}
QTabBar::tab {
    background-color: #111623;
    color: #94a3b8;
    padding: 5px 12px;
    border-top-left-radius: 6px;
    border-top-right-radius: 6px;
    margin-right: 3px;
}
QTabBar::tab:selected {
    background-color: #1a2133;
    color: #ffffff;
}
"""


class ArenaWebPage(QWebEnginePage):
    def __init__(self, profile: QWebEngineProfile, browser_win: "ArenaQtWindow") -> None:
        super().__init__(profile, browser_win)
        self._browser_win = browser_win

    def createWindow(self, _win_type: object) -> QWebEnginePage:  # noqa: N802
        new_view = self._browser_win.open_tab(url=None, switch_to=True)
        return new_view.page()


class ArenaQtWindow(QMainWindow):
    def __init__(self, store: ConfigStore, initial_url: str) -> None:
        super().__init__()
        self.store = store
        self.setWindowTitle("Arena AI")
        if ICON_256.is_file():
            self.setWindowIcon(QIcon(str(ICON_256)))

        self.resize(
            max(520, int(self.store.get("width", 1280))),
            max(440, int(self.store.get("height", 840))),
        )

        profile_dir = get_data_dir() / "qt-profile"
        profile_dir.mkdir(parents=True, exist_ok=True)
        self.profile = QWebEngineProfile("arena-ai", self)
        self.profile.setPersistentStoragePath(str(profile_dir / "storage"))
        self.profile.setCachePath(str(profile_dir / "cache"))
        ua = self.profile.httpUserAgent().replace("QtWebEngine/", "Safari/")
        self.profile.setHttpUserAgent(ua)
        self.profile.downloadRequested.connect(self._on_download_requested)

        root = QWidget(self)
        root.setObjectName("arenaRoot")
        self.setCentralWidget(root)
        vbox = QVBoxLayout(root)
        vbox.setContentsMargins(0, 0, 0, 0)
        vbox.setSpacing(0)

        self.navbar = QWidget(root)
        self.navbar.setObjectName("arenaNavbar")
        hbox = QHBoxLayout(self.navbar)
        hbox.setContentsMargins(8, 4, 8, 4)
        hbox.setSpacing(5)

        self.back_btn = QPushButton("‹")
        self.fwd_btn = QPushButton("›")
        self.reload_btn = QPushButton("↻")
        self.home_btn = QPushButton("⌂")
        self.url_bar = QLineEdit()
        self.new_tab_btn = QPushButton("+")
        self.immersive_btn = QPushButton("▢")

        self.back_btn.clicked.connect(lambda: self.current_view() and self.current_view().back())
        self.fwd_btn.clicked.connect(lambda: self.current_view() and self.current_view().forward())
        self.reload_btn.clicked.connect(lambda: self.current_view() and self.current_view().reload())
        self.home_btn.clicked.connect(lambda: self._load_in_current(ARENA_HOME))
        self.url_bar.returnPressed.connect(
            lambda: self._load_in_current(normalize_navigation_input(self.url_bar.text()))
        )
        self.new_tab_btn.clicked.connect(lambda: self.open_tab(ARENA_HOME, switch_to=True))
        self.immersive_btn.clicked.connect(self.toggle_navbar)

        for w in (self.back_btn, self.fwd_btn, self.reload_btn, self.home_btn):
            hbox.addWidget(w)
        hbox.addWidget(self.url_bar, 1)
        hbox.addWidget(self.new_tab_btn)
        hbox.addWidget(self.immersive_btn)
        vbox.addWidget(self.navbar)

        self.progress = QProgressBar(root)
        self.progress.setTextVisible(False)
        self.progress.hide()
        vbox.addWidget(self.progress)

        self.tabs = QTabWidget(root)
        self.tabs.setTabsClosable(True)
        self.tabs.tabBar().setAutoHide(True)
        self.tabs.tabCloseRequested.connect(self._close_tab_index)
        self.tabs.currentChanged.connect(self._sync_from_active_tab)
        vbox.addWidget(self.tabs, 1)

        self._bind_shortcuts()
        if not bool(self.store.get("show_navbar", True)):
            self.navbar.hide()

        self.open_tab(initial_url, switch_to=True)

    def _bind_shortcuts(self) -> None:
        bindings = [
            ("Ctrl+N", lambda: self._load_in_current(ARENA_HOME)),
            ("Ctrl+T", lambda: self.open_tab(ARENA_HOME, switch_to=True)),
            ("Ctrl+W", lambda: self._close_tab_index(self.tabs.currentIndex())),
            ("Ctrl+R", lambda: self.current_view() and self.current_view().reload()),
            ("Ctrl+L", self._focus_url),
            ("Ctrl+Shift+B", self.toggle_navbar),
            ("Ctrl+Q", self.close),
        ]
        for seq, handler in bindings:
            act = QAction(self)
            act.setShortcut(QKeySequence(seq))
            act.triggered.connect(handler)
            self.addAction(act)

    def _focus_url(self) -> None:
        self.navbar.show()
        self.url_bar.setFocus()
        self.url_bar.selectAll()

    def toggle_navbar(self) -> None:
        vis = not self.navbar.isVisible()
        self.navbar.setVisible(vis)
        self.store.set("show_navbar", vis)

    def current_view(self) -> QWebEngineView | None:
        w = self.tabs.currentWidget()
        return w if isinstance(w, QWebEngineView) else None

    def _load_in_current(self, url: str) -> None:
        view = self.current_view()
        if view:
            view.setUrl(QUrl(url))

    def open_tab(self, url: str | None = ARENA_HOME, switch_to: bool = True) -> QWebEngineView:
        view = QWebEngineView(self)
        page = ArenaWebPage(self.profile, self)
        view.setPage(page)

        settings = view.settings()
        attr_cls = QWebEngineSettings.WebAttribute if IS_PYQT6 else QWebEngineSettings
        for name in (
            "JavascriptEnabled",
            "JavascriptCanOpenWindows",
            "JavascriptCanAccessClipboard",
            "LocalStorageEnabled",
            "WebGLEnabled",
        ):
            attr = getattr(attr_cls, name, None)
            if attr is not None:
                settings.setAttribute(attr, True)

        view.setZoomFactor(float(self.store.get("zoom_level", 1.0)))
        idx = self.tabs.addTab(view, "Arena AI")
        if switch_to:
            self.tabs.setCurrentIndex(idx)

        view.titleChanged.connect(
            lambda title, v=view: self.tabs.setTabText(self.tabs.indexOf(v), title[:24] or "Arena AI")
        )
        view.urlChanged.connect(lambda qurl, v=view: self._on_url_changed(v, qurl))
        view.loadProgress.connect(self._on_progress)

        if url:
            view.setUrl(QUrl(url))
        return view

    def _close_tab_index(self, idx: int) -> None:
        if idx < 0:
            return
        if self.tabs.count() <= 1:
            self._load_in_current(ARENA_HOME)
            return
        w = self.tabs.widget(idx)
        self.tabs.removeTab(idx)
        if w:
            w.deleteLater()

    def _on_url_changed(self, view: QWebEngineView, qurl: QUrl) -> None:
        s = qurl.toString()
        if view is self.current_view():
            self.url_bar.setText(s)
        if is_arena_url(s):
            self.store.set("last_url", s)

    def _sync_from_active_tab(self, _idx: int) -> None:
        view = self.current_view()
        if view:
            self.url_bar.setText(view.url().toString())

    def _on_progress(self, val: int) -> None:
        if 0 < val < 100:
            self.progress.setValue(val)
            self.progress.show()
        else:
            self.progress.hide()

    def _on_download_requested(self, item: object) -> None:
        downloads_dir = Path.home() / "Downloads"
        suggested = getattr(item, "downloadFileName", lambda: "arena-file")()
        dest = unique_download_path(downloads_dir, suggested)
        if hasattr(item, "setDownloadDirectory"):
            item.setDownloadDirectory(str(dest.parent))  # type: ignore[attr-defined]
            item.setDownloadFileName(dest.name)  # type: ignore[attr-defined]
        elif hasattr(item, "setPath"):
            item.setPath(str(dest))  # type: ignore[attr-defined]
        item.accept()  # type: ignore[attr-defined]

    def closeEvent(self, event: object) -> None:  # noqa: N802
        if not self.isMaximized() and not self.isFullScreen():
            self.store.data["width"] = self.width()
            self.store.data["height"] = self.height()
        self.store.data["maximized"] = self.isMaximized()
        self.store.save()
        super().closeEvent(event)  # type: ignore[arg-type]


def main(argv: list[str] | None = None) -> int:
    args = argv if argv is not None else sys.argv
    qapp = QApplication(args)
    qapp.setApplicationName("Arena AI")
    qapp.setDesktopFileName("arena-ai")
    qapp.setStyleSheet(QT_STYLESHEET)

    store = ConfigStore()
    initial_url = resolve_launch_url(
        args,
        saved_url=store.get("last_url"),
        remember=bool(store.get("remember_last_page", True)),
    )
    win = ArenaQtWindow(store, initial_url)
    if bool(store.get("maximized", False)):
        win.showMaximized()
    else:
        win.show()
    return qapp.exec() if IS_PYQT6 else qapp.exec_()


if __name__ == "__main__":
    raise SystemExit(main())
