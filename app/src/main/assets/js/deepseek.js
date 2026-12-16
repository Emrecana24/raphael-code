/* ===== chat.deepseek.com sürücüsü =====
   Site arayüzünü değiştirirse CFG listelerini ve seçicileri güncelle. */
var preferFileInput = true;
var CFG = {
  input: [
    'textarea#chat-input',
    'textarea[data-testid="chat-input"]',
    'textarea[data-testid="chat_input"]',
    'textarea.d96f2d2a',
    'textarea.c92459f0',
    'textarea[placeholder*="DeepSeek" i]',
    'textarea[placeholder*="Message" i]',
    'textarea[placeholder*="Ask" i]',
    'textarea',
    'div[contenteditable="true"][role="textbox"]'
  ],
  login: ['input[type="password"]', 'input[name="password"]', 'form[action*="login" i]', 'button[data-testid*="login" i]']
};

var TH_RX = /^(?:deepthink(?:\s*\(r1\))?|deep\s*think|r1|derin\s*d[üu][şs][üu]n(?:me|ce)|深度思考)$/i;
var TH_SUB = /deepthink|deep\s*think|derin\s*d[üu][şs][üu]n|深度思考/i;
var WS_RX = /^(?:search|web\s*search|smart\s*search|internet|ara|web\x27?de\s*ara|ak[ıi]ll[ıi]\s*arama|联网搜索|智能搜索)$/i;
var WS_SUB = /(?:^|\b)(?:web\s*|smart\s*)?search(?:\b|$)|ak[ıi]ll[ıi]\s*arama|web\x27?de\s*ara|联网搜索|智能搜索/i;

var isLogin = function () {
  var p = location.pathname || '';
  if (/\/(sign_in|login|register)\b/i.test(p)) return true;
  if (firstVis(CFG.login)) return true;
  return false;
};

var inputEl = function () { return firstVis(CFG.input); };

var compRoot = function () {
  var ta = inputEl();
  if (!ta) return document;
  var f = ta.closest('._77cefa5,form');
  if (f && vis(f) && !Q('.ds-virtual-list,.ds-message', f)) return f;
  var best = ta.parentElement || document;
  for (var p = ta.parentElement, i = 0; p && p !== document.body && i < 5; p = p.parentElement, i++) {
    if (Q('.ds-virtual-list,.ds-message', p)) break;
    var r = p.getBoundingClientRect ? p.getBoundingClientRect() : null;
    if (r && r.height > window.innerHeight * 0.65) break;
    var hasCtl = !!(Q('input[type="file"],.ds-toggle-button,.ec4f5d61,.bf38813a', p));
    var bs = QA('button,[role="button"],.ds-icon-button,.ds-button', p).filter(vis);
    if (hasCtl || bs.length >= 2) {
      best = p;
      var par = p.parentElement;
      if (par && par !== document.body && !Q('.ds-virtual-list,.ds-message', par) && Q('.b40079d7,.ds-animated-size-item,.d5fa3d1b', par)) {
        var pr = par.getBoundingClientRect ? par.getBoundingClientRect() : null;
        if (!pr || pr.height <= window.innerHeight * 0.65) best = par;
      }
      break;
    }
  }
  return best;
};

var ctrlBtns = function () {
  return QA('.ds-toggle-button,button,[role="button"],.ds-icon-button,.ds-button', compRoot()).filter(function (el) {
    return vis(el) && !inChat(el) && !el.closest('.b40079d7,.ds-animated-size-item,.d5fa3d1b');
  });
};

var findToggle = function (rx, subRx) {
  var list = ctrlBtns();
  for (var i = 0; i < list.length; i++) {
    if (rx.test(lbl(list[i]))) return list[i];
  }
  for (var j = 0; j < list.length; j++) {
    var t = lbl(list[j]);
    if (t && t.length < 38 && subRx.test(t)) return list[j];
  }
  var all = QA('.ds-toggle-button,[role="button"],button').filter(function (el) {
    return vis(el) && !inChat(el) && !el.closest('.b40079d7,.ds-animated-size-item,.d5fa3d1b');
  });
  for (var k = 0; k < all.length; k++) if (rx.test(lbl(all[k]))) return all[k];
  for (var m = 0; m < all.length; m++) {
    var t2 = lbl(all[m]);
    if (t2 && t2.length < 38 && subRx.test(t2)) return all[m];
  }
  return null;
};

