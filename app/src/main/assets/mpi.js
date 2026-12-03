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
      var onLogon = /logon|login|signin/i.test(location.href);
      return JSON.stringify({
        login: !!p,
        app: !p && !onLogon && txt(document).length > 20,
        err: errText(),
        inst: /another instance of the application/i.test(txt(document)),
        url: location.href
      });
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

    table: function () {
      var ds = docs(), best = null, bestRows = 1;
      for (var k = 0; k < ds.length; k++) {
        var ts = ds[k].querySelectorAll('table');
        for (var i = 0; i < ts.length; i++) {
          var rows = ts[i].querySelectorAll('tr').length;
          if (rows > bestRows && vis(ts[i]) && !ts[i].querySelector('table')) { best = ts[i]; bestRows = rows; }
        }
      }
      if (!best) return JSON.stringify({ ok: false });
      var trs = [].slice.call(best.querySelectorAll('tr'));
      function cells(tr) {
        return [].map.call(tr.querySelectorAll('th,td'), function (c) { return (c.innerText || '').replace(/\s+/g, ' ').trim(); });
      }
      var heads = [], body = [];
      var th = best.querySelectorAll('thead th');
      if (th.length) {
        heads = [].map.call(th, function (h) { return (h.innerText || '').replace(/\s+/g, ' ').trim(); });
        body = [].slice.call(best.querySelectorAll('tbody tr')).map(function (tr) {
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
        var bs = ds[k].querySelectorAll('a, button, input[type=button], input[type=submit], input[type=image]');
        for (var i = 0; i < bs.length; i++) {
          var b = bs[i];
          if (!vis(b) || b.disabled) continue;
          var l = labelOf(b);
          var h = (b.getAttribute('aria-label') || '') + ' ' + (b.className || '') + ' ' + (b.title || '');
          var rel = dir > 0 ? /next/i : /prev/i;
          if (re.test(l) || (rel.test(h) && !/last|first/i.test(h))) { b.click(); return JSON.stringify({ r: 'ok' }); }
        }
      }
      return JSON.stringify({ r: 'nf' });
    }
  };
})();
