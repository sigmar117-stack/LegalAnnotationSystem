import test from 'node:test'
import assert from 'node:assert/strict'
import { adopt, assignedReviews, reconcileSources, phaseDecision } from '../src/review/review.js'
import { addRelation, expand, print } from '../src/workbench/relations.js'

function sample(id) {
  const elements = ['SF','SM','GM','SM'].map((code,i) => ({
    id:id + i, code, sub:code === 'GM' ? 'GM-L' : null, start:i*2, end:i*2+2, seq:i+1,
  }))
  const snapshot = { scopeId:id, elements, relations:[] }
  addRelation(snapshot,'S(M(J(1,2),3),4)')
  return { id, snapshot }
}
const empty = () => ({ snapshot:{ scopeId:'T', elements:[], relations:[] }, sources:[] })

test('不同稿件采纳相同嵌套表达式，逐层按原文区间映射并记录双重来源', () => {
  const a = sample('A'), b = sample('B')
  const first = adopt(empty(),a)
  const doc = adopt(first,b,b.snapshot.relations[2].relationId)
  assert.equal(doc.snapshot.scopeId,'T')
  assert.equal(doc.snapshot.elements.length,4)
  assert.equal(doc.snapshot.relations.length,3)
  assert.equal(print(expand(doc.snapshot)[2].tree),'S(M(J(P1, P2), P3), P4)')
  assert.equal(doc.sources.length,14)
  assert.deepEqual(reconcileSources(doc.snapshot,doc.sources,[{ submission:a },{ submission:b }],'')
    .map(s => s.decision),Array(14).fill('ADOPT'))
  assert.equal(first.sources.length,7)
  assert.equal(a.snapshot.elements[0].id,'A0')
})
test('采纳失败不留下部分端点，手工重标要求理由，失效稿不能继续作为来源', () => {
  const a = sample('A'), b = sample('B')
  const doc = adopt(empty(),a)
  b.snapshot.elements[3].code = 'SF'
  const original = structuredClone(doc)
  assert.throws(() => adopt(doc,b),/冲突/)
  assert.deepEqual(doc,original)
  doc.snapshot.elements[0].code = 'GF'
  assert.throws(() => reconcileSources(doc.snapshot,doc.sources,[{ submission:a }],''), /理由/)
  const rows = reconcileSources(doc.snapshot,doc.sources,[{ submission:a }],'修正类型')
  assert.equal(rows[0].decision,'REANNOTATE')
  assert.ok(reconcileSources(doc.snapshot,doc.sources,[],'重建来源').every(s => s.decision === 'MANUAL'))
})
test('分步复核限指定负责人，退回提供理由，确认绑定当前轮及候选版本', () => {
  const task = { stage:'ANNOTATING', curatorIds:['A','B'], items:[{ finalCuratorId:'A' }] }
  assert.equal(assignedReviews([task],'B').length,0)
  assert.equal(assignedReviews([{...task,stage:'REVIEWING'}],'B').length,1)
  assert.equal(assignedReviews([task],'C').length,0)
  const view = {ready:true,round:{status:'OPEN',phase:'CUT',roundNo:2,phaseSourceRev:5}}
  assert.throws(() => phaseDecision(view,null,'RETURN','  '),/原因/)
  assert.throws(() => phaseDecision({...view,ready:false},{},'PASS',''),/尚未/)
  const data = phaseDecision(view,{ scopeId:'T' },'PASS','')
  assert.equal(data.roundNo,2)
  assert.equal(data.phaseSourceRev,5)
  assert.equal(data.confirmedSnapshot.scopeId,'T')
})