var isToggleOn = function (el) {
  if (!el) return false;
  var ap = el.getAttribute('aria-pressed');
  if (ap === 'true') return true;
  if (ap === 'false') return false;
  var ac = el.getAttribute('aria-checked');
  if (ac === 'true') return true;
  if (ac === 'false') return false;
  if (el.getAttribute('data-selected') === 'true' || el.getAttribute('data-active') === 'true' || el.getAttribute('data-state') === 'checked') return true;
  var cls = String(el.className || '');
  return /--selected\b|--active\b|\bselected\b|\bactive\b/i.test(cls);
};

var isToggleCtrl = function (b) {
  if (!b) return false;
  if (/ds-toggle-button/.test(String(b.className || ''))) return true;
  var t = lbl(b);
  return TH_RX.test(t) || WS_RX.test(t) || TH_SUB.test(t) || WS_SUB.test(t);
};

var isAttachCtrl = function (b) {
  if (!b) return false;
  var cls = String(b.className || '');
  var s = lbl(b) + ' ' + String(b.getAttribute('data-testid') || '') + ' ' + cls;
  if (/attach|upload|ekle|dosya|file|clip|paperclip|f02f0e25|文件|上传/i.test(s)) return true;
  var row = b.closest('.bf38813a') || b.parentElement;
  if (row && Q('input[type="file"]', row) && !/ds-button--primary|ds-button--circle/.test(cls)) return true;
  return false;
};

var sendSlotBtn = function () {
  var exp = firstVis([
    'button[aria-label*="Stop" i]', '[role="button"][aria-label*="Stop" i]',
    'button[aria-label*="Durdur" i]', '[role="button"][aria-label*="Durdur" i]',
    '[aria-label*="停止"]', '[class*="stop-button" i]',
    'button[aria-label*="Send" i]', '[role="button"][aria-label*="Send" i]',
    'button[aria-label*="Gönder" i]', '[role="button"][aria-label*="Gönder" i]',
    '[aria-label*="发送"]', 'button[type="submit"]'
  ]);
  if (exp && !inChat(exp)) return exp;
  var isShown = function (el) {
    if (!el) return false;
    if (vis(el)) return true;
    for (var p = el; p && p !== document.body; p = p.parentElement) {
      var cs = window.getComputedStyle(p);
      if (cs.display === 'none' || cs.visibility === 'hidden') return false;
    }
    return true;
  };
  var cr = compRoot();
  var pri = QA('.bf38813a .ds-button--primary, .bf38813a .ds-button--circle, .ds-button--primary.ds-button--circle', cr).filter(function (b) {
    return vis(b) && !inChat(b) && !isToggleCtrl(b) && !isAttachCtrl(b);
  });
  if (pri.length) return pri[pri.length - 1];
  var pri2 = QA('.bf38813a .ds-button--primary, .bf38813a .ds-button--circle, .ds-button--primary.ds-button--circle').filter(function (b) {
    return !inChat(b) && !isToggleCtrl(b) && !isAttachCtrl(b) && isShown(b);
  });
  if (pri2.length) return pri2[pri2.length - 1];
  var cands = ctrlBtns().filter(function (b) {
    return !isToggleCtrl(b) && !isAttachCtrl(b) && b.tagName.toLowerCase() !== 'input';
  });
  if (!cands.length) return null;
  cands.sort(function (a, b) {
    var ra = a.getBoundingClientRect(), rb = b.getBoundingClientRect();
    var dy = (rb.top + rb.height / 2) - (ra.top + ra.height / 2);
    if (Math.abs(dy) > 18) return dy;
    return rb.right - ra.right;
  });
  return cands[0];
};

var hasComposerAtts = function () {
  if (topAtts().length) return true;
  var sc = compRoot();
  if (!sc || sc === document) return false;
  return QA('.ds-animated-size-item,.d5fa3d1b,img[src^="blob:"],[class*="file-card"],[class*="file-item"],[class*="ds-file"]', sc).some(function (e) {
    return vis(e) && !inChat(e) && !e.closest('textarea,[contenteditable="true"]');
  });
};

var isEmptyInp = function (ta) {
  if (!ta) return true;
  var v = ta.tagName === 'TEXTAREA' || ta.tagName === 'INPUT' ? ta.value : (ta.innerText || ta.textContent || '');
  return !String(v || '').trim();
};

