import test from 'node:test'
import assert from 'node:assert/strict'
import { formalList, assignmentRow, receiptText } from '../src/api/formal.js'
import { workspace } from '../src/api/workspace.js'
import { setElement } from '../src/workbench/model.js'

const scope = 'formal/teams/G1'
const ok = data => Response.json({ ok: true, data })

test('合并分页待办，按个人进度显示篇名和期限', async t => {
  t.mock.method(globalThis, 'fetch', async url => {
    const page = new URL(url, 'http://localhost').searchParams.get('page')
    return ok({ assignments: [{ documentTitle: '文书' + page, progress: 'IN_PROGRESS' }], total: 2 })
  })
  const rows = (await formalList(scope, 'assignments')).map(assignmentRow)
  assert.deepEqual(rows.map(row => row.title), ['文书1', '文书2'])
  assert.equal(rows[1].status, '进行中')
})

test('读取冻结全文，切分与要素送审沿用本轮令牌和保存后的修订号', async t => {
  const api = workspace(scope, 'annotation', 'A2')
  const calls = []
  t.mock.method(globalThis, 'fetch', async (path, { method, body }) => {
    if (method === 'GET') return ok({
      document: { text: '序甲。', reasonRange: { start: 1, end: 3 }, revisionId: 'V1' },
      phase: 'CUT', phaseContext: 'CUT:new', draftRev: 3,
      snapshot: { elements: [], relations: [] }, layout: {},
    })
    const input = JSON.parse(body)
    calls.push({ path, input })
    return method === 'PUT' ? ok({ draftRev: input.expectedRev + 1 }) : ok({ phase: input.phase, roundNo: 2 })
  })
  const doc = await api.read()
  assert.throws(() => setElement(doc, 0, 1, null), /裁判理由/)
  const id = setElement(doc, 1, 3, null)
  assert.equal(doc.snapshot.elements[0].code, null)
  doc.draftRev = await api.save(doc)
  assert.match(receiptText(await api.submit(doc)), /切分稿已送审/)
  assert.equal(calls[0].input.phaseContext, 'CUT:new')
  assert.equal(calls[1].path, '/api/formal/teams/G1/assignments/A2/phase-submissions')
  assert.equal(calls[1].input.phase, 'CUT')
  assert.equal(calls[1].input.draftRev, 4)
  doc.phase = 'ELEMENT'
  doc.phaseContext = 'ELEMENT:new'
  setElement(doc, 1, 3, 'SF', id)
  doc.draftRev = await api.save(doc)
  await api.submit(doc)
  assert.equal(calls[2].input.snapshot.elements[0].id, id)
  assert.equal(calls[3].input.phase, 'ELEMENT')
  assert.equal(calls[3].input.draftRev, 5)
})

test('正式提交保留校验详情，网络中断时原号重试，回显首次回执', async t => {
  const api = workspace(scope, 'annotation', 'A2')
  const calls = []
  const issue = { id: 'r6', path: 'args[1]', reason: 'EXPECTED_GENERAL' }
  t.mock.method(globalThis, 'fetch', async (path, { body }) => {
    assert.equal(path, '/api/formal/teams/G1/assignments/A2/submissions')
    calls.push(JSON.parse(body))
    if (calls.length === 1) return Response.json({ code: 'INVALID_ARGUMENT', issues: [issue] }, { status: 422 })
    if (calls.length === 2) throw new TypeError('network')
    return ok({ submissionId: 'S2', stage: 'REVIEWING', submittedAt: '2026-10-20T09:00:00+08:00' })
  })
  const doc = { phase: 'RELATION', draftRev: 7 }
  await assert.rejects(api.submit(doc), e => e.status === 422 && e.issues[0].id === 'r6')
  doc.draftRev++
  await assert.rejects(api.submit(doc), /network/)
  assert.match(receiptText(await api.submit(doc)), /已提交 · S2 .*裁定中/)
  assert.notEqual(calls[0].requestId, calls[1].requestId)
  assert.deepEqual(calls[1], calls[2])
  assert.deepEqual(Object.keys(calls[2]).sort(), ['draftRev', 'requestId'])
})
