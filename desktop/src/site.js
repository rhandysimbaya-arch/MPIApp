'use strict';
// The MPI website: the main view plus the pop-up windows the site opens (its main page opens in a
// new window, as in a desktop browser). All are kept laid out at full size under the app's own
// screen so the site renders normally; "website view" just uncovers them.
const { BrowserView } = require('electron');
const fs = require('fs');
const path = require('path');

const BASE = 'https://mpiuip.iemop.ph/mpi/logon.do';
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
    return { partition: PARTITION, backgroundThrottling: false, contextIsolation: true, sandbox: true };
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
          const pop = this._makeView(options);
          this.ev.onWindowsChanged(true);
          return pop.webContents;
        }
      };
    });
    wc.on('did-start-loading', () => { this.loadError = ''; });
    wc.on('dom-ready', () => { this.ev.log('page ready ' + wc.getURL()); this.ev.onPageFinished(wc); });
    wc.on('did-finish-load', () => {
      this.ev.log('page finished ' + wc.getURL());
      wc.executeJavaScript(mpiJs).catch(() => {});
      this.ev.onPageFinished(wc);
    });
    wc.on('did-fail-load', (e, code, desc, url, isMain) => {
      if (code === -3) return; // aborted by a new navigation
      this.ev.log('error ' + code + ' ' + desc + ' main=' + isMain + ' ' + url);
      if (isMain) this.loadError = "Can't load the site (" + desc + ').';
    });
    wc.on('page-title-updated', (e, t) => { if (wc === this.cur()) this.ev.onTitle(t || ''); });
    wc.on('destroyed', () => this._forget(v));
    wc.on('close', () => this._forget(v)); // window.close() from the page
  }

  _forget(v) {
    const i = this.views.indexOf(v);
    if (i <= 0) return; // never drop the main view
    this.views.splice(i, 1);
    try { this.win.removeBrowserView(v); } catch (e) { /* window closing */ }
    try { if (!v.webContents.isDestroyed()) v.webContents.close(); } catch (e) { /* already gone */ }
    this.ev.log('window closed');
    this.ev.onWindowsChanged(false);
  }

  /** The window the user is looking at: the newest pop-up, or the main view. */
  curView() { return this.views[this.views.length - 1]; }
  cur() { return this.curView().webContents; }
  hasPopups() { return this.views.length > 1; }
  windowCount() { return this.views.length; }

  closeAllPopups() { while (this.views.length > 1) this._forget(this.views[this.views.length - 1]); }

  setBounds(b) {
    this.bounds = b;
    for (const v of this.views) v.setBounds(b);
  }

  stop() { try { this.main.webContents.stop(); } catch (e) { /* closing */ } }

  load(url) { return this.main.webContents.loadURL(url || BASE).catch(() => {}); }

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

  progressDone() { return !this.cur().isLoading(); }
}

module.exports = { Site, BASE, PARTITION };
