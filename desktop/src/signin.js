'use strict';
// Getting signed in to MPI and staying signed in (port of SignInFlow): waits for the site's
// sign-in form, signs in, clears the site's "another session is open" page, repairs a stuck page,
// notices when the session ends, and signs out.
const { session } = require('electron');
const { BASE, PARTITION } = require('./site');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

class SignIn {
  /** host: { site, log, toast, panel(state), onSignedIn(first), onSignedOut(), showWebsite() } */
  constructor(host) {
    this.h = host;
    this.phase = 'CHECK';
    this.phaseStart = Date.now();
    this.signPct = 0; this.readyAnim = 0;
    this.autoReloads = 0; this.instTries = 0; this.instResets = 0; this.lastInstAction = 0;
    this.formReady = false;
    this.timer = null;
  }

  ready() { return this.phase === 'READY'; }
  secs() { return Math.floor((Date.now() - this.phaseStart) / 1000); }

  start() {
    this.phase = 'CHECK';
    this.phaseStart = Date.now();
    this.loadStart = Date.now();
    this.h.site.load(BASE);
    this.schedule(1200);
  }

  stop() { clearTimeout(this.timer); }

  schedule(ms) {
    clearTimeout(this.timer);
    this.timer = setTimeout(() => this.poll(), ms);
  }

  // ------------------------------------------------------------------ what the login card shows

  readiness(ready, pct, title, hint) {
    this.formReady = ready;
    this.h.panel({ state: 'form', ready, pct: Math.max(0, Math.min(100, Math.round(pct))), title, hint,
      tap: !ready && /tap here/i.test(hint) });
  }

  showForm(msg) {
    if (this.phase === 'READY') this.h.onSignedOut();
    const wasLoggingIn = this.phase === 'LOGGING_IN';
    if (this.phase !== 'NEED_LOGIN') {
      this.readyAnim = 0;
      this.readiness(false, 20, 'Connecting to MPI...', 'Please wait. Sign-in unlocks when the site is ready.');
    }
    this.phase = 'NEED_LOGIN';
    this.schedule(300);
    if (msg) {
      this.h.log('login note: ' + msg);
      if (wasLoggingIn) this.h.toast(msg);
    }
  }

  showSigningIn() {
    const loading = !this.h.site.progressDone();
    this.signPct = Math.min(95, this.signPct + (loading ? 3 : 2));
    this.readiness(false, this.signPct, 'Signing in...',
      this.secs() > 20 ? 'Still signing in. The MPI site is slow to respond.'
        : "Verifying your username and password with MPI. The page may reload — that's normal.");
  }

  // ------------------------------------------------------------------ user actions

  async login(user, pass) {
    this.userSignedOut = false;
    return this.loginNow(user, pass, false);
  }

  async loginNow(user, pass, auto) {
    this.autoLogin = auto;
    if (!this.formReady) { this.h.toast("Please wait — the site isn't ready for sign-in yet"); return; }
    if (!user || !pass) { this.h.toast('Enter your username and password.'); return; }
    this.phase = 'LOGGING_IN';
    this.signPct = 5;
    this.phaseStart = Date.now();
    this.showSigningIn();
    await this.h.site.inject();
    const o = await this.h.site.js('__mpi.login(' + JSON.stringify(user) + ',' + JSON.stringify(pass) + ')');
    if (!o || !o.ok) {
      this.showForm('The sign-in page isn\'t ready yet. Try again in a moment.');
      return;
    }
    this.phaseStart = Date.now();
    this.schedule(1000);
  }

  useWebLogin() {
    this.phase = 'WEB_LOGIN';
    this.phaseStart = Date.now();
    this.h.showWebsite();
    this.schedule(1000);
  }

  reloadTapped() {
    const waiting = this.lastInstAction > Date.now();
    this.lastInstAction = 0;
    this.autoReloads = 0; this.instTries = 0; this.instResets = 0; this.instBusy = false;
    this.reloadSignIn('user tapped reload', true);
  }

  /** byUser: the Logout button (then no automatic sign-in until the user signs in again). */
  async signOut(byUser) {
    this.userSignedOut = !!byUser;
    this.autoTried = false;
    if (this.phase === 'READY') this.h.onSignedOut(); // stop LMP work right away
    this.phase = 'CHECK';
    this.h.panel({ state: 'checking', text: 'Signing out...' });
    const o = await this.h.site.js('__mpi.logoff()');
    this.h.log('site logoff ' + (o && o.ok ? 'clicked' : 'not found'));
    await sleep(2000);
    this.h.onSignedOut();
    await this.clearSiteData();
    this.phase = 'CHECK';
    this.phaseStart = Date.now();
    this.h.site.closeAllPopups();
    this.h.site.load(BASE);
    this.schedule(1800);
  }

