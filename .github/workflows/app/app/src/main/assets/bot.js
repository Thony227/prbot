window.bot = (function () {
  const vis = el => {
    if (!el) return false;
    const st = getComputedStyle(el);
    if (st.display === 'none' || st.visibility === 'hidden') return false;
    const r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0;
  };
  const sels = "button:not(.trow), a, [role=button]";
  return {
    clickByText(motif, silencieux) {
      const re = new RegExp(motif, 'i');
      for (const el of document.querySelectorAll(sels)) {
        if (!vis(el)) continue;
        const t = (el.innerText || '') + ' ' + (el.getAttribute('aria-label') || '');
        if (re.test(t)) {
          el.scrollIntoView({ block: 'center' });
          el.click();
          return true;
        }
      }
      return false;
    },
    visible(motif) {
      const re = new RegExp(motif, 'i');
      for (const el of document.querySelectorAll(sels))
        if (vis(el) && re.test((el.innerText || '') + ' ' + (el.getAttribute('aria-label') || '')))
          return true;
      return false;
    },
    text(sel) { const e = document.querySelector(sel); return e ? e.innerText : ''; },
    rows() {
      return Array.from(document.querySelectorAll('#app button.trow')).map((b, i) => ({
        idx: i, id: b.getAttribute('data-row') || '',
        visible: vis(b) && !b.disabled, text: (b.innerText || '').trim()
      })).filter(x => x.visible && x.id);
    },
    clickRow(i) {
      const b = document.querySelectorAll('#app button.trow')[i];
      if (!b) return false;
      b.scrollIntoView({ block: 'center' }); b.click(); return true;
    },
    clickFileInput() {
      const i = document.querySelector('.ov input[type=file], input[type=file]');
      if (!i) return false;
      i.click(); return true;
    },
    fileCount() {
      const i = document.querySelector('.ov input[type=file], input[type=file]');
      return i && i.files ? i.files.length : 0;
    }
  };
})();