var isStopBtn = function (b) {
  if (!b) return false;
  var s = norm((b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('title') || '') + ' ' + (b.className || ''));
  if (/\bstop\b|durdur|停止|stop-button/.test(s)) return true;
  var rects = QA('svg rect', b);
  for (var i = 0; i < rects.length; i++) {
    var rc = rects[i], fl = (rc.getAttribute('fill') || '').toLowerCase(), rw = parseFloat(rc.getAttribute('width') || '0');
    if (fl !== 'none' && fl !== 'transparent' && rw >= 4 && rw <= 18) return true;
  }
  var ta = inputEl();
  if (ta && isEmptyInp(ta) && !hasComposerAtts() && !isDis(b)) return true;
  return false;
};

var findStopBtn = function () {
  var expStop = firstVis([
    'button[aria-label*="Stop" i]', '[role="button"][aria-label*="Stop" i]',
    'button[aria-label*="Durdur" i]', '[role="button"][aria-label*="Durdur" i]',
    '[aria-label*="停止"]', '[class*="stop-button" i]'
  ]);
  if (expStop && !inChat(expStop)) return expStop;
  var sb = sendSlotBtn();
  return (sb && isStopBtn(sb)) ? sb : null;
};

var msgTurns = function () {
  var all = QA('.ds-message').filter(function (m) {
    return !!(Q('.ds-markdown, .ds-think-content, ._74c0879', m));
  });
  if (all.length) return all;
  var out = [];
  QA('.ds-markdown').filter(function (n) {
    return !n.closest('.ds-think-content') && !(n.parentElement && n.parentElement.closest('.ds-markdown'));
  }).forEach(function (n) {
    var p = n.closest('[class*="message"],[data-message-id]') || n.parentElement || n;
    if (out.indexOf(p) < 0) out.push(p);
  });
  return out;
};

var userTurns = function () {
  var ds = QA('.ds-message').filter(function (m) {
    return !Q('.ds-markdown, .ds-think-content, ._74c0879', m);
  });
  return ds.length ? ds : QA('.fbb737a4');
};

var modelCount = function () { return msgTurns().length; };

var hasActBar = function (el) {
  if (!el) return false;
  if (Q('.ds-icon-button, button[aria-label*="Copy" i], button[aria-label*="Kopyala" i], [aria-label*="Sesli" i], [aria-label*="Read" i], [aria-label*="maliyeti" i], [aria-label*="cost" i], [aria-label*="Regenerate" i], [aria-label*="Yeniden" i]', el)) return true;
  return QA('[role="button"].ds-button, button', el).length >= 3;
};

var turnHasActions = function (t) {
  if (!t) return false;
  var checkSib = function (el) {
    var s = el ? el.nextElementSibling : null;
    for (var i = 0; i < 2 && s; i++, s = s.nextElementSibling) {
      if (hasActBar(s)) return true;
    }
    return false;
  };
  if (checkSib(t)) return true;
  if (t.parentElement && checkSib(t.parentElement)) return true;
  var mds = QA('.ds-markdown', t).filter(function (n) { return !n.closest('.ds-think-content'); });
  for (var i = 0; i < mds.length; i++) if (checkSib(mds[i])) return true;
  return false;
};

var thActiveIn = function (t) {
  if (!t) return false;
  var th = Q('.ds-think-content', t);
  if (!th) return false;
  var hasReply = replyNodes(t).length > 0 && replyNodes(t).some(function (n) { return (n.textContent || '').trim().length > 0; });
  if (hasReply) return false;
  var txt = (t.innerText || '').slice(0, 140);
  if (/thought for|saniye düşündü|saniye düşünüldü|düşündü|düşünüldü|已深度思考/i.test(txt)) return false;
  if (/thinking|düşünüyor|思考中/i.test(txt)) return true;
  return !turnHasActions(t);
};

var isGen = function () {
  if (findStopBtn()) return true;
  var ts = msgTurns();
  if (ts.length) {
    var lt = ts[ts.length - 1];
    if (Q('.ds-loading,[class*="streaming"],[class*="typing"]', lt)) return true;
    if (thActiveIn(lt) && !turnHasActions(lt)) return true;
  }
  return false;
};

