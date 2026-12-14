'use strict';
// The MPI website: the main view plus the pop-up windows the site opens (its main page opens in a
// new window, as in a desktop browser). All are kept laid out at full size under the app's own
// screen so the site renders normally; "website view" just uncovers them.
const { BrowserView } = require('electron');
const fs = require('fs');
const path = require('path');

const BASE = 'https://mpiuip.iemop.ph/mpi/logon.do';
// backup sign-in address, used only while the original can't be reached (the original is always tried first)
const FALLBACK = 'https://mpiuib.iemop.ph/mpi/logon.do';
const isPrimaryLogon = (u) => { try { const a = new URL(u), b = new URL(BASE); return a.host === b.host && a.pathname.includes('/mpi/logon.do'); } catch (e) { return false; } };
const PARTITION = 'persist:mpi';
const mpiJs = fs.readFileSync(path.join(__dirname, 'assets', 'mpi.js'), 'utf8');

// webContents.executeJavaScript waits until a loading page finishes, and the MPI sign-in page can
// keep "loading" for a long time even though its form is already usable. So scripts run straight
// in the page's main frame (which doesn't wait), and every call still gets a time limit.
function withTimeout(p, ms) {
  return Promise.race([p, new Promise((resolve) => setTimeout(() => resolve(undefined), ms))]);
}

class Site {
  constructor(win, events) {
    this.win = win;
    this.ev = events; // { log, onPageFinished(wc), onWindowsChanged(opened), onTitle(t) }
    this.views = [];
    this.bounds = { x: 0, y: 0, width: 800, height: 600 };
    this.loadError = '';
    this.main = this._makeView();
  }

  _prefs() {
    return { partition: PARTITION, backgroundThrottling: false, contextIsolation: true, sandbox: true,
      preload: path.join(__dirname, 'site-preload.js') };
  }

  _makeView(options) {
    const v = options ? new BrowserView(options) : new BrowserView({ webPreferences: this._prefs() });
    v.setBackgroundColor('#FFFFFFFF');
    this.win.addBrowserView(v);
    v.setBounds(this.bounds);
    this.views.push(v);
    this._wire(v);
    return v;
  }

  _wire(v) {
    const wc = v.webContents;
    wc.setWindowOpenHandler(({ url }) => {
      this.ev.log('window.open requested ' + url);
      return {
        action: 'allow',
        createWindow: (options) => {
          options = Object.assign({}, options);
          options.webPreferences = Object.assign({}, options.webPreferences, this._prefs());
          const pop = this._makeView(options);
          try { pop.webContents.setBackgroundThrottling(false); } catch (e) { /* older Electron */ }
          this.ev.onWindowsChanged(true);
          return pop.webContents;
        }
      };
    });
    wc.on('did-start-loading', () => { this.loadError = ''; });
    // the site uses "leave this page?" handlers; never let them block a navigation or close
    wc.on('will-prevent-unload', (e) => e.preventDefault());
    wc.on('dom-ready', () => { this.logonReady = true; this.ev.log('page ready ' + wc.getURL()); this.ev.onPageFinished(wc); });
    wc.on('did-finish-load', () => {
      this.ev.log('page finished ' + wc.getURL());
      wc.executeJavaScript(mpiJs).catch(() => {});
      this.ev.onPageFinished(wc);
    });
    wc.on('did-fail-load', (e, code, desc, url, isMain) => {
      if (code === -3) return; // aborted by a new navigation
      this.ev.log('error ' + code + ' ' + desc + ' main=' + isMain + ' ' + url);
      if (isMain) this.loadError = "Can't load the site (" + desc + ').';
      if (isMain) this._fallback(url, desc);
    });
    wc.on('did-frame-navigate', (e, url, code, status, isMain) => { if (isMain && code >= 500) this._fallback(url, 'HTTP ' + code); });
    wc.on('page-title-updated', (e, t) => { if (wc === this.cur()) this.ev.onTitle(t || ''); });
    wc.on('destroyed', () => this._forget(v));
    // the page's renderer crashed or was killed: report it so the app can start over
    wc.on('render-process-gone', (e, d) => {
      this.ev.log('website page stopped (' + (d && d.reason) + ')');
      if (this.ev.onPageGone) this.ev.onPageGone();
    });
    wc.on('close', () => this._forget(v)); // window.close() from the page
  }

  _alive(v) {
    try { return !!v && !v.webContents.isDestroyed(); } catch (e) { return false; }
  }

