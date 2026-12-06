(function () {
  if (window.__mpi) return;

  // All documents we can reach: this page plus same-origin (i)frames.
  function docs() {
    var out = [document];
    function walk(d) {
      var fr = d.querySelectorAll('iframe, frame');
      for (var i = 0; i < fr.length; i++) {
        try {
          var cd = fr[i].contentDocument;
          if (cd) { out.push(cd); walk(cd); }
        } catch (e) { /* cross-origin */ }
      }
    }
    walk(document);
    return out;
  }
  function vis(el) {
    if (!el || !el.getBoundingClientRect) return false;
    var r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0;
  }
  function txt(d) { return (d.body && d.body.innerText) || ''; }
  function setVal(el, v) {
    var win = el.ownerDocument.defaultView || window;
    var d = Object.getOwnPropertyDescriptor(win.HTMLInputElement.prototype, 'value');
    el.focus();
    if (d && d.set) d.set.call(el, v); else el.value = v;
    el.dispatchEvent(new win.Event('input', { bubbles: true }));
    el.dispatchEvent(new win.Event('change', { bubbles: true }));
  }
  function pwdField() {
    var ds = docs();
    for (var k = 0; k < ds.length; k++) {
      var a = ds[k].querySelectorAll('input[type=password]');
      for (var i = 0; i < a.length; i++) if (vis(a[i])) return a[i];
    }
    return null;
  }
  function userField(pf) {
    var d = pf.ownerDocument;
    var scope = pf.form || d;
    var a = scope.querySelectorAll('input');
    var best = null;
    for (var i = 0; i < a.length; i++) {
      var t = (a[i].type || 'text').toLowerCase();
      if ((t === 'text' || t === 'email' || t === 'tel' || t === 'number') && vis(a[i])) {
        best = best || a[i];
        if (/user|login|logon|acct|account|uid|name|id/i.test((a[i].name || '') + ' ' + (a[i].id || ''))) return a[i];
      }
    }
    return best;
  }
  function errText() {
    var sel = '.error,.errors,.errorMessage,.err,#error,.alert,.alert-danger,.message,[class*=error],[id*=error],font[color=red],span[style*=red]';
    var ds = docs();
    for (var k = 0; k < ds.length; k++) {
      var s = ds[k].querySelectorAll(sel);
      for (var i = 0; i < s.length; i++) {
        if (vis(s[i])) {
          var t = (s[i].innerText || '').trim();
          if (t && t.length < 200) return t;
        }
      }
    }
    return '';
  }
  function labelOf(el) {
    return ((el.innerText || el.value || el.title || el.alt || el.getAttribute('aria-label') || '') + '').trim();
  }

  window.__mpi = {
    state: function () {
      var p = pwdField();
      var onLogon = /logon|login|signin|logoff|logout/i.test(location.href);
      var inst = /another instance of the application/i.test(txt(document));
      return JSON.stringify({
        login: !!p,
        app: !p && !onLogon && !inst && txt(document).length > 20,
        err: errText(),
        inst: inst,
        url: location.href
      });
    },

    // Is the MPI session gone? (its sign-in page, its "another instance" page, or an MPI page with
    // no site menu - e.g. after the same account signed in on another device.) A network error page
    // or an empty page is NOT a lost session: netError says to keep the data and retry.
    sessionLost: function () {
      var ds = docs(), all = '';
      for (var k = 0; k < ds.length; k++) all += ' ' + txt(ds[k]);
      var flat = all.replace(/\s+/g, ' ').trim();
      var onSite = /^https?:$/.test(location.protocol) && /iemop\.ph$/i.test(location.hostname);
      var netError = !onSite || flat.length < 40 ||
        /net::ERR_|\bERR_[A-Z_]{4,}|webpage not available|can.t be reached|no internet|took too long to respond|connection (was )?(reset|refused|timed out)/i.test(flat);
      var why = '';
      if (pwdField()) why = 'sign-in page';
      else if (/another instance of the application/i.test(flat)) why = 'another instance page';
      else if (!netError && !/market\s*result/i.test(flat)) why = 'no site menu';
      return JSON.stringify({ lost: !!why, netError: !why && netError, why: why, url: location.href, text: flat.substring(0, 160) });
    },

    // Desktop: answer the site's own alert/confirm boxes (they would freeze the page) and note them.
    autoDialogs: function () {
      var ds = docs();
      for (var k = 0; k < ds.length; k++) {
        var w = ds[k].defaultView;
        if (!w || w.__mpiDlg) continue;
        w.__mpiDlg = true;
        w.alert = function (m) { window.__mpiLastDialog = 'alert: ' + m; };
        w.confirm = function (m) { window.__mpiLastDialog = 'confirm: ' + m; return true; };
      }
      return JSON.stringify({ ok: true, last: window.__mpiLastDialog || '' });
    },

    // "Another instance" page: run the site's own Logoff (handleLogoffForDuplicateLogin).
    dupLogoff: function () {
      var ds = docs();
      for (var k = 0; k < ds.length; k++) {
        var w = ds[k].defaultView;
        if (w && typeof w.handleLogoffForDuplicateLogin === 'function') {
          try { w.handleLogoffForDuplicateLogin(); return JSON.stringify({ ok: true, how: 'function' }); }
          catch (e) { return JSON.stringify({ ok: false, err: String(e) }); }
        }
      }
      return JSON.stringify({ ok: false });
    },

    // Then press its OK button once the site enables it ("You will be redirected to the logon page").
    ackLogoff: function (force) {
      var ds = docs();
      for (var k = 0; k < ds.length; k++) {
        var b = ds[k].getElementById('acknowledgeButton');
        if (!b) continue;
        if (b.disabled && !force) return JSON.stringify({ ok: false, disabled: true });
        b.disabled = false;
        b.click();
        return JSON.stringify({ ok: true, forced: !!force });
      }
      return JSON.stringify({ ok: false, missing: true });
    },

    // What the "another instance" page offers, for the connection test.
    instInfo: function () {
      var ds = docs(), links = [];
      for (var k = 0; k < ds.length; k++) {
        var a = ds[k].querySelectorAll('a,button,input[type=button],input[type=submit],form');
        for (var i = 0; i < a.length && links.length < 8; i++) {
          var h = (a[i].outerHTML || '').replace(/\s+/g, ' ');
          links.push(h.length > 220 ? h.substring(0, 220) + '...' : h);
        }
      }
      var fn = '', ack = '';
      for (var j = 0; j < ds.length; j++) {
        var dw = ds[j].defaultView;
        if (!fn && dw && dw.handleLogoffForDuplicateLogin) fn = String(dw.handleLogoffForDuplicateLogin).replace(/\s+/g, ' ').substring(0, 700);
        var ab = ds[j].getElementById('acknowledgeButton');
        if (!ack && ab) ack = (ab.disabled ? 'disabled ' : 'enabled ') + (ab.getAttribute('onclick') || '').substring(0, 300);
      }
      return JSON.stringify({ links: links, frames: ds.length, last: window.__mpiLastDialog || '', fn: fn, ack: ack });
    },

    // Clicks the site's own "Logoff" link on its "another instance" page.
    logoff: function () {
      var ds = docs(), best = null;
      for (var k = 0; k < ds.length; k++) {
        var a = ds[k].querySelectorAll('a,button,span,div,td,input[type=button],input[type=submit]');
        for (var i = 0; i < a.length; i++) {
          var t = ((a[i].innerText || a[i].value || '') + '').trim();
          if (/^(log\s*off|log\s*out|sign\s*out)$/i.test(t) && vis(a[i])) {
            if (!best || a[i].contains(best) === false && best.contains(a[i])) best = a[i];
          }
        }
      }
      if (!best) return JSON.stringify({ ok: false });
      var w = best.ownerDocument.defaultView || window;
      ['mousedown', 'mouseup', 'click'].forEach(function (n) {
        best.dispatchEvent(new w.MouseEvent(n, { bubbles: true, cancelable: true, view: w }));
      });
      return JSON.stringify({ ok: true });
    },

    login: function (u, p) {
      var pf = pwdField();
      if (!pf) return JSON.stringify({ ok: false });
      var uf = userField(pf);
      if (!uf) return JSON.stringify({ ok: false });
      setVal(uf, u);
      setVal(pf, p);
      setTimeout(function () {
        var form = pf.form;
        var scope = form || pf.ownerDocument;
        var btns = scope.querySelectorAll('button, input[type=submit], input[type=image], input[type=button], a');
        var pick = null;
        for (var i = 0; i < btns.length; i++) {
          var l = labelOf(btns[i]);
          if (!vis(btns[i])) continue;
          if (/^(log ?in|log ?on|sign ?in|submit|login)$/i.test(l)) { pick = btns[i]; break; }
          if (!pick && (btns[i].type === 'submit' || btns[i].type === 'image')) pick = btns[i];
        }
        if (pick) pick.click();
        else if (form) { if (form.requestSubmit) form.requestSubmit(); else form.submit(); }
      }, 250);
      return JSON.stringify({ ok: true });
    },

    // ---- navigation through the site's own menus (dojo menu bar / popup menus)
    // Where items with this exact text are on screen (top-level CSS pixels, frames included), for
    // a real tap from the app. Items in an open drop-down menu come first (prefer = 1st entry).
    whereText: function (label) {
      function norm(x) { return (x || '').toLowerCase().replace(/[^a-z0-9]/g, ''); }
      var want = norm(label), ds = docs(), out = [], hidden = 0;
      for (var k = 0; k < ds.length; k++) {
        var ox = 0, oy = 0, w = ds[k].defaultView;
        try { for (var f = w; f && f.frameElement; f = f.parent) { var fr = f.frameElement.getBoundingClientRect(); ox += fr.left; oy += fr.top; } } catch (e) {}
        var els = ds[k].querySelectorAll('a,td,span,div,li,[role=menuitem]');
        for (var i = 0; i < els.length; i++) {
          var el = els[i];
          if (norm(el.innerText || el.textContent) !== want) continue;
          if (el.querySelector && [].some.call(el.children || [], function (c) { return norm(c.innerText || c.textContent) === want; })) continue; // innermost only
          if (!vis(el)) { hidden++; continue; }
          var r = el.getBoundingClientRect();
          var menu = el.closest && el.closest('[role=menu],.dijitPopup,.dijitMenu,.dijitMenuPopup,ul,.menu,.dropdown');
          out.push({ x: Math.round(ox + r.left + r.width / 2), y: Math.round(oy + r.top + r.height / 2), tag: el.tagName,
            cls: String(el.className || '').substring(0, 40), menu: menu ? String(menu.className || menu.tagName).substring(0, 30) : '',
            onclick: String(el.getAttribute('onclick') || el.getAttribute('href') || '').substring(0, 60) });
        }
      }
      out.sort(function (a, b) { return ((b.menu ? 1 : 0) - (a.menu ? 1 : 0)) || (a.y - b.y); }); // menus, then top-most (tab bar above the page title)
      return JSON.stringify({ ok: out.length > 0, items: out, hidden: hidden, vw: window.innerWidth });
    },

    // hoverOnly: just point at it (opens a menu that drops down on hover, without navigating)
    clickText: function (label, hoverOnly) {
      function norm(x) { return (x || '').toLowerCase().replace(/[^a-z0-9]/g, ''); }
      var want = norm(label), ds = docs(), exact = [], loose = [];
      for (var k = 0; k < ds.length; k++) {
        var els = ds[k].querySelectorAll('[role=menuitem],[role=tab],[role=treeitem],.dijitMenuItem,.dijitMenuBarItem,.dijitMenuItemLabel,.dijitTreeLabel,.dijitTab,a,button,td,span,div,li');
        for (var i = 0; i < els.length; i++) {
          var el = els[i];
          if (!vis(el)) continue;
          var t = norm(el.innerText || el.textContent);
          if (!t || t.length > want.length + 40) continue;
          if (t === want) exact.push(el); else if (t.indexOf(want) === 0) loose.push(el);
        }
      }
      var list = exact.length ? exact : loose;
      if (!list.length) return JSON.stringify({ ok: false });
      // innermost match, then climb to the menu item that owns the click handler
      var el = list[0];
      for (var j = 1; j < list.length; j++) if (el.contains(list[j])) el = list[j];
      var target = el.closest ? (el.closest('[role=menuitem],[role=tab],[role=treeitem],.dijitMenuItem,.dijitMenuBarItem,.dijitTab,a,button') || el) : el;
      var w = target.ownerDocument.defaultView || window;
      var r = target.getBoundingClientRect();
      var o = { bubbles: true, cancelable: true, view: w, clientX: r.left + r.width / 2, clientY: r.top + r.height / 2 };
      (hoverOnly ? ['mouseover', 'mouseenter', 'mousemove'] : ['mouseover', 'mouseenter', 'mousemove', 'mousedown', 'focus', 'mouseup', 'click']).forEach(function (n) {
        try {
          if (n === 'focus') { if (target.focus) target.focus(); return; }
          target.dispatchEvent(new w.MouseEvent(n, o));
        } catch (e) {}
      });
      return JSON.stringify({ ok: true, text: (target.innerText || '').trim().substring(0, 60) });
    },

    // Fill a filter field identified by its on-screen label (e.g. "Price Node") and apply it.
    setField: function (label, value) {
      function norm(x) { return (x || '').toLowerCase().replace(/[^a-z0-9]/g, ''); }
      var want = norm(label), ds = docs(), lab = null;
      for (var k = 0; k < ds.length && !lab; k++) {
        var els = ds[k].querySelectorAll('label,td,th,span,div,b');
        for (var i = 0; i < els.length; i++) {
          var t = norm(els[i].innerText || els[i].textContent);
          if (vis(els[i]) && (t === want || (t.indexOf(want) === 0 && t.length <= want.length + 2))) {
            if (!lab || lab.contains(els[i])) lab = els[i];
          }
        }
      }
      if (!lab) return JSON.stringify({ ok: false, why: 'label not found' });
      var d = lab.ownerDocument, w = d.defaultView || window, field = null;
      if (lab.htmlFor) field = d.getElementById(lab.htmlFor);
      if (!field) {
        // first visible input/select after the label in document order
        var all = d.querySelectorAll('input:not([type=hidden]),select,textarea');
        for (var j = 0; j < all.length; j++) {
          if (vis(all[j]) && (lab.compareDocumentPosition(all[j]) & 4)) { field = all[j]; break; }
        }
      }
      if (!field) return JSON.stringify({ ok: false, why: 'field not found' });
      var how = 'input';
      try {
        var reg = w.dijit && w.dijit.registry, wid = reg && reg.getEnclosingWidget(field);
        if (wid && wid.set) {
          if (wid.store || wid.displayedValue !== undefined) wid.set('displayedValue', value); else wid.set('value', value);
          how = 'widget';
        }
      } catch (e) {}
      if (how === 'input') {
        if (field.tagName === 'SELECT') {
          for (var o = 0; o < field.options.length; o++) {
            if (norm(field.options[o].text).indexOf(norm(value)) >= 0) { field.selectedIndex = o; how = 'select'; break; }
          }
          field.dispatchEvent(new w.Event('change', { bubbles: true }));
        } else {
          setVal(field, value);
          field.dispatchEvent(new w.KeyboardEvent('keyup', { bubbles: true, key: 'Enter', keyCode: 13 }));
        }
      }
      field.dispatchEvent(new w.KeyboardEvent('keydown', { bubbles: true, key: 'Enter', keyCode: 13 }));
      // press the page's apply/retrieve button if there is one
      var btns = d.querySelectorAll('button,input[type=button],input[type=submit],.dijitButton,[role=button],a');
      var pressed = '';
      for (var b = 0; b < btns.length; b++) {
        var bt = ((btns[b].innerText || btns[b].value || btns[b].title || '') + '').trim();
        if (vis(btns[b]) && /^(apply|retrieve|search|refresh|go|query|filter|submit|display|show|view|load|get data)$/i.test(bt)) {
          ['mousedown', 'mouseup', 'click'].forEach(function (n) {
            btns[b].dispatchEvent(new w.MouseEvent(n, { bubbles: true, cancelable: true, view: w }));
          });
          pressed = bt; break;
        }
      }
      return JSON.stringify({ ok: true, how: how, pressed: pressed });
    },

    // ---- grid toolbar funnel filter
    // Lists the grid's filter buttons (funnel icons) in screen order.
    _filterBtns: function () {
      var ds = docs(), out = [];
      for (var k = 0; k < ds.length; k++) {
        var els = ds[k].querySelectorAll('[title],[alt],[aria-label],img,[class*=ilter]');
        for (var i = 0; i < els.length; i++) {
          var el = els[i];
          var t = ((el.title || el.alt || el.getAttribute('aria-label') || '') + ' ' + (el.className && el.className.baseVal === undefined ? el.className : '') + ' ' + (el.src || '') + ' ' + (el.style && el.style.backgroundImage || '')).toLowerCase();
          if (!/filter|funnel/.test(t) || !vis(el)) continue;
          var r = el.getBoundingClientRect();
          if (r.width > 80 || r.height > 80) continue;
          var dup = false;
          for (var j = 0; j < out.length; j++) if (out[j].el.contains(el) || el.contains(out[j].el)) { dup = true; break; }
          if (!dup) out.push({ el: el, x: r.left, y: r.top, t: (el.title || el.alt || el.getAttribute('aria-label') || '').trim(), raw: t });
        }
      }
      out.sort(function (a, b) { return Math.abs(a.y - b.y) > 8 ? a.y - b.y : a.x - b.x; });
      return out;
    },

    filterButtons: function () {
      return JSON.stringify({ ok: true, items: this._filterBtns().map(function (b) { return b.t || b.raw.substring(0, 60); }) });
    },

    // Clicks the plain funnel: the one that is not "Filter..." (dialog) and not "Remove/Clear".
    clickFunnel: function () {
      var bs = this._filterBtns();
      if (!bs.length) return JSON.stringify({ ok: false, why: 'no filter buttons' });
      var pick = null;
      for (var i = 0; i < bs.length && !pick; i++) if (/quick|selection|select|row|value|toggle/.test(bs[i].raw)) pick = bs[i];
      if (!pick) {
        var plain = bs.filter(function (b) { return !/remove|clear|reset|undo|\.\.\.|advanced|dialog/.test(b.raw); });
        pick = plain.length > 1 ? plain[plain.length - 1] : (bs[2] || plain[0] || bs[bs.length - 1]);
      }
      var el = pick.el, w = el.ownerDocument.defaultView || window;
      var target = el.closest ? (el.closest('a,button,[role=button],[onclick],.dijitButton,td') || el) : el;
      var r = el.getBoundingClientRect();
      var o = { bubbles: true, cancelable: true, view: w, clientX: r.left + r.width / 2, clientY: r.top + r.height / 2 };
      ['mouseover', 'mousedown', 'mouseup', 'click'].forEach(function (n) { try { target.dispatchEvent(new w.MouseEvent(n, o)); } catch (e) {} });
      return JSON.stringify({ ok: true, picked: pick.t || pick.raw.substring(0, 60), count: bs.length });
    },

    // After the funnel: type the value into the filter box for the given column and apply it.
    fillColumnFilter: function (col, value) {
      function norm(x) { return (x || '').toLowerCase().replace(/[^a-z0-9]/g, ''); }
      var want = norm(col), ds = docs();
      function press(el) {
        var w = el.ownerDocument.defaultView || window;
        if (el.focus) el.focus();
        ['keydown', 'keypress', 'keyup'].forEach(function (n) {
          var e = new w.KeyboardEvent(n, { bubbles: true, cancelable: true, key: 'Enter', code: 'Enter', keyCode: 13, which: 13, charCode: n === 'keypress' ? 13 : 0 });
          // Chrome ignores keyCode/which in the constructor; the site's handlers read them.
          try { Object.defineProperty(e, 'keyCode', { get: function () { return 13; } }); } catch (x) {}
          try { Object.defineProperty(e, 'which', { get: function () { return 13; } }); } catch (x) {}
          if (n === 'keypress') { try { Object.defineProperty(e, 'charCode', { get: function () { return 13; } }); } catch (x) {} }
          el.dispatchEvent(e);
        });
        el.dispatchEvent(new w.Event('change', { bubbles: true }));
      }
      function clickBtn(scope, re) {
        var bs = scope.querySelectorAll('button,input[type=button],input[type=submit],.dijitButton,[role=button],a,span');
        for (var i = 0; i < bs.length; i++) {
          var t = ((bs[i].innerText || bs[i].value || bs[i].title || '') + '').trim();
          if (vis(bs[i]) && re.test(t)) {
            var w = bs[i].ownerDocument.defaultView || window;
            ['mousedown', 'mouseup', 'click'].forEach(function (n) { bs[i].dispatchEvent(new w.MouseEvent(n, { bubbles: true, cancelable: true, view: w })); });
            return t;
          }
        }
        return '';
      }
      for (var k = 0; k < ds.length; k++) {
        var d = ds[k];
        // 1) A filter dialog
        var dlgs = [].filter.call(d.querySelectorAll('[role=dialog],.dijitDialog,.dijitPopup,.dijitTooltipDialog'), vis);
        for (var a = 0; a < dlgs.length; a++) {
          var dlg = dlgs[a];
          var sels = dlg.querySelectorAll('select');
          for (var s1 = 0; s1 < sels.length; s1++) {
            for (var q = 0; q < sels[s1].options.length; q++) if (norm(sels[s1].options[q].text) === want) {
              sels[s1].selectedIndex = q; sels[s1].dispatchEvent(new Event('change', { bubbles: true }));
            }
          }
          var ins = [].filter.call(dlg.querySelectorAll('input[type=text],input:not([type]),textarea'), vis);
          if (ins.length) {
            var inp = ins[ins.length - 1];
            setVal(inp, value); press(inp);
            var b = clickBtn(dlg, /^(ok|apply|filter|search|go|find)$/i);
            return JSON.stringify({ ok: true, how: 'dialog', pressed: b });
          }
        }
        // 2) A filter row under the column header
        // grid column titles (th) first: the page filter above the grid has a "Price Node" label cell too
        var hd = null;
        ['[role=columnheader],th', 'td'].forEach(function (sel) {
          if (hd) return;
          var heads = d.querySelectorAll(sel);
          for (var h = 0; h < heads.length; h++) {
            if (vis(heads[h]) && norm(heads[h].innerText || heads[h].textContent) === want) { hd = heads[h]; break; }
          }
        });
        if (hd) {
          var hr = hd.getBoundingClientRect(), cx = hr.left + hr.width / 2;
          var all = [].filter.call(d.querySelectorAll('input[type=text],input:not([type]),input[type=search]'), vis);
          var bestIn = null, bestDy = 1e9;
          all.forEach(function (x) {
            var r = x.getBoundingClientRect();
            if (r.left <= cx && r.right >= cx && r.top >= hr.top - 4) {
              var dy = Math.abs(r.top - hr.bottom);
              if (dy < bestDy) { bestDy = dy; bestIn = x; }
            }
          });
          if (bestIn) {
            setVal(bestIn, value); press(bestIn);
            return JSON.stringify({ ok: true, how: 'filter row' });
          }
        }
      }
      // 3) Header text not readable: the InLine filter row has one cell per column, in the
      //    DIPC LMPs column order, so take the cell at that column's position.
      var order = ['intervalend', 'pricenode', 'finallmp', 'rtdlmp', 'apflag', 'aplmp', 'secflag', 'seclmp', 'psmflag', 'psmlmp'];
      var pos = order.indexOf(want);
      if (pos >= 0) {
        for (var k2 = 0; k2 < ds.length; k2++) {
          var cells = [].filter.call(ds[k2].querySelectorAll('th.inlineFilterCell,td.inlineFilterCell'), vis);
          cells.sort(function (x, y) { return x.getBoundingClientRect().left - y.getBoundingClientRect().left; });
          // a leading cell without a field (row selector) is not a column
          while (cells.length > order.length || (cells.length && !cells[0].querySelector('input,select') && cells.length > pos + 1)) cells.shift();
          if (cells.length > pos) {
            var box = cells[pos].querySelector('input[type=text],input:not([type]),input[type=search]');
            if (box) {
              setVal(box, value); press(box);
              return JSON.stringify({ ok: true, how: 'filter row cell ' + (pos + 1) + ' of ' + cells.length });
            }
          }
        }
      }
      return JSON.stringify({ ok: false, why: 'no filter box appeared' });
    },

    // Fallback: the page's own "Price Node" dropdown + Apply.
    selectAndApply: function (label, value) {
      function norm(x) { return (x || '').toLowerCase().replace(/[^a-z0-9]/g, ''); }
      var ds = docs();
      for (var k = 0; k < ds.length; k++) {
        var sels = ds[k].querySelectorAll('select');
        for (var i = 0; i < sels.length; i++) {
          var sl = sels[i];
          for (var q = 0; q < sl.options.length; q++) {
            if (norm(sl.options[q].text) === norm(value) || norm(sl.options[q].value) === norm(value)) {
              sl.selectedIndex = q;
              sl.dispatchEvent(new Event('change', { bubbles: true }));
              var d = ds[k], bs = d.querySelectorAll('button,input[type=button],input[type=submit],a,span,div');
              for (var b = 0; b < bs.length; b++) {
                var t = ((bs[b].innerText || bs[b].value || '') + '').trim();
                if (vis(bs[b]) && /^apply$/i.test(t)) {
                  var w = d.defaultView || window;
                  ['mousedown', 'mouseup', 'click'].forEach(function (n) { bs[b].dispatchEvent(new w.MouseEvent(n, { bubbles: true, cancelable: true, view: w })); });
                  return JSON.stringify({ ok: true, how: 'dropdown+apply' });
                }
              }
              return JSON.stringify({ ok: true, how: 'dropdown only' });
            }
          }
        }
      }
      return JSON.stringify({ ok: false, why: 'no dropdown option ' + value });
    },

    // Describes the filter controls on the page, for troubleshooting.
    diag: function (node) {
      var out = [], self = this;
      function short(x, n) { return (x || '').replace(/\s+/g, ' ').trim().substring(0, n || 160); }
      try {
        self._filterBtns().forEach(function (b, i) {
          var src = (b.el.src || (b.el.style && b.el.style.backgroundImage) || '').split('/').pop();
          out.push('btn' + i + ': title="' + short(b.t, 40) + '" tag=' + b.el.tagName + ' src=' + short(src, 40) + ' cls=' + short(String(b.el.className), 40));
        });
      } catch (e) { out.push('btn err ' + e); }
      var ds = docs();
      for (var k = 0; k < ds.length; k++) {
        var d = ds[k];
        [].forEach.call(d.querySelectorAll('select'), function (sl) {
          if (!vis(sl)) return;
          var ops = [].slice.call(sl.options, 0, 4).map(function (o) { return o.text; });
          var hit = [].some.call(sl.options, function (o) { return o.text.toLowerCase().indexOf(node.toLowerCase()) >= 0; });
          out.push('select name=' + sl.name + ' options=' + sl.options.length + ' has node=' + hit + ' first=' + ops.join('|'));
        });
        [].forEach.call(d.querySelectorAll('input:not([type=hidden])'), function (x) {
          if (!vis(x)) return;
          var r = x.getBoundingClientRect();
          out.push('input type=' + x.type + ' val="' + short(x.value, 30) + '" at ' + Math.round(r.left) + ',' + Math.round(r.top) + ' cls=' + short(String(x.className), 40));
        });
        [].forEach.call(d.querySelectorAll('input[type=submit],input[type=button],button'), function (b) {
          if (!vis(b) || !/acknowledge|^ok$/i.test((b.value || b.innerText || '').trim())) return;
          var box = b.parentElement;
          for (var up = 0; up < 6 && box && (box.innerText || '').trim().length < 40; up++) box = box.parentElement;
          out.push('notice (' + short(b.value || b.innerText, 20) + ' ' + short(b.getAttribute('onclick'), 60) + '): ' + short(box && box.innerText, 300));
        });
        [].forEach.call(d.querySelectorAll('[role=dialog],.dijitDialog,.dijitPopup,.dijitTooltipDialog'), function (dl) {
          if (vis(dl)) out.push('dialog: ' + short(dl.innerText, 200));
        });
        var lab = null;
        [].some.call(d.querySelectorAll('td,span,label,div'), function (e) {
          if (vis(e) && /^price\s*node$/i.test((e.innerText || '').trim())) { lab = e; return true; }
        });
        var fc = [].filter.call(d.querySelectorAll('th.inlineFilterCell,td.inlineFilterCell'), vis).map(function (c) {
          var f = c.querySelector('input,select');
          return Math.round(c.getBoundingClientRect().left) + (f ? ':' + f.tagName.toLowerCase() : ':-');
        });
        if (fc.length) out.push('filter cells: ' + fc.join(' '));
        var trs = [].filter.call(d.querySelectorAll('tr'), function (tr) { return tr.cells && tr.cells.length >= 6 && vis(tr); });
        var nodes = ((d.body && d.body.innerText) || '').match(/\b\d{2}[A-Z][A-Z0-9]+_[A-Z0-9]+\b/g) || [];
        out.push('data: rows(6+ cells)=' + trs.length + ' node names=' + nodes.length + (nodes.length ? ' e.g. ' + nodes.slice(0, 3).join(',') : '')
          + (trs[1] ? ' row2="' + short(trs[1].innerText, 120) + '"' : ''));
        var hs = [];
        [].forEach.call(d.querySelectorAll('th,[role=columnheader],.dgrid-cell,.dojoxGridCell,td'), function (e) {
          var t = short(e.innerText || e.textContent, 30);
          if (hs.length < 12 && /lmp|price\s*node|interval/i.test(t) && t.length < 30) {
            var r = e.getBoundingClientRect();
            hs.push(e.tagName + '.' + short(String(e.className), 20) + ' "' + t + '" ' + Math.round(r.left) + ',' + Math.round(r.top) + ' ' + Math.round(r.width) + 'x' + Math.round(r.height) + (vis(e) ? '' : ' hidden'));
          }
        });
        if (hs.length) out.push('headers: ' + hs.join(' | '));
        if (lab) out.push('label html: ' + short((lab.parentElement || lab).outerHTML, 400));
      }
      try {
        var g = JSON.parse(self.grid(node));
        self.whereNode(node).forEach(function (l) { out.unshift('node at: ' + l); });
        out.unshift('grid: kind=' + g.kind + ' ok=' + g.ok + ' heads=' + JSON.stringify(g.heads || []).substring(0, 120) + ' rows=' + (g.rows ? g.rows.length : 0)
          + (g.rows && g.rows[0] ? ' first=' + JSON.stringify(g.rows[0]).substring(0, 140) : ''));
      } catch (e) { out.unshift('grid err ' + e); }
      return JSON.stringify({ ok: true, text: out.slice(0, 40).join('\n') });
    },

    // Is the grid's inline filter row (boxes under the column headers) showing?
    inlineOpen: function () {
      var ds = docs();
      for (var k = 0; k < ds.length; k++) {
        var c = ds[k].querySelectorAll('.inlineFilterCell input, th.inlineFilterCell input');
        for (var i = 0; i < c.length; i++) if (vis(c[i])) return JSON.stringify({ ok: true });
      }
      return JSON.stringify({ ok: false });
    },

    // Sets the page's "Interval End" box and presses the page filter's Apply button.
    setIntervalEnd: function (value) {
      var ds = docs();
      for (var k = 0; k < ds.length; k++) {
        var d = ds[k], lab = null;
        var ls = d.querySelectorAll('.cssFiltersLabel, span, td, label');
        for (var i = 0; i < ls.length; i++) {
          if (vis(ls[i]) && /^interval\s*end$/i.test((ls[i].innerText || '').trim()) && !ls[i].closest('th')) { lab = ls[i]; break; }
        }
        if (!lab) continue;
        var row = lab.closest('tr') || lab.parentElement;
        var box = null;
        var ins = row.querySelectorAll('input[type=text],input:not([type])');
        for (var j = 0; j < ins.length; j++) if (vis(ins[j])) { box = ins[j]; break; }
        if (!box) {
          var all = d.querySelectorAll('input[type=text],input:not([type])');
          for (var a = 0; a < all.length; a++) if (vis(all[a]) && (lab.compareDocumentPosition(all[a]) & 4)) { box = all[a]; break; }
        }
        if (!box) return JSON.stringify({ ok: false, why: 'box not found' });
        var w = d.defaultView || window, before = box.value;
        try {
          var reg = w.dijit && w.dijit.registry, wid = reg && reg.getEnclosingWidget(box);
          if (wid && wid.set && wid.domNode && wid.domNode.contains(box)) wid.set('displayedValue', value);
        } catch (e) {}
        setVal(box, value);
        box.dispatchEvent(new w.Event('blur', { bubbles: true }));
        var btn = null, bs = d.querySelectorAll('input[type=button],button,input[type=submit]');
        for (var b = 0; b < bs.length; b++) {
          var t = ((bs[b].value || bs[b].innerText || '') + '').trim(), tt = bs[b].title || '';
          if (vis(bs[b]) && (/^apply$/i.test(t) || /apply page filter/i.test(tt))) { btn = bs[b]; break; }
        }
        if (btn) ['mousedown', 'mouseup', 'click'].forEach(function (n) { btn.dispatchEvent(new w.MouseEvent(n, { bubbles: true, cancelable: true, view: w })); });
        return JSON.stringify({ ok: true, before: before, now: box.value, applied: !!btn });
      }
      return JSON.stringify({ ok: false, why: 'label not found' });
    },

    // True when the DIPC LMPs display is open: breadcrumb names it and the grid has the LMP columns.
    // Market Result > Market Projections Displays > LMPs (HAP / DAP / WAP)?
    isProjPage: function () {
      var ds = docs(), crumb = false, node = false;
      for (var k = 0; k < ds.length; k++) {
        var t = txt(ds[k]).replace(/\s+/g, ' ');
        if (/Market Projections Displays\s*\S?\s*LMPs/i.test(t)) crumb = true;
        if (/Price Node/i.test(t)) node = true;
      }
      return JSON.stringify({ ok: crumb && node, crumb: crumb, node: node });
    },

    isLmpPage: function () {
      var ds = docs(), crumb = false, cols = false;
      for (var k = 0; k < ds.length; k++) {
        var t = txt(ds[k]);
        if (/Dipc Output Displays\s*\S?\s*DIPC LMPs/i.test(t.replace(/\s+/g, ' '))) crumb = true;
        if (/Price Node/i.test(t) && /Final LMP/i.test(t) && /RTD LMP/i.test(t)) cols = true;
      }
      return JSON.stringify({ ok: crumb && cols, crumb: crumb, cols: cols });
    },

    // Visible menu labels, for diagnostics.
    menus: function () {
      var ds = docs(), out = [];
      for (var k = 0; k < ds.length; k++) {
        var els = ds[k].querySelectorAll('[role=menuitem],.dijitMenuItemLabel,.dijitMenuBarItem,.dijitTreeLabel,[role=tab]');
        for (var i = 0; i < els.length; i++) {
          var t = (els[i].innerText || '').replace(/\s+/g, ' ').trim();
          if (t && vis(els[i]) && out.indexOf(t) < 0) out.push(t);
        }
      }
      return JSON.stringify({ ok: true, items: out.slice(0, 60) });
    },

    // Rows that start with an interval date/time, wherever they live (this site's grid puts
    // rows in separate tables). The header row is the one naming the columns.
    scanRows: function () {
      function c(x) { return ((x && (x.innerText || x.textContent)) || '').replace(/\s+/g, ' ').trim(); }
      var dt = /\d{1,2}\/\d{1,2}\/\d{4}\s+\d{1,2}:\d{2}/;
      var ds = docs(), rows = [], heads = [], seen = {};
      for (var k = 0; k < ds.length; k++) {
        var trs = ds[k].querySelectorAll('tr');
        for (var i = 0; i < trs.length; i++) {
          var tr = trs[i];
          if (tr.querySelector('tr') || tr.querySelector('input,select') || !vis(tr)) continue;
          var cells = [].map.call(tr.cells || [], c);
          if (cells.length < 3) continue;
          var low = cells.join('|').toLowerCase();
          if (/final\s*lmp/.test(low) && /node/.test(low) && cells.length > heads.length) { heads = cells; continue; }
          if (!dt.test(cells[0]) && !dt.test(cells[1] || '')) continue;
          var key = cells.join('|');
          if (seen[key]) continue;
          seen[key] = 1;
          rows.push(cells);
        }
      }
      return { heads: heads, rows: rows };
    },

    // Reads the LMP rows for one node straight from the page text:
    // "12/03/2026 15:05  14SRL_T1L1  6,114.80  6,114.80  'No'  35,136.66  N  6,114.80  N  6,114.80"
    textRows: function (node) {
      var heads = ['Interval End', 'Price Node', 'Final LMP', 'RTD LMP', 'AP Flag', 'AP LMP', 'SEC Flag', 'SEC LMP', 'PSM Flag', 'PSM LMP'];
      if (!node) return { heads: heads, rows: [] };
      var esc = node.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
      var dtRe = /^\d{1,2}\/\d{1,2}\/\d{4}$/;
      var ds = docs(), rows = [], seen = {};
      for (var k = 0; k < ds.length; k++) {
        var t = txt(ds[k]);
        var re = new RegExp('(\\d{1,2}/\\d{1,2}/\\d{4}\\s+\\d{1,2}:\\d{2})\\s+(' + esc + ')\\b((?:\\s+\\S+){0,8})', 'gi');
        var m;
        while ((m = re.exec(t)) !== null) {
          var rest = m[3].trim().split(/\s+/), vals = [];
          for (var i = 0; i < rest.length; i++) {
            if (dtRe.test(rest[i])) break; // next row started
            vals.push(rest[i].replace(/'/g, ''));
          }
          var key = m[1].replace(/\s+/g, ' ');
          if (seen[key]) continue;
          seen[key] = 1;
          rows.push([key, m[2]].concat(vals));
        }
      }
      return { heads: heads, rows: rows };
    },

    // Where the node's text sits in the page, for troubleshooting.
    whereNode: function (node) {
      var ds = docs(), out = [];
      for (var k = 0; k < ds.length && out.length < 2; k++) {
        var w = ds[k].createTreeWalker(ds[k].body, 4), n;
        while ((n = w.nextNode()) && out.length < 2) {
          if (n.nodeValue.indexOf(node) < 0) continue;
          var chain = [], e = n.parentElement;
          for (var i = 0; e && i < 6; i++, e = e.parentElement) chain.push(e.tagName + (e.className ? '.' + String(e.className).split(' ')[0] : ''));
          var row = n.parentElement && (n.parentElement.closest('tr') || n.parentElement.parentElement);
          out.push(chain.join('<') + ' | row text: ' + ((row && row.innerText) || '').replace(/\s+/g, ' ').substring(0, 120));
        }
      }
      return out;
    },

    // Data grids: ARIA grids, dojox grids, dgrid, then plain tables.
    grid: function (node) {
      var sc = this.scanRows();
      if (sc.rows.length) return JSON.stringify({ ok: true, heads: sc.heads, rows: sc.rows, total: '', kind: 'scan' });
      if (node) {
        var tr = this.textRows(node);
        if (tr.rows.length) return JSON.stringify({ ok: true, heads: tr.heads, rows: tr.rows, total: '', kind: 'text' });
      }
      function c(x) { return ((x && (x.innerText || x.textContent)) || '').replace(/\s+/g, ' ').trim(); }
      var ds = docs();
      for (var k = 0; k < ds.length; k++) {
        var d = ds[k];
        var grids = [].slice.call(d.querySelectorAll('[role=grid],[role=treegrid],.dojoxGrid,.dgrid'));
        var best = null, bestN = 0;
        grids.forEach(function (g) {
          if (!vis(g)) return;
          var n = g.querySelectorAll('[role=row],.dojoxGridRow,.dgrid-row').length;
          if (n > bestN) { best = g; bestN = n; }
        });
        if (!best) continue;
        var heads = [].map.call(best.querySelectorAll('[role=columnheader],.dojoxGridHeader th,.dgrid-header th'), c)
          .filter(function (h) { return h.length; });
        var rows = [];
        [].forEach.call(best.querySelectorAll('[role=row],.dojoxGridRow,.dgrid-row'), function (r) {
          if (r.querySelector('[role=columnheader]')) return;
          var cells = [].map.call(r.querySelectorAll('[role=gridcell],td.dojoxGridCell,td.dgrid-cell,td'), c);
          if (cells.length > 1 && cells.join('').length) rows.push(cells);
        });
        if (rows.length) return JSON.stringify({ ok: true, heads: heads, rows: rows, total: '', kind: 'grid' });
      }
      return this.table();
    },

    table: function () {
      var ds = docs(), best = null, bestRows = 1;
      for (var k = 0; k < ds.length; k++) {
        var ts = ds[k].querySelectorAll('table');
        for (var i = 0; i < ts.length; i++) {
          var rows = [].filter.call(ts[i].querySelectorAll('tr'), function (tr) {
            return tr.querySelectorAll('td').length >= 2 && !tr.querySelector('input,select');
          }).length;
          if (rows > bestRows && vis(ts[i]) && !ts[i].querySelector('table')) { best = ts[i]; bestRows = rows; }
        }
      }
      if (!best) return JSON.stringify({ ok: false });
      var trs = [].slice.call(best.querySelectorAll('tr')).filter(function (tr) { return !tr.querySelector('input,select'); });
      function cells(tr) {
        return [].map.call(tr.querySelectorAll('th,td'), function (c) { return (c.innerText || '').replace(/\s+/g, ' ').trim(); });
      }
      var heads = [], body = [];
      var th = best.querySelectorAll('thead th');
      if (th.length) {
        heads = [].map.call(th, function (h) { return (h.innerText || '').replace(/\s+/g, ' ').trim(); });
        body = [].slice.call(best.querySelectorAll('tbody tr')).filter(function (tr) { return !tr.querySelector('input,select'); }).map(function (tr) {
          return [].map.call(tr.querySelectorAll('td'), function (c) { return (c.innerText || '').replace(/\s+/g, ' ').trim(); });
        });
      } else {
        heads = cells(trs[0]);
        body = trs.slice(1).map(function (tr) { return cells(tr); });
      }
      body = body.filter(function (r) { return r.length > 1 && r.join('').length > 0; });
      var m = txt(ds[0]).match(/Total[^:\d]*[:\s]\s*([\d,]+)/i);
      return JSON.stringify({ ok: true, heads: heads, rows: body, total: m ? m[1] : '' });
    },

    page: function (dir) {
      var re = dir > 0 ? /^(next|next page|>|>>|›|»|more)$/i : /^(prev|previous|prev page|<|<<|‹|«)$/i;
      var ds = docs();
      for (var k = 0; k < ds.length; k++) {
        var bs = ds[k].querySelectorAll('a, button, input[type=button], input[type=submit], input[type=image], img[title], img[alt], [title], [role=button]');
        for (var i = 0; i < bs.length; i++) {
          var b = bs[i];
          if (!vis(b) || b.disabled) continue;
          var l = labelOf(b);
          var h = (b.getAttribute('aria-label') || '') + ' ' + (b.className || '') + ' ' + (b.title || '');
          var rel = dir > 0 ? /next/i : /prev/i;
          if (re.test(l) || (rel.test(h + ' ' + (b.alt || '') + ' ' + (b.src || '')) && !/last|first|end|begin/i.test(h + ' ' + (b.src || '')))) {
            var w = b.ownerDocument.defaultView || window;
            ['mousedown', 'mouseup', 'click'].forEach(function (n) { b.dispatchEvent(new w.MouseEvent(n, { bubbles: true, cancelable: true, view: w })); });
            return JSON.stringify({ r: 'ok' });
          }
        }
      }
      return JSON.stringify({ r: 'nf' });
    }
  };
})();