var replyNodes = function (cont) {
  return QA('.ds-markdown', cont).filter(function (n) {
    return !inTh(n, cont) && !n.closest('.ds-think-content') && !(n.parentElement && n.parentElement.closest('.ds-markdown'));
  });
};

var thText = function (t, nc) {
  var out = [];
  QA('.ds-think-content', t).forEach(function (el) {
    var s = safeMd(el, nc);
    if (!s) s = (el.textContent || '').trim();
    if (s) out.push(s);
  });
  return out.join('\n\n');
};

var turnsFor = function (m0) {
  var conts = msgTurns();
  if (!conts.length) return [];
  if (m0 >= 0 && m0 < conts.length) return conts.slice(m0);
  return [conts[conts.length - 1]];
};

var snap = function (m0) {
  var conts = msgTurns(), turns = turnsFor(m0), nodes = [], imgs = [], thOn = false, hasTh = false;
  turns.forEach(function (t) {
    replyNodes(t).forEach(function (n) { nodes.push(n); });
    imgsIn(t).forEach(function (u) { if (imgs.indexOf(u) < 0) imgs.push(u); });
    if (Q('.ds-think-content', t)) hasTh = true;
    if (thActiveIn(t) && isGen()) thOn = true;
  });
  var raw = nodes.map(function (n) { return n.textContent || ''; }).join('\n');
  return {
    turns: turns, nodes: nodes, imgs: imgs, rawLen: raw.length, thOn: thOn, hasTh: hasTh,
    cur: conts.length + ':' + raw.length + ':' + raw.slice(-48) + '|' + imgs.length + ':' + (imgs.length ? imgs[imgs.length - 1].slice(-30) : '')
  };
};

var putEditable = async function (el, txt) {
  el.focus();
  document.execCommand('selectAll', false, null);
  document.execCommand('delete', false, null);
  try {
    var dt = new DataTransfer();
    dt.setData('text/plain', txt);
    el.dispatchEvent(new ClipboardEvent('paste', { clipboardData: dt, bubbles: true, cancelable: true }));
  } catch (e) {}
  await sleep(200);
  if (!(el.innerText || el.textContent || '').trim()) {
    el.textContent = txt;
    el.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: txt }));
  }
};

ops.send = async function (a) {
  var ta = await waitFor(inputEl, 10000);
  if (!ta) return { ok: false, err: 'mesaj-kutusu-yok' };
  var m0 = modelCount(), u0 = userTurns().length, base = snap().cur;
  ta.focus();
  if (a.text) {
    if (ta.tagName === 'TEXTAREA' || ta.tagName === 'INPUT') setNative(ta, a.text);
    else await putEditable(ta, a.text);
  }
  await sleep(250);
  var btn = await waitFor(function () {
    var b = sendSlotBtn();
    return (b && !isDis(b) && !isStopBtn(b)) ? b : null;
  }, a.waitSend || 6000);
  var hasProg = function () { return modelCount() > m0 || isGen() || userTurns().length > u0 || snap().cur !== base; };
  var isSent = function () { return hasProg() || (!!a.text && isEmptyInp(ta)); };
  var sendEnter = function () { ta.focus(); ['keydown', 'keypress', 'keyup'].forEach(function (t) { ta.dispatchEvent(new KeyboardEvent(t, { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true })); }); };
  var clickDs = function (el) { if (!el) return; try { if (el.scrollIntoView) el.scrollIntoView({ block: 'nearest' }); } catch (e) {} try { if (typeof PointerEvent === 'function') el.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, cancelable: true, view: window, pointerId: 1, pointerType: 'touch', isPrimary: true, buttons: 1 })); } catch (e) {} try { el.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true, view: window, buttons: 1 })); } catch (e) {} try { if (typeof PointerEvent === 'function') el.dispatchEvent(new PointerEvent('pointerup', { bubbles: true, cancelable: true, view: window, pointerId: 1, pointerType: 'touch', isPrimary: true, buttons: 0 })); } catch (e) {} try { el.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, cancelable: true, view: window, buttons: 0 })); } catch (e) {} try { el.click(); } catch (e) { press(el); } };
  if (btn) {
    try { btn.click(); } catch (e) {}
    if (!(await waitFor(isSent, 500, 100))) {
      var b2 = sendSlotBtn();
      if (b2 && !isDis(b2) && !isStopBtn(b2)) { clickDs(b2); await waitFor(isSent, 500, 100); }
    }
    if (!isSent()) sendEnter();
  } else { sendEnter(); }
  var started = await waitFor(hasProg, 10000, 200);
  if (started) return { ok: true, m0: m0, base: base };
  var sb = sendSlotBtn(), ap = QA('.bf38813a .ds-button--primary, .ds-button--primary.ds-button--circle'), p0 = ap.length ? ap[ap.length - 1] : null;
  return { ok: false, err: 'gonderilemedi (btn=' + (!!btn) + ',sb=' + (!!sb) + ',ap=' + ap.length + ',v=' + (p0 ? vis(p0) : '-') + ',ic=' + (p0 ? inChat(p0) : '-') + ',tg=' + (p0 ? isToggleCtrl(p0) : '-') + ',at=' + (p0 ? isAttachCtrl(p0) : '-') + ',ta=' + (ta.value || '').length + ')' };
};

