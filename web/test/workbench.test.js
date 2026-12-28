import test from 'node:test'
import assert from 'node:assert/strict'
import { workspace } from '../src/api/workspace.js'
import { propositionRoles, setElement, suggest, removeElement, affected } from '../src/workbench/model.js'
import { addRelation, expand, print, parse } from '../src/workbench/relations.js'
import { describeIssue } from '../src/workbench/issues.js'
import { layout } from '../src/workbench/graph.js'

function makeDoc() {
  const text = '序𠀀甲。甲。乙。丙。丁。'
  return { text, reasonStart: 3, reasonEnd: text.length, draftRev: 0, layout: {},
    snapshot: { elements: [], relations: [] } }
}

test('全文 UTF-16 定位第二处相同文字，插入命题只改序号，非命题不参与关系', () => {
  const doc = makeDoc()
  const { snapshot } = doc
  assert.equal(suggest(doc.text, 3, doc.reasonEnd)[1].start, 5)
  const second = setElement(doc, 5, 7, 'SF')
  setElement(doc, 7, 9, 'SM-C')
  addRelation(snapshot, 'S(P1,P2)')
  const first = setElement(doc, 3, 5, 'IS')
  assert.equal(snapshot.elements[0].seq, null)
  setElement(doc, 3, 5, 'GM-L', first)
  assert.equal(snapshot.relations[0].args[0].id, second)
  assert.equal(print(expand(snapshot)[0].tree), 'S(P2, P3)')
  assert.throws(() => setElement(doc, 5, 6, 'SF'), /重叠/)
  assert.throws(() => setElement(doc, 5, 7, 'JD', second), /引用/)
  removeElement(snapshot, second, first)
  assert.equal(print(expand(snapshot)[0].tree), 'S(P1, P2)')
})

test('嵌套反对指向支持节点，组合匹配共用图元，删除端点列出间接影响', () => {
  const doc = makeDoc()
  const s = doc.snapshot
  for (const { start, end } of suggest(doc.text, 3, doc.reasonEnd)) setElement(doc, start, end, 'SF')
  addRelation(s, 'A(P3, S(P1, P2))')
  assert.throws(() => addRelation(s, 'S(J(P1,P2),P6)'), /P6/)
  assert.equal(s.relations.length, 2)
  const graph = layout([], expand(s))
  assert.ok(graph.edges.some(e => e.a.rel === 'hollow' && e.b.rel === 'solid'))
  assert.equal(affected(s.relations, s.elements[0].id).length, 2)
  removeElement(s, s.elements[0].id)
  assert.equal(s.relations.length, 0)
  addRelation(s, 'm(j(1, 2), P3)')
  const match = layout([], expand(s))
  assert.equal(match.nodes.filter(n => n.rel === 'plus').length, 1)
  assert.equal(print(expand(s)[1].tree), 'M(J(P1, P2), P3)')
  assert.throws(() => parse('I(1,1)'), /重复/)
  assert.throws(() => parse('A(1)'), /两项/)
})

test('裁定稿冲突不覆盖本地内容，同一请求复用编号，定稿使用更新的修订号', async t => {
  const doc = { ...makeDoc(), sourceSetRev: 3, sources: [] }
  const api = workspace('formal/teams/G1', 'review', 'TI1')
  const calls = []
  t.mock.method(globalThis, 'fetch', async (path, options) => {
    calls.push({ path, ...JSON.parse(options.body) })
    if (calls.length === 1) return Response.json({ message: '冲突', currentRev: 1 }, { status: 409 })
    return Response.json({ ok: true, data: { reviewRev: 2 } })
  })
  await assert.rejects(api.save(doc), e => e.status === 409 && e.currentRev === 1)
  assert.equal(doc.draftRev, 0)
  doc.draftRev = await api.save(doc)
  await api.submit(doc)
  assert.equal(calls[0].requestId, calls[1].requestId)
  assert.notEqual(calls[1].requestId, calls[2].requestId)
  assert.equal(calls[2].path, '/api/formal/teams/G1/task-items/TI1/final')
  assert.equal(calls[2].reviewRev, 2)
  assert.equal(calls[2].sourceSetRev, 3)
})

test('没有 randomUUID 时也能建立元素、关系并保存', async t => {
  const provider = globalThis.crypto
  t.mock.method(provider, 'randomUUID', () => { throw Error('不支持 randomUUID') })
  const doc = makeDoc()
  setElement(doc, 3, 5, 'SF')
  setElement(doc, 5, 7, 'GF')
  const relation = addRelation(doc.snapshot, 'S(P1, P2)')
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    const body = JSON.parse(options.body)
    const ids = [...body.snapshot.elements.map(e => e.id), relation, body.requestId]
    assert.equal(new Set(ids).size, 4)
    return Response.json({ ok: true, data: { draftRev: 1 } })
  })
  assert.equal(await workspace('formal/teams/G1', 'annotation', 'A1').save(doc), 1)
})