  async clearSiteData() {
    try { await session.fromPartition(PARTITION).clearStorageData(); } catch (e) { /* ignore */ }
    try { await session.fromPartition(PARTITION).clearCache(); } catch (e) { /* ignore */ }
  }

  // ------------------------------------------------------------------ page events

  onWindowOpened() { if (this.phase !== 'READY') this.schedule(1000); }

  onPageFinished(wc) {
    setTimeout(() => this.checkInstance(wc), 700);
    if (this.phase === 'READY') setTimeout(() => this.checkSession(), 900);
  }

  async checkInstance(wc) {
    if (wc !== this.h.site.cur()) return;
    const o = await this.h.site.js('__mpi.state()');
    if (!o || !o.inst || this.instBusy) return;
    if (Date.now() - this.lastInstAction < 3000) return;
    this.lastInstAction = Date.now();
    this.handleInstance();
  }

  async checkSession() {
    if (this.phase !== 'READY') return;
    const o = await this.h.site.js('__mpi.state()');
    if (this.phase === 'READY' && o && o.login) this.showForm('Your session ended. Please sign in again.');
  }

  // ------------------------------------------------------------------ polling

  async poll() {
    if (this.phase === 'READY') return;
    try { await this.pollOnce(); } catch (e) { this.h.log('sign-in check error: ' + (e && e.message)); }
    if (this.phase !== 'READY') this.schedule(1500);
  }

  async pollOnce() {
    await this.h.site.inject();
    const o = await this.h.site.js('__mpi.state()');
    if (process.env.MPI_DEBUG_FLOW) this.h.log('poll ' + this.phase + ' ' + JSON.stringify(o));
    const app = !!(o && o.app), login = !!(o && o.login), err = (o && o.err) || '';
    const elapsed = Date.now() - this.phaseStart;
    if (app && this.userSignedOut && this.phase !== 'LOGGING_IN' && this.phase !== 'WEB_LOGIN') {
      // the user logged out: an MPI main page still showing is not a sign-in - log off there again
      if (Date.now() - (this.logOffAgainAt || 0) > 20000) {
        this.logOffAgainAt = Date.now();
        this.h.log('still signed in on the site after Logout - logging off again');
        this.signOut(true);
      }
      return;
    }
    if (this.phase === 'CHECK') {
      if (app) this.signedIn();
      else {
        if (elapsed > 2500 || login) this.showForm(this.h.site.loadError);
        this.updateReadiness(o);
      }
    } else if (this.phase === 'LOGGING_IN') {
      // The site posts the form by reloading the sign-in page, so a reload is expected.
      const settled = login && (this.h.site.progressDone() || elapsed > 8000);
      if (app) this.signedIn();
      else if (settled && err && elapsed > 4000) {
        if (this.autoLogin) {
          this.h.forgetPassword(); // MPI refused it (changed password?): don't keep retrying
          this.showForm('Automatic sign-in failed: ' + err + ' Please sign in again.');
        } else this.showForm(err);
      }
      else if (elapsed > 45000) {
        this.showForm('Sign-in did not complete. Please sign in again.');
        this.reloadSignIn('sign-in took too long', true);
      } else this.showSigningIn();
    } else if (this.phase === 'WEB_LOGIN' || this.phase === 'NEED_LOGIN') {
      if (this.phase === 'NEED_LOGIN') this.updateReadiness(o);
      if (app) { this.h.log('main page detected - showing it'); this.signedIn(); }
    }
  }

  signedIn() {
    this.autoTried = false; // a later session loss may sign in automatically again
    this.userSignedOut = false;
    const first = this.phase !== 'READY';
    this.phase = 'READY';
    this.h.onSignedIn(first);
  }

