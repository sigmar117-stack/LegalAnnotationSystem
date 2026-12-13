export function addMark(task, range, type) {
  const { line, start, end } = range
  if (task.marks.some(m => m.line === line && start < m.end && end > m.start)) return false
  task.marks.push({ line, start, end, type })
  task.marks.sort((a, b) => a.line - b.line || a.start - b.start)
  return true
}

export function removeMark(task, mark) {
  if (task.support.includes(mark)) task.support = []
  task.marks.splice(task.marks.indexOf(mark), 1)
}

export function segments(task, line) {
  const text = task.lines[line]
  const parts = []
  let offset = 0
  for (const mark of task.marks) {
    if (mark.line !== line) continue
    if (mark.start > offset) parts.push({ text: text.slice(offset, mark.start) })
    parts.push({ mark, text: text.slice(mark.start, mark.end) })
    offset = mark.end
  }
  if (offset < text.length) parts.push({ text: text.slice(offset) })
  return parts
}

export function exportTask(task) {
  const text = task.lines.join('\n')
  const propositions = task.marks.map((m, i) => {
    const offset = task.lines.slice(0, m.line).reduce((n, line) => n + line.length + 1, 0)
    const start = offset + m.start
    const end = offset + m.end
    const code = m.type.split('-')[0]
    return { seq: i + 1, code, sub: m.type === code ? null : m.type, text: text.slice(start, end), start, end }
  })
  const relations = []
  if (task.support.length) {
    const [a, b, target] = task.support.map(m => ({ p: 'P' + (task.marks.indexOf(m) + 1) }))
    relations.push({
      id: 'R1', tree: { t: 'S', c: [{ t: 'J', c: [a, b] }, target] },
      label: 'S(J(' + a.p + ', ' + b.p + '), ' + target.p + ')',
    })
  }
  return { title: task.title, number: task.number, text, propositions, relations }
}
