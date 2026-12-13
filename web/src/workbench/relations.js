import { newId } from '../id.js'
import { isProposition } from './model.js'

export const kinds = { S: '支持', A: '反对', J: '组合', M: '匹配', I: '同一' }

export function parse(input) {
  const text = input.replaceAll('，', ',').replaceAll('（', '(').replaceAll('）', ')').toUpperCase()
  let i = 0
  function step() {
    while (/\s/.test(text[i] || '')) i++
    return text[i]
  }
  function term() {
    const t = step()
    const p = /^P?(\d+)/.exec(text.slice(i))
    if (p) {
      i += p[0].length
      return { p: 'P' + p[1] }
    }
    if (!Object.hasOwn(kinds, t)) throw Error('第 ' + (i + 1) + ' 位需要命题编号或关系符号。')
    i++
    if (step() !== '(') throw Error(t + ' 后缺少左括号。')
    i++
    const c = [term()]
    while (step() === ',') { i++; c.push(term()) }
    if (step() !== ')') throw Error('请检查逗号和右括号。')
    i++
    if (['J','I'].includes(t) ? c.length < 2 : c.length !== 2)
      throw Error(t + (['J','I'].includes(t) ? ' 至少需要两项。' : ' 需要两项。'))
    if (t === 'I' && c.some(x => !x.p)) throw Error('同一关系只能包含命题。')
    if (new Set(c.map(print)).size !== c.length) throw Error('同一关系内的端点不能重复。')
    return { t, c }
  }
  const tree = term()
  if (step() || tree.p) throw Error('请输入一条完整关系，例如 S(P1, P2)。')
  return tree
}

export function print(tree) {
  return tree.p || tree.t + '(' + tree.c.map(print).join(', ') + ')'
}

export function addRelation(snapshot, expression) {
  const elements = snapshot.elements.filter(isProposition)
  const additions = []
  function convert(tree) {
    if (tree.p) {
      const e = elements.find(e => 'P' + e.seq === tree.p)
      if (!e) throw Error('未找到命题 ' + tree.p + '。')
      return { op: 'proposition', id: e.id }
    }
    const args = tree.c.map(convert)
    const exists = [...snapshot.relations, ...additions].find(r =>
      r.kind === tree.t && r.args.length === args.length &&
      r.args.every((a, i) => a.id === args[i].id && a.op === args[i].op))
    if (exists) return { op: 'relation', id: exists.relationId }
    const relationId = newId()
    additions.push({ relationId, kind: tree.t, args })
    return { op: 'relation', id: relationId }
  }
  const root = convert(parse(expression))
  if (!additions.length) throw Error('该关系已存在。')
  snapshot.relations.push(...additions)
  return root.id
}

export function expand(snapshot) {
  const props = new Map(snapshot.elements.filter(isProposition).map(e => [e.id, 'P' + e.seq]))
  const byId = new Map(snapshot.relations.map(r => [r.relationId, r]))
  const cache = new Map()
  function relation(id) {
    if (cache.has(id)) return cache.get(id)
    const r = byId.get(id)
    const tree = { t: r.kind, c: r.args.map(a => a.op === 'relation' ? relation(a.id) : { p: props.get(a.id) }) }
    cache.set(id, tree)
    return tree
  }
  return snapshot.relations.map(r => ({ id: r.relationId, tree: relation(r.relationId) }))
}