  updateReadiness(o) {
    const login = !!(o && o.login), inst = !!(o && o.inst);
    const loading = !this.h.site.progressDone();
    const secs = this.secs();
    if (login) {
      if (!this.formReady) this.h.log('sign-in form ready');
      this.readiness(true, 100, 'Ready — you can sign in now', 'Enter your MPI username and password, then click Login.');
      this.autoReloads = 0; this.instTries = 0; this.instResets = 0;
      // sign in again by itself with the remembered password: once per session, never after Logout
      const saved = (this.autoTried || this.userSignedOut || this.phase !== 'NEED_LOGIN') ? null : this.h.savedPassword();
      const user = this.h.savedUser();
      if (saved && user) {
        this.autoTried = true;
        this.h.log('signing in automatically (remembered password)');
        this.loginNow(user, saved, true);
      }
    } else if (this.instBusy) {
      this.readiness(false, 70, 'Closing your previous MPI session...',
        'The site still had an old session open. Logging it off — this can take up to half a minute.');
      return;
    } else if (this.lastInstAction > Date.now()) {
      this.showOtherSession();
      return;
    } else if (inst) {
      this.readiness(false, 60 + Math.min(30, this.instTries * 10), 'Clearing your previous session...',
        'The site still had an old session open. This takes a few seconds.');
      if (Date.now() - this.lastInstAction > 6000) { this.lastInstAction = Date.now(); this.handleInstance(); }
    } else if (this.h.busyDialog()) {
      this.phaseStart = Date.now(); // don't count waiting on the user as the site being stuck
      this.readiness(false, Math.max(10, this.readyAnim), 'Waiting for the security warning',
        'Click Continue on the "Security warning" window (or choose your certificate) to go on.');
    } else if (loading) {
      this.readyAnim = Math.min(Math.max(this.readyAnim, 5) + 2, 80);
      this.readiness(false, this.readyAnim, 'Loading the sign-in page...',
        secs > 25 ? 'The site is slow to respond. Tap here to reload it.'
          : 'Checking the security certificate and loading the sign-in page.');
    } else {
      this.readiness(false, 92, 'Waiting for the sign-in form...',
        secs > 25 ? "The page loaded but the sign-in form hasn't appeared. Tap here to reload it."
          : 'Almost there. Sign-in unlocks in a moment.');
    }
    // a load that never finishes (the server stopped answering): start it again
    if (loading && !o && !this.h.busyDialog() && this.loadStart && Date.now() - this.loadStart > 45000 && this.autoReloads < 3) {
      this.autoReloads++;
      this.reloadSignIn('nothing showed after 45s (auto ' + this.autoReloads + '/3)', true);
      return;
    }
    // self-repair: reload twice, then start completely fresh once
    if (!login && !inst && secs > 60 && this.phase === 'NEED_LOGIN' && this.autoReloads < 3 && !this.h.busyDialog()) {
      this.autoReloads++;
      this.reloadSignIn('not ready after ' + secs + 's (auto ' + this.autoReloads + '/3)', true);
    }
  }

  // ------------------------------------------------------------------ repairs

  async handleInstance() {
    this.instTries++;
    if (this.instTries === 1) {
      this.h.log('site says another session is open - running its Logoff');
      this.instBusy = true;
      this.readiness(false, 70, 'Closing your previous MPI session...',
        "The site still had an old session open. Logging it off — this can take up to half a minute.");
      await this.h.site.js('__mpi.autoDialogs()');
      let r = await this.h.site.js('__mpi.dupLogoff()');
      if (!r || !r.ok) r = await this.h.site.js('__mpi.logoff()');
      if (!r || !r.ok) { this.h.log('Logoff not found'); this.instBusy = false; this.lastInstAction = Date.now(); this.instTries = 2; this.handleInstance(); return; }
      // the site enables its OK button when the old session is logged off; OK goes back to sign-in
      let pressed = false;
      for (let i = 0; i < 60; i++) {
        await sleep(1000);
        const st = await this.h.site.js('__mpi.state()');
        if (st && st.login) { this.h.log('previous session closed after ' + (i + 1) + 's'); this.instBusy = false; this.lastInstAction = Date.now(); return; }
        if (st && st.inst && !pressed) {
          const a = await this.h.site.js('__mpi.ackLogoff(false)');
          if (a && a.ok) { pressed = true; this.h.log('pressed the site\'s OK after ' + (i + 1) + 's'); }
        }
      }
      const d = await this.h.site.js('__mpi.autoDialogs()');
      if (d && d.last) this.h.log('site message: ' + d.last);
      this.instBusy = false;
      this.lastInstAction = Date.now();
    } else if (this.instResets < 1) {
      this.instResets++;
      this.resetSession();
    } else {
      this.h.log('another session still open - waiting for the user');
      this.instResets = 0; this.instTries = 0;
      this.lastInstAction = Date.now() + 10 * 60000; // no more automatic retries
      this.showOtherSession();
    }
  }

  showOtherSession() {
    this.readiness(false, 90, 'MPI is already open somewhere else',
      'The site allows one MPI session at a time. Log out of the MPI app on your phone (or close MPI in any browser), then tap here to try again.');
  }

  async resetSession() {
    this.h.log('clearing the stuck session and reloading');
    this.instTries = 0;
    this.lastInstAction = Date.now();
    this.phaseStart = Date.now();
    this.h.site.closeAllPopups();
    await this.clearSiteData();
    this.h.site.stop();
    this.loadStart = Date.now();
    this.h.site.load(BASE);
  }

  async reloadSignIn(why, deep) {
    this.h.log('reloading sign-in page: ' + why + (deep ? ' (clearing old session data)' : ''));
    this.readyAnim = Math.max(10, Math.min(this.readyAnim, 60));
    this.phaseStart = Date.now();
    this.h.site.closeAllPopups();
    this.readiness(false, this.readyAnim, 'Loading the sign-in page...',
      deep ? 'Clearing old session data and starting fresh...' : 'The site was stuck. Reloading it for you...');
    if (deep) await this.clearSiteData();
    this.h.site.stop();
    this.loadStart = Date.now();
    this.h.site.load(BASE);
  }
}

module.exports = { SignIn };
