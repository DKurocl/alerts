(() => {
  const origin = 'https://isu1.khmnu.edu.ua'
  const clean = value => value.replace(/\s+/g, ' ').trim()
  function snapshot(doc) {
    const title = doc.body?.innerText.match(/(?:^|\n)\s*Дисципліна\s*:\s*([^\n]+)/i)?.[1]?.trim()
    if (!title) return null
    const cells = Array.from(doc.querySelectorAll('td,th,[role=columnheader],[role=gridcell]'))
      .filter(c => !c.querySelector('td,th,[role=gridcell],[role=columnheader]'))
      .map(c => ({ rect: c.getBoundingClientRect(), text: clean(c.innerText), element: c }))
      .filter(c => c.rect.width > 0 && c.rect.height > 0)
    const names = cells.find(c => /^студенти$/i.test(c.text))
    if (!names) return null
    const lower = names.rect.bottom
    const near = (a, b) => Math.abs(a - b) <= 2
    const rowNames = cells.filter(c => near(c.rect.left, names.rect.left) &&
      near(c.rect.right, names.rect.right) && c.rect.top >= lower - 2 && /\p{L}/u.test(c.text))
    const result = doc.createElement('section')
    const heading = doc.createElement('b')
    heading.textContent = title
    heading.prepend('Дисципліна: ')
    result.append(heading)
    const table = doc.createElement('table')
    result.append(table)
    let columns
    for (const student of rowNames) {
      const y = student.rect.top + student.rect.height / 2
      const row = cells.filter(c => c.rect.top < y && c.rect.bottom > y)
      const number = row.find(c => near(c.rect.right, student.rect.left) && /^\d+$/.test(c.text))
      if (!number) continue
      const grades = row.filter(c => c.rect.left >= student.rect.right - 2)
        .sort((a, b) => a.rect.left - b.rect.left)
      if (!grades.length) return null
      if (!columns) {
        columns = grades.map(c => {
          const x = c.rect.left + c.rect.width / 2
          const labels = cells.filter(h => h.rect.left < x && h.rect.right > x &&
            h.rect.top >= names.rect.top - 2 && h.rect.bottom <= student.rect.top + 2 && h.text)
            .sort((a, b) => a.rect.top - b.rect.top).map(h => h.text)
          return { left: c.rect.left, label: labels.join(' / ') }
        })
        if (columns.some(c => !c.label)) return null
        const header = table.insertRow()
        for (const value of ['№', 'Студенти', ...columns.map(c => c.label)]) header.insertCell().textContent = value
      }
      if (grades.length !== columns.length || !grades.every((c, i) => near(c.rect.left, columns[i].left))) return null
      const out = table.insertRow()
      for (const c of [number, student, ...grades]) {
        const cell = out.insertCell()
        const text = doc.createElement(c.element.querySelector('s,del,strike') ? 's' : 'span')
        text.textContent = c.text
        cell.append(text)
      }
    }
    return columns && result.innerHTML.length <= 1900000 ? result.innerHTML : null
  }
  function visit(w) {
    try {
      if (w.location.origin !== origin && !(w.location.href === 'about:blank' && w.parent !== w)) return null
      const value = snapshot(w.document)
      if (value) return value
      for (let i = 0; i < w.frames.length; i++) {
        const child = visit(w.frames[i])
        if (child) return child
      }
    } catch (_) { /* Some university pages embed documents from another origin. */ }
    return null
  }
  return visit(window)
})()