  _forget(v) {
    const i = this.views.indexOf(v);
    if (i === 0) {
      // the site closed its sign-in window (it does that after opening its main window)
      try { this.win.removeBrowserView(v); } catch (e) { /* gone */ }
      this.ev.log('sign-in window closed by the site');
      this.ev.onWindowsChanged(false);
      return;
    }
    if (i < 0) return;
    this.views.splice(i, 1);
    try { this.win.removeBrowserView(v); } catch (e) { /* window closing */ }
    try { if (!v.webContents.isDestroyed()) v.webContents.close(); } catch (e) { /* already gone */ }
    this.ev.log('window closed');
    this.ev.onWindowsChanged(false);
  }

  /** The window the user is looking at: the newest pop-up, or the main view. */
  curView() {
    for (let i = this.views.length - 1; i >= 0; i--) if (this._alive(this.views[i])) return this.views[i];
    return this._mainView();
  }
  cur() { return this.curView().webContents; }
  hasPopups() { return this.views.filter((v) => this._alive(v)).length > 1; }
  windowCount() { return this.views.filter((v) => this._alive(v)).length; }

  /** The main view, made again if the site closed it. */
  _mainView() {
    if (!this._alive(this.views[0])) {
      const v = new BrowserView({ webPreferences: this._prefs() });
      v.setBackgroundColor('#FFFFFFFF');
      try { this.win.addBrowserView(v); v.setBounds(this.bounds); } catch (e) { /* window closing */ }
      this.views[0] = v;
      this._wire(v);
    }
    this.main = this.views[0];
    return this.main;
  }

  closeAllPopups() { while (this.views.length > 1) this._forget(this.views[this.views.length - 1]); }

  setBounds(b) {
    this.bounds = b;
    for (const v of this.views) { try { if (this._alive(v)) v.setBounds(b); } catch (e) { /* closing */ } }
  }

  stop() { try { this._mainView().webContents.stop(); } catch (e) { /* closing */ } }

  load(url) {
    url = url || BASE;
    if (isPrimaryLogon(url)) { // no answer within 20 s counts as not accessible
      this.logonReady = false;
      clearTimeout(this._guard);
      this._guard = setTimeout(() => { if (!this.logonReady) this._fallback(BASE, 'no answer in 20 s'); }, 20000);
    }
    try { return this._mainView().webContents.loadURL(url).catch(() => {}); } catch (e) { return Promise.resolve(); }
  }

  /** The original sign-in page failed: open the backup one. The original is tried first again next time. */
  _fallback(url, why) {
    if (!isPrimaryLogon(url)) return;
    clearTimeout(this._guard);
    this.ev.log('original site not accessible (' + why + ') - opening ' + FALLBACK);
    try { this._mainView().webContents.loadURL(FALLBACK).catch(() => {}); } catch (e) { /* closing */ }
  }

  /** Makes sure mpi.js is loaded in the current window. */
  async inject() {
    try { await withTimeout(this._frame().executeJavaScript(mpiJs), 3000); } catch (e) { /* page busy */ }
  }

  _frame() {
    const wc = this.cur();
    try { if (wc.mainFrame && !wc.mainFrame.detached) return wc.mainFrame; } catch (e) { /* no frame yet */ }
    return wc;
  }

  /** Runs an expression from mpi.js in the current window; returns parsed JSON or null. */
  async js(expr) {
    const code = mpiJs + '\n;(function(){try{return ' + expr + '}catch(e){return JSON.stringify({jsError:String(e)})}})()';
    try {
      const raw = await withTimeout(this._frame().executeJavaScript(code, true), 4000);
      return typeof raw === 'string' ? JSON.parse(raw) : null;
    } catch (e) {
      return null;
    }
  }

  /** A real mouse click (with hover first) at a page position in CSS pixels. */
  async tap(x, y) {
    const wc = this.cur();
    try {
      wc.sendInputEvent({ type: 'mouseMove', x, y });
      await new Promise((r) => setTimeout(r, 150));
      wc.sendInputEvent({ type: 'mouseDown', x, y, button: 'left', clickCount: 1 });
      wc.sendInputEvent({ type: 'mouseUp', x, y, button: 'left', clickCount: 1 });
    } catch (e) { /* page closing */ }
  }

  focusPage() {
    if (this.canFocus && !this.canFocus()) return; // the user is typing in an app menu or dialog
    try { this.cur().focus(); } catch (e) { /* closing */ }
  }
  focusApp() { try { if (this.appFocus) this.appFocus(); } catch (e) { /* closing */ } }

  progressDone() { try { return !this.cur().isLoading(); } catch (e) { return true; } }
}

module.exports = { Site, BASE, PARTITION };
