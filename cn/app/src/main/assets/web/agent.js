/* ==========================================================================
   SIGNAL/DECK page agent
   Injected into every crawled document. Provides:
     - a probe protocol for the native engine (select / extract / attr / count)
     - the visual element picker used by LIVE SCOPE and the studio
   Everything is namespaced and idempotent so re-injection is harmless.
   ========================================================================== */
(function () {
  if (window.__sdeck && window.__sdeck.version) {
    return;
  }

  var SD = {};
  SD.version = '1.4.0';
  SD.pickMode = false;
  SD.highlight = null;
  SD.lastPick = null;

  /* ------------------------------------------------------------------ css path */
  function cssEscape(s) {
    try {
      if (window.CSS && CSS.escape) return CSS.escape(s);
    } catch (e) {}
    return String(s).replace(/[^a-zA-Z0-9_-]/g, function (c) {
      return '\\' + c;
    });
  }

  function uniqueId(el) {
    if (!el.id) return null;
    try {
      var found = document.querySelectorAll('#' + cssEscape(el.id));
      if (found.length === 1) return '#' + cssEscape(el.id);
    } catch (e) {}
    return null;
  }

  function hasStableClass(cls) {
    if (!cls) return false;
    if (cls.length > 40) return false;
    if (/^(hover|active|focus|is-|js-|ng-|css-)/i.test(cls)) return false;
    if (/[0-9a-f]{6,}/i.test(cls)) return false;
    return /^[a-zA-Z][a-zA-Z0-9_-]*$/.test(cls);
  }

  function uniqueClassSelector(el, tag) {
    var classes = (el.className && typeof el.className === 'string')
      ? el.className.trim().split(/\s+/) : [];
    for (var i = 0; i < classes.length; i++) {
      var c = classes[i];
      if (!hasStableClass(c)) continue;
      var sel = tag + '.' + cssEscape(c);
      try {
        var found = document.querySelectorAll(sel);
        if (found.length >= 1 && found.length <= 12) return sel;
      } catch (e) {}
    }
    return null;
  }

  // comma lists are native to querySelectorAll; this only trims/dedupes the parts so the
  // picker never builds a path from a multi-target selector
  function splitList(sel) {
    var out = [];
    String(sel || '').split(',').forEach(function (p) {
      var t = p.trim();
      if (t && out.indexOf(t) < 0) { out.push(t); }
    });
    return out;
  }

  function nthOfType(el) {
    var parent = el.parentElement;
    if (!parent) return null;
    var same = 0, idx = -1;
    for (var i = 0; i < parent.children.length; i++) {
      if (parent.children[i].tagName === el.tagName) {
        same++;
        if (parent.children[i] === el) idx = same;
      }
    }
    if (idx <= 0) return null;
    return ':nth-of-type(' + idx + ')';
  }

  // a comma list can never describe one element; keep the first part if a selector that
  // came from elsewhere is passed in
  function singlePath(sel) {
    var parts = splitList(sel);
    return parts.length ? parts[0] : '';
  }

  SD.singlePath = singlePath;

  SD.cssPath = function (el, maxDepth) {
    maxDepth = maxDepth || 4;
    if (!el || el.nodeType !== 1) return 'body';
    if (el === document.body) return 'body';
    var parts = [];
    var node = el;
    var depth = 0;
    while (node && node.nodeType === 1 && node !== document.documentElement && depth < maxDepth) {
      var idSel = uniqueId(node);
      if (idSel) {
        parts.unshift(idSel);
        break;
      }
      var tag = node.tagName.toLowerCase();
      if (tag === 'body') {
        parts.unshift('body');
        break;
      }
      var classSel = uniqueClassSelector(node, tag);
      if (classSel) {
        parts.unshift(classSel);
      } else {
        var nth = nthOfType(node);
        parts.unshift(tag + (nth ? nth : ''));
      }
      node = node.parentElement;
      depth++;
    }
    var path = parts.join(' > ');
    try {
      if (document.querySelectorAll(path).length === 0) {
        // fallback: shallower path
        return SD.cssPath(el.parentElement, maxDepth) + ' ' + el.tagName.toLowerCase();
      }
    } catch (e) {}
    return path;
  };

  /* signature that survives list re-renders: used by the recorder to generalise */
  SD.rowSignature = function (el) {
    var node = el;
    var classes = [];
    var depth = 0;
    while (node && node.nodeType === 1 && depth < 5) {
      var t = node.tagName.toLowerCase();
      var c = (node.className && typeof node.className === 'string')
        ? node.className.trim().split(/\s+/).filter(hasStableClass) : [];
      classes.push(t + (c.length ? '.' + c[0] : ''));
      node = node.parentElement;
      depth++;
    }
    return classes.reverse().join(' > ');
  };

  SD.describe = function (el) {
    if (!el || el.nodeType !== 1) return null;
    var rect = el.getBoundingClientRect();
    var text = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
    return {
      tag: el.tagName.toLowerCase(),
      id: el.id || '',
      cls: (el.className && typeof el.className === 'string') ? el.className : '',
      selector: SD.cssPath(el),
      signature: SD.rowSignature(el),
      text: text.slice(0, 220),
      html: (el.outerHTML || '').slice(0, 420),
      href: el.getAttribute ? (el.getAttribute('href') || '') : '',
      src: el.getAttribute ? (el.getAttribute('src') || '') : '',
      attrs: (function () {
        var o = {};
        if (!el.attributes) return o;
        for (var i = 0; i < Math.min(el.attributes.length, 12); i++) {
          var a = el.attributes[i];
          o[a.name] = (a.value || '').slice(0, 120);
        }
        return o;
      })(),
      rect: {
        x: Math.round(rect.left), y: Math.round(rect.top),
        w: Math.round(rect.width), h: Math.round(rect.height)
      },
      siblings: (function () {
        if (!el.parentElement) return 0;
        var sig = el.tagName.toLowerCase();
        var parentCls = (el.parentElement.className && typeof el.parentElement.className === 'string')
          ? '.' + (el.parentElement.className.trim().split(/\s+/)[0] || '') : '';
        try {
          return document.querySelectorAll(el.parentElement.tagName.toLowerCase()
            + parentCls + ' > ' + sig).length;
        } catch (e) { return 1; }
      })()
    };
  };

  /* ------------------------------------------------------------------ highlight */
  function ensureHighlight() {
    if (SD.highlight && document.body.contains(SD.highlight)) return SD.highlight;
    var box = document.createElement('div');
    box.setAttribute('data-sdeck', 'highlight');
    box.style.cssText = [
      'position:fixed', 'z-index:2147483646', 'pointer-events:none',
      'border:1.5px solid #22D3EE', 'background:rgba(34,211,238,0.14)',
      'border-radius:3px', 'box-shadow:0 0 0 1px rgba(0,0,0,.5),0 0 18px rgba(34,211,238,.35)',
      'transition:all .06s linear', 'display:none'
    ].join(';');
    var label = document.createElement('div');
    label.setAttribute('data-sdeck', 'label');
    label.style.cssText = [
      'position:fixed', 'z-index:2147483647', 'pointer-events:none',
      'font:600 10px/1.4 monospace', 'color:#04141A', 'background:#22D3EE',
      'padding:2px 5px', 'border-radius:3px', 'display:none', 'white-space:nowrap',
      'letter-spacing:.06em'
    ].join(';');
    document.body.appendChild(box);
    document.body.appendChild(label);
    SD.highlight = box;
    SD.label = label;
    return box;
  }

  function paintHighlight(el) {
    var box = ensureHighlight();
    if (!el) {
      box.style.display = 'none';
      if (SD.label) SD.label.style.display = 'none';
      return;
    }
    var r = el.getBoundingClientRect();
    box.style.display = 'block';
    box.style.left = r.left + 'px';
    box.style.top = r.top + 'px';
    box.style.width = r.width + 'px';
    box.style.height = r.height + 'px';
    if (SD.label) {
      var tag = el.tagName.toLowerCase();
      var cls = (el.className && typeof el.className === 'string')
        ? '.' + (el.className.trim().split(/\s+/)[0] || '') : '';
      SD.label.textContent = tag + cls;
      SD.label.style.display = 'block';
      SD.label.style.left = Math.max(2, r.left) + 'px';
      SD.label.style.top = Math.max(2, r.top - 16) + 'px';
    }
  }

  /* ------------------------------------------------------------------ picker */
  var pickHandler = null;
  var moveHandler = null;
  var scrollHandler = null;

  SD.startPick = function () {
    if (SD.pickMode) return;
    SD.pickMode = true;
    var style = document.createElement('style');
    style.setAttribute('data-sdeck', 'pick-style');
    style.textContent = '.__sdeck-pick, .__sdeck-pick * { cursor: crosshair !important; }';
    document.head.appendChild(style);
    document.documentElement.classList.add('__sdeck-pick');

    moveHandler = function (ev) {
      var el = document.elementFromPoint(ev.clientX, ev.clientY);
      if (el && el.getAttribute && el.getAttribute('data-sdeck')) return;
      paintHighlight(el);
    };
    pickHandler = function (ev) {
      ev.preventDefault();
      ev.stopPropagation();
      var el = document.elementFromPoint(ev.clientX, ev.clientY);
      if (el && el.getAttribute && el.getAttribute('data-sdeck')) return;
      var info = SD.describe(el);
      SD.lastPick = info;
      paintHighlight(el);
      SD.notify({ type: 'pick', info: info });
      SD.stopPick();
    };
    document.addEventListener('mousemove', moveHandler, true);
    document.addEventListener('click', pickHandler, true);
    scrollHandler = function () {
      if (SD.label) SD.label.style.display = 'none';
      if (SD.highlight) SD.highlight.style.display = 'none';
    };
    window.addEventListener('scroll', scrollHandler, true);
    SD.notify({ type: 'pick-start' });
  };

  SD.stopPick = function () {
    SD.pickMode = false;
    var style = document.querySelector('style[data-sdeck="pick-style"]');
    if (style && style.parentNode) style.parentNode.removeChild(style);
    document.documentElement.classList.remove('__sdeck-pick');
    if (moveHandler) document.removeEventListener('mousemove', moveHandler, true);
    if (pickHandler) document.removeEventListener('click', pickHandler, true);
    // the scroll handler used to be anonymous, so every pick leaked one on window
    if (scrollHandler) window.removeEventListener('scroll', scrollHandler, true);
    moveHandler = pickHandler = scrollHandler = null;
    paintHighlight(null);
  };

  /* ------------------------------------------------------------------ bridge */
  SD.notify = function (payload) {
    try {
      var msg = JSON.stringify(payload);
      if (window.SignalDeck && window.SignalDeck.onPageEvent) {
        window.SignalDeck.onPageEvent(msg);
      }
    } catch (e) {}
  };

  /* ------------------------------------------------------------------ probe api */
  function all(sel) {
    try {
      return Array.prototype.slice.call(document.querySelectorAll(sel));
    } catch (e) {
      return [];
    }
  }

  SD.count = function (sel) {
    return all(sel).length;
  };

  SD.texts = function (sel, limit) {
    limit = limit || 80;
    return all(sel).slice(0, limit).map(function (el) {
      return (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
    });
  };

  SD.attr = function (sel, name, limit) {
    limit = limit || 80;
    return all(sel).slice(0, limit).map(function (el) {
      return el.getAttribute(name) || '';
    });
  };

  SD.table = function (sel, limit) {
    limit = limit || 200;
    var rows = all(sel).slice(0, limit);
    return rows.map(function (tr) {
      return Array.prototype.slice.call(tr.children).map(function (td) {
        return (td.innerText || td.textContent || '').replace(/\s+/g, ' ').trim();
      });
    });
  };

  /* ------------------------------------------------------------------ template extract */
  function resolveToken(expr, scope) {
    if (!scope) return '';
    var e = String(expr).trim();
    var low = e.toLowerCase();
    if (low === 'text' || low === '.text' || low === 't')
      return (scope.innerText || scope.textContent || '').replace(/\s+/g, ' ').trim();
    if (low === 'html') return scope.innerHTML || '';
    if (low === 'outer') return scope.outerHTML || '';
    if (low === 'href') {
      // the scope itself may be the anchor
      var a = (scope.tagName === 'A') ? scope : (scope.querySelector ? scope.querySelector('a') : null);
      var raw = a ? (a.getAttribute('href') || '') : '';
      if (!raw) return '';
      try { return new URL(raw, location.href).href; } catch (e) { return raw; }
    }
    if (low === 'src') {
      var i = (scope.tagName === 'IMG') ? scope : (scope.querySelector ? scope.querySelector('img') : null);
      if (!i) return '';
      var sraw = i.getAttribute('src') || i.getAttribute('data-src')
        || i.getAttribute('data-lazy-src') || '';
      if (!sraw) return '';
      try { return new URL(sraw, location.href).href; } catch (e) { return sraw; }
    }
    if (low === 'title') {
      var chain = ['h1', 'h2', 'h3', 'a', 'title'];
      for (var i2 = 0; i2 < chain.length; i2++) {
        var el2 = scope.querySelector ? scope.querySelector(chain[i2]) : null;
        if (el2) {
          var t2 = (el2.innerText || el2.textContent || '').trim();
          if (t2) return t2;
        }
      }
      return (scope.innerText || '').trim();
    }
    if (low.indexOf('attr:') === 0) return scope.getAttribute(e.substring(5).trim()) || '';
    // run variables / row projections live in the native engine, not in the page
    if (low.indexOf('var:') === 0 || low.indexOf('row:') === 0) return '';
    if (e.charAt(0) === '.') return structured(scope, e.substring(1).trim());
    var mTd = e.match(/^(td|th)\[(\d+)\]$/i);
    if (mTd) {
      var cells = scope.querySelectorAll(mTd[1].toLowerCase());
      if (!cells.length && scope.parentElement) cells = scope.parentElement.querySelectorAll(mTd[1].toLowerCase());
      var idx = parseInt(mTd[2], 10);
      return cells[idx] ? (cells[idx].innerText || '').replace(/\s+/g, ' ').trim() : '';
    }
    if (low.indexOf('el:') === 0) {
      var body = e.substring(3).trim();
      var attr = null;
      var pipe = body.indexOf('|');
      if (pipe > 0) { attr = body.substring(pipe + 1).trim(); body = body.substring(0, pipe).trim(); }
      var found = scope.querySelector ? scope.querySelector(body) : null;
      if (!found) return '';
      if (!attr) return (found.innerText || found.textContent || '').replace(/\s+/g, ' ').trim();
      if (attr.toLowerCase() === 'href') {
        var hraw = found.getAttribute('href') || '';
        try { return hraw ? new URL(hraw, location.href).href : ''; } catch (e) { return hraw; }
      }
      if (attr.toLowerCase() === 'src') {
        var src2 = found.getAttribute('src') || '';
        try { return src2 ? new URL(src2, location.href).href : ''; } catch (e) { return src2; }
      }
      return found.getAttribute(attr) || '';
    }
    if (scope.hasAttribute && scope.hasAttribute(e)) return scope.getAttribute(e);
    return structured(scope, e);
  }

  function structured(scope, key) {
    try {
      var cands = scope.querySelectorAll('[itemprop="' + key + '"], .' + key + ', [class*="' + key + '"]');
      for (var i = 0; i < cands.length; i++) {
        var c = cands[i];
        var v = c.getAttribute('content') || c.getAttribute('data-' + key)
          || (c.innerText || c.textContent || '');
        v = (v || '').replace(/\s+/g, ' ').trim();
        if (v) return v;
      }
    } catch (e) {}
    return '';
  }

  SD.extract = function (selector, template, limit) {
    if (!selector) return [];
    limit = limit || 60;
    var els = all(selector);
    var out = [];
    for (var i = 0; i < els.length && out.length < limit; i++) {
      var scope = els[i];
      var value;
      if (!template || template.indexOf('{{') < 0) {
        value = resolveToken(template || 'text', scope);
      } else {
        value = template.replace(/\{\{([^{}]+)\}\}/g, function (_, expr) {
          return resolveToken(expr, scope);
        }).replace(/\s+/g, ' ').trim();
      }
      if (value) out.push(value);
    }
    return out;
  };

  /* ------------------------------------------------------------------ meta */
  SD.meta = function () {
    function m(name) {
      var el = document.querySelector('meta[name="' + name + '"], meta[property="' + name + '"]');
      return el ? (el.getAttribute('content') || '') : '';
    }
    return {
      title: document.title || '',
      description: m('description') || m('og:description'),
      canonical: (document.querySelector('link[rel=canonical]') || {}).href || '',
      ogImage: m('og:image'),
      links: document.links ? document.links.length : 0,
      images: document.images ? document.images.length : 0,
      forms: document.forms ? document.forms.length : 0,
      height: Math.max(document.body ? document.body.scrollHeight : 0, window.innerHeight),
      url: location.href
    };
  };

  SD.harvestLinks = function (limit) {
    limit = limit || 400;
    var out = [];
    var seen = {};
    var nodes = all('a[href]');
    for (var i = 0; i < nodes.length && out.length < limit; i++) {
      var href = nodes[i].href;
      if (!href || seen[href]) continue;
      if (/^(javascript:|mailto:|tel:)/i.test(href)) continue;
      seen[href] = 1;
      out.push({ url: href, text: (nodes[i].innerText || '').replace(/\s+/g, ' ').trim().slice(0, 90) });
    }
    return out;
  };

  SD.scroll = function (passes) {
    passes = passes || 1;
    var step = Math.round(window.innerHeight * 0.85);
    for (var i = 1; i <= passes; i++) {
      window.setTimeout(function () { window.scrollBy(0, step); }, i * 120);
    }
    window.setTimeout(function () {
      window.scrollTo(0, document.body.scrollHeight);
    }, passes * 120 + 80);
    return SD.meta().height;
  };

  SD.click = function (sel, index) {
    var els = all(sel);
    var el = els[index || 0];
    if (!el) return false;
    try { el.scrollIntoView({ block: 'center' }); } catch (e) {}
    el.click();
    return true;
  };

  SD.typeInto = function (sel, text, submit) {
    var el = all(sel)[0];
    if (!el) return false;
    el.focus();
    el.value = text;
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
    if (submit) {
      var form = el.form;
      if (form && form.requestSubmit) { form.requestSubmit(); }
      else if (form) { form.submit(); }
      else { el.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true })); }
    }
    return true;
  };

  window.__sdeck = SD;
  SD.notify({ type: 'agent-ready', href: location.href, title: document.title });
})();