ops.setThinking = async function (a) {
  var want = a.level === 'on' || a.level === true;
  var btn = await waitFor(function () { return findToggle(TH_RX, TH_SUB); }, 3000);
  if (!btn) return { ok: false, silent: !a.strict && !want, err: 'dusunme-butonu-yok' };
  if (isToggleOn(btn) === want) return { ok: true, already: true };
  press(btn);
  var ok = await waitFor(function () { return isToggleOn(btn) === want; }, 1200, 150);
  return { ok: !!ok, active: isToggleOn(btn), err: ok ? '' : 'degismedi' };
};

ops.setWebSearch = async function (a) {
  var want = !!a.enabled;
  var btn = await waitFor(function () { return findToggle(WS_RX, WS_SUB); }, 3000);
  if (!btn) return { ok: false, silent: !a.strict && !want, err: 'arama-butonu-yok' };
  if (isToggleOn(btn) === want) return { ok: true, already: true };
  press(btn);
  var ok = await waitFor(function () { return isToggleOn(btn) === want; }, 1200, 150);
  return { ok: !!ok, active: isToggleOn(btn), err: ok ? '' : 'degismedi' };
};

var origOpenMenu = openUploadMenu;
openUploadMenu = async function () {
  var ok = await origOpenMenu();
  if (ok) return true;
  var cands = ctrlBtns().filter(function (b) { return isAttachCtrl(b); });
  if (cands.length) { press(cands[0]); await sleep(500); return true; }
  return false;
};

var uqText = function (uq) {
  var c = uq.cloneNode(true);
  QA('button,[role="button"],.ds-icon-button,.ds-collapsible-text-toggle-button,svg', c).forEach(function (x) { x.remove(); });
  return (c.innerText || c.textContent || '').trim();
};

ops.listChats = async function () {
  var links = function () { return QA('a[href*="/a/chat/s/"]').filter(vis); };
  var opened = false;
  if (!links().length) {
    var mb = firstVis([
      'button[aria-label*="sidebar" i]', 'button[aria-label*="menu" i]', 'button[aria-label*="history" i]',
      '[role="button"][aria-label*="sidebar" i]', '[role="button"][aria-label*="menu" i]'
    ]);
    if (!mb) {
      var topBtns = QA('button,[role="button"],.ds-icon-button').filter(function (b) {
        if (!vis(b) || inChat(b)) return false;
        var r = b.getBoundingClientRect();
        return r.top < 100 && r.left < 100;
      });
      if (topBtns.length) mb = topBtns[0];
    }
    if (mb) { press(mb); opened = true; }
  }
  await waitFor(function () { return links().length > 0; }, 4500, 250);
  await sleep(300);
  var seen = {}, list = [];
  QA('a[href*="/a/chat/s/"]').forEach(function (a) {
    var href = a.getAttribute('href') || '';
    if (!href || seen[href]) return;
    seen[href] = 1;
    var tt = Q('.c08e6e93', a);
    var title = (tt ? (tt.innerText || tt.textContent) : (a.innerText || a.textContent || a.getAttribute('aria-label') || '')).replace(/\s+/g, ' ').trim() || 'Sohbet';
    try { list.push({ title: title, href: href, url: new URL(href, location.origin).href }); } catch (e) {}
  });
  if (opened) {
    var cb = firstVis(['button[aria-label*="close" i]', '[role="button"][aria-label*="close" i]', '._4cbcd96', '.b8812f16 ._7d1f5e2']);
    if (cb) { press(cb); await sleep(200); }
  }
  return { ok: true, chats: list };
};

