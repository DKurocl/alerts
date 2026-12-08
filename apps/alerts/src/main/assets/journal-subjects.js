(() => {
  const origin = 'https://isu1.khmnu.edu.ua';
  function visit(w) {
    try {
      const d = w.document;
      if (w.location.origin !== origin && !(w.location.href === 'about:blank' && w.parent !== w)) return [];
      const text = d.body?.innerText || '';
      if (/Електронні\s+журнали\s+за\s+дисциплінами/i.test(text)) {
        const urls = new Set();
        for (const tr of d.querySelectorAll('tr')) {
          if (tr.cells.length < 2 || tr.querySelector('tr')) continue;
          for (const el of [tr, ...tr.querySelectorAll('a,[onclick]')]) {
            const raw = [el.getAttribute('href'), el.getAttribute('onclick')].filter(Boolean);
            for (const value of raw) {
              const literal = value.match(/(?:window\.)?open\s*\(\s*(['"])(.*?)\1/i)?.[2];
              const u = new URL(literal || value, d.baseURI);
              if (u.origin === origin && !u.username && !u.password && u.pathname.endsWith('/journals.php')) urls.add(u.href);
            }
          }
        }
        if (urls.size) return [...urls];
      }
      for (let i=0;i<w.frames.length;i++) { const list=visit(w.frames[i]); if (list.length) return list; }
    } catch (_) {}
    return [];
  }
  return visit(window);
})()