test('按校验路径定位内层关系，更新匹配端点后外层引用不变', () => {
  const doc = makeDoc()
  const s = doc.snapshot
  for (const { start, end } of suggest(doc.text, 3, doc.reasonEnd)) setElement(doc, start, end, 'SF')
  const outer = addRelation(s, 'S(M(J(1,2),3),5)')
  const match = s.relations[1].relationId
  const issue = describeIssue(s, { id: outer, path: 'c[0].c[1]', reason: 'EXPECTED_GENERAL' })
  assert.equal(issue.target, match)
  assert.match(issue.text, /第 2 项 P3 · 此处需要一般判断/)
  assert.equal(describeIssue(s, { id: match, path: 'args[1]', reason: 'EXPECTED_GENERAL' }).target, match)
  const original = structuredClone(s)
  assert.throws(() => addRelation(s, 'S(J(1,4),S(M(J(1,2),3),5))', match), /循环/)
  assert.throws(() => addRelation(s, 'J(1,2)', match), /已存在/)
  assert.deepEqual(s, original)
  assert.equal(addRelation(s, 'M(J(1,2),4)', match), match)
  assert.equal(s.relations.length, 3)
  assert.equal(s.relations[2].args[0].id, match)
  assert.equal(print(expand(s)[2].tree), 'S(M(J(P1, P2), P4), P5)')
})

test('指南表 10 的 R5 和 R6 共用组合节点，R7 从 P3 发出，关系顺序不影响连线', () => {
  const snapshot = { elements: Array.from({ length: 9 }, (_, i) => ({
    seq: i + 1, id: 'e' + (i + 1), code: i === 2 ? 'GM' : [5, 8].includes(i) ? 'SM' : 'SF',
  })), relations: [] }
  addRelation(snapshot, 'S(M(J(P8,P6),P3),P9)')
  const ids = snapshot.relations.map(r => r.relationId)
  snapshot.relations.reverse()
  const graph = layout([], expand(snapshot))
  const plus = graph.nodes.filter(n => n.rel === 'plus')
  assert.equal(plus.length, 1)
  assert.deepEqual(plus[0].terms.map(t => t.id), ids.slice(0, 2))
  assert.deepEqual(graph.edges.filter(e => e.b === plus[0]).map(e => e.a.seq), ['P8', 'P6'])
  assert.ok(graph.edges.some(e => e.a === plus[0] && e.b.seq === 'P3'))
  assert.ok(graph.edges.some(e => e.a.seq === 'P3' && e.b.rel === 'solid'))
  assert.ok(graph.edges.some(e => e.a.rel === 'solid' && e.b.seq === 'P9'))
  assert.equal(graph.edges.length, 5)
})

test('组合匹配关系时接入两个独立的匹配节点，同一命题也能匹配不同一般判断', () => {
  const doc = makeDoc()
  const s = doc.snapshot
  for (const { start, end } of suggest(doc.text, 3, doc.reasonEnd)) setElement(doc, start, end, 'SF')
  const joint = addRelation(s, 'J(M(P1,P2),M(P3,P4))')
  addRelation(s, 'M(P1,P5)')
  const graph = layout([], expand(s))
  assert.equal(graph.nodes.filter(n => n.rel === 'plus').length, 4)
  const inputs = graph.edges.filter(e => e.b.terms?.[0].id === joint)
  assert.equal(inputs.length, 2)
  assert.ok(inputs.every(e => e.a.rel === 'plus'))
})

test('同一命题合框并以最大序号连接，角色随支持链推导', () => {
  const d = makeDoc()
  const s = d.snapshot
  for (const e of suggest(d.text,3,d.reasonEnd)) setElement(d,e.start,e.end,'SF')
  addRelation(s,'I(P3,P1)')
  addRelation(s,'S(P3,P2)')
  addRelation(s,'S(P2,P4)')
  const graph = layout(s.elements.map(e => ({seq:'P'+e.seq})),expand(s))
  const group = graph.nodes.find(n => n.kind==='merge')
  assert.deepEqual(group.seqs,['P1','P3'])
  assert.ok(!graph.nodes.some(n => n.seq==='P1' || n.seq==='P3'))
  assert.ok(graph.edges.some(e => e.a===group && e.b.rel==='solid'))
  const roles=propositionRoles(s)
  assert.equal(roles.get(s.elements[2].id),'前提')
  assert.equal(roles.get(s.elements[1].id),'子结论')
  assert.equal(roles.get(s.elements[3].id),'结论')
})