ops.readChat = async function () {
  var ok = await waitFor(function () { return QA('.ds-message, .ds-markdown, .fbb737a4').length > 0; }, 12000, 300);
  if (!ok) return { ok: false, err: 'sohbet-yuklenemedi' };
  var prev = '', st = 0;
  for (var w = 0; w < 12; w++) {
    var ds = QA('.ds-message, .ds-markdown');
    var cur = ds.length + ':' + ds.map(function (x) { return (x.textContent || '').length; }).join(',');
    if (cur === prev && !isGen()) { if (++st >= 2) break; } else { prev = cur; st = 0; }
    await sleep(350);
  }
  var exp = QA('.ds-collapsible-text-toggle-button').filter(vis);
  if (exp.length) {
    exp.forEach(function (b) {
      var box = b.closest('.fbb737a4');
      var ct = box ? Q('.ds-collapsible-text', box) : null;
      var txt = ct ? (ct.innerText || ct.textContent || '').trim() : '';
      if (txt.slice(-1) === '…' || (ct && ct.scrollHeight > ct.clientHeight + 2)) press(b);
    });
    await sleep(250);
  }
  var out = [];
  var allMsg = QA('.ds-message');
  if (allMsg.length) {
    allMsg.forEach(function (el) {
      if (Q('.ds-markdown, .ds-think-content, ._74c0879', el)) {
        var mt = replyNodes(el).map(function (n) { return safeMd(n, true); }).filter(Boolean).join('\n\n');
        var mim = imgsIn(el);
        if (mt || mim.length) out.push({ role: 'a', text: mt, imgs: mim });
      } else {
        var ut = uqText(el), uim = imgsIn(el);
        if (ut || uim.length) out.push({ role: 'u', text: ut, imgs: uim });
      }
    });
  } else {
    var items = [];
    QA('.fbb737a4').forEach(function (el) { items.push({ el: el, r: 'u' }); });
    QA('.ds-markdown').filter(function (n) {
      return !n.closest('.ds-think-content') && !(n.parentElement && n.parentElement.closest('.ds-markdown'));
    }).forEach(function (el) { items.push({ el: el, r: 'a' }); });
    items.sort(function (a, b) {
      return (a.el.compareDocumentPosition(b.el) & 4) ? -1 : 1;
    });
    items.forEach(function (it) {
      if (it.r === 'u') { var t = uqText(it.el); if (t) out.push({ role: 'u', text: t, imgs: [] }); }
      else { var mt = safeMd(it.el, true); if (mt) out.push({ role: 'a', text: mt, imgs: [] }); }
    });
  }
  return out.length ? { ok: true, turns: out } : { ok: false, err: 'mesaj-bulunamadi' };
};

window.__rph = {
  ver: VER, site: 'deepseek',
  probe: function () {
    var login = isLogin();
    return { url: location.href, login: login, guest: false, ready: !login && !!inputEl(), gen: isGen(), m: modelCount() };
  },
  state: function (sig, m0, base, sawGen) {
    var o = { m: 0, gen: false, sig: sig, fresh: false };
    try {
      var m = modelCount(); o.m = m; o.gen = isGen();
      var sn = snap(m0);
      o.dbg = 'm=' + m + ' dugum=' + sn.nodes.length + ' len=' + sn.rawLen + ' img=' + sn.imgs.length;
      o.thOn = sn.thOn;
      if (sn.hasTh && (sn.thOn || !sn.nodes.length || !sig)) {
        var th = sn.turns.map(function (t) { return thText(t, !sig); }).filter(Boolean).join('\n\n');
        if (th) o.th = th;
      }
      o.fresh = m0 < 0 || m > m0 || (!!sawGen && sn.cur !== base);
      if (!o.fresh) return o;
      o.sig = sn.cur;
      if (sn.cur !== sig) {
        o.text = sn.nodes.map(function (n) { return safeMd(n, !sig); }).filter(Boolean).join('\n\n');
        o.imgs = sn.imgs;
      }
    } catch (e) { o.err = String(e); }
    return o;
  },
  stop: function () {
    var sb = findStopBtn();
    if (sb) { press(sb); return { ok: true }; }
    return { ok: false };
  },
  run: runOp
};
