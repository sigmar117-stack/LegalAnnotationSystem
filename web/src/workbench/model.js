import { newId } from '../id.js'
export const types = {
  SF: '个别事实判断', GF: '一般事实判断', SM: '个别规范判断',
  'SM-C': '合同及合同解释', 'GM-L': '法律条文', 'GM-I': '法律解释',
  'GM-U': '习惯与行业惯例', 'GM-M': '道德与价值观念', 'GM-O': '其他规范判断',
  IS: '争议焦点', AS: '态度声明', SS: '总结性陈述', JG: '判决依据', JD: '裁判结果', 'Non-O': '其他非论证成分',
}

export const isProposition = e => ['SF', 'GF', 'SM', 'GM'].includes(e.code)
export const label = e => e.sub || e.code
export const codeOf = type => type === 'Non-O' ? type : type?.split('-')[0] ?? null

export function renumber(elements) {
  elements.sort((a, b) => a.start - b.start)
  let n = 0
  for (const e of elements) e.seq = isProposition(e) ? ++n : null
}

export function suggest(text, start, end) {
  const result = []
  let cursor = start
  for (const match of text.slice(start, end).matchAll(/[^。！？]*[。！？]|[^。！？]+$/gu)) {
    const next = start + match.index + match[0].length
    if (/^(因此|所以|据此|综上所述|综上|然而|故)[。！？]$/.test(match[0].trim()) && next < end) continue
    if (text.slice(cursor, next).trim()) result.push({ start: cursor, end: next })
    cursor = next
  }
  return result
}

export function setElement(doc, start, end, type, id) {
  const { elements, relations } = doc.snapshot
  if (!Number.isInteger(start) || !Number.isInteger(end)) throw Error('请填写起点和终点。')
  if (start < doc.reasonStart || end > doc.reasonEnd || end <= start || !doc.text.slice(start, end).trim())
    throw Error('请选择裁判理由范围内的文字。')
  if ([start, end].some(i => /[\uDC00-\uDFFF]/.test(doc.text[i]))) throw Error('边界不能切开一个汉字。')
  if (elements.some(e => e.id !== id && e.start < end && start < e.end))
    throw Error('与已有标注重叠，请先调整范围。')
  const code = codeOf(type)
  const item = { id: id || newId(), start, end, code, sub: type === code ? null : type }
  if (id && !isProposition(item) && affected(relations, id).length)
    throw Error('先调整引用该命题的关系，再改为非命题。')
  if (id) Object.assign(elements.find(e => e.id === id), item)
  else elements.push(item)
  renumber(elements)
  return item.id
}

export function affected(relations, id, op = 'proposition') {
  const ids = new Set()
  let size
  do {
    size = ids.size
    for (const r of relations) {
      if (r.args.some(a => (a.op === op && a.id === id) || (a.op === 'relation' && ids.has(a.id))))
        ids.add(r.relationId)
    }
  } while (ids.size !== size)
  return relations.filter(r => ids.has(r.relationId))
}

export function removeElement(snapshot, id, replacement) {
  const refs = affected(snapshot.relations, id)
  if (replacement) {
    if (!snapshot.elements.some(e => e.id === replacement && e.id !== id && isProposition(e)))
      throw Error('请选择其他命题作为端点。')
    const args = refs.map(r => r.args.map(a => a.op === 'proposition' && a.id === id ? { ...a, id: replacement } : a))
    if (args.some(list => new Set(list.map(a => a.op + ':' + a.id)).size !== list.length))
      throw Error('重指后同一关系的端点重复，请先修改该关系。')
    refs.forEach((r, i) => { r.args = args[i] })
  } else {
    snapshot.relations = snapshot.relations.filter(r => !refs.includes(r))
  }
  snapshot.elements = snapshot.elements.filter(e => e.id !== id)
  renumber(snapshot.elements)
}

export function propositionRoles(snapshot) {
  const from = new Set(), to = new Set()
  for (const r of snapshot.relations) {
    if (r.kind === 'I') continue
    if (r.kind === 'S' || r.kind === 'A') {
      from.add(r.args[0].id)
      to.add(r.args[1].id)
    } else r.args.forEach(a => from.add(a.id))
  }
  const result = new Map()
  for (const e of snapshot.elements.filter(isProposition)) {
    if (to.has(e.id)) result.set(e.id,from.has(e.id) ? '子结论' : '结论')
    else if (from.has(e.id)) result.set(e.id,'前提')
  }
  return result
}
