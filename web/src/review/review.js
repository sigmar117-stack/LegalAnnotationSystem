import { newId } from '../id.js'
import { renumber } from '../workbench/model.js'

export function assignedReviews(tasks, actor) {
  return tasks.filter(t => t.curatorIds.includes(actor) && ['ANNOTATING','REVIEWING'].includes(t.stage))
    .flatMap(t => t.items.filter(i => !i.finalized && (t.stage === 'REVIEWING' || i.finalCuratorId === actor))
      .map(i => ({ ...i, name: t.name, stage: t.stage })))
}

export function phaseDecision(view, snapshot, decision, reason) {
  if (!view.ready || view.round.status !== 'OPEN') throw Error('本轮尚未收齐或已复核。')
  const { phase, roundNo, phaseSourceRev } = view.round
  if (decision === 'RETURN' && !reason.trim()) throw Error('请填写退回原因。')
  if (decision === 'PASS' && !snapshot) throw Error('请先选定统一稿。')
  return { phase, roundNo, phaseSourceRev, decision, reason: reason.trim(),
    confirmedSnapshot: decision === 'PASS' ? snapshot : null, requestId: newId() }
}

const copy = data => JSON.parse(JSON.stringify(data))
const sameElement = (a,b) => ['start','end','code','sub'].every(k => a[k] === b[k])
const sameArgs = (a,b) => a.length === b.length && a.every((x,i) => x.id === b[i].id && x.op === b[i].op)

// 先在副本上递归映射端点。任一端点与已选区间冲突时，保留整份原稿。
export function adopt(doc, submission, entryId) {
  const snapshot = copy(doc.snapshot)
  const sources = copy(doc.sources)
  const source = submission.snapshot
  const mapped = new Map()
  function accept(id) {
    if (mapped.has(id)) return mapped.get(id)
    const e = source.elements.find(e => e.id === id)
    let targetId
    if (e) {
      const item = snapshot.elements.find(t => t.start < e.end && e.start < t.end)
      if (item && !sameElement(item,e)) throw Error('采纳区间与裁定稿中的要素冲突，请核对边界和类型。')
      targetId = item?.id || newId()
      if (!item) snapshot.elements.push({ ...e, id: targetId })
    } else {
      const r = source.relations.find(r => r.relationId === id)
      const args = r.args.map(a => ({ ...a, id: accept(a.id) }))
      const match = snapshot.relations.find(t => t.kind === r.kind && sameArgs(t.args,args))
      targetId = match?.relationId || newId()
      if (!match) snapshot.relations.push({ relationId: targetId, kind: r.kind, args })
    }
    mapped.set(id,targetId)
    const old = sources.find(s => s.targetId === targetId && s.sourceSubmissionId === submission.id && s.sourceEntryId === id)
    if (old) Object.assign(old, { decision:'ADOPT', reason:null })
    else sources.push({ targetId, sourceSubmissionId:submission.id, sourceEntryId:id, decision:'ADOPT', reason:null })
    return targetId
  }
  if (entryId) accept(entryId)
  else {
    source.elements.forEach(e => accept(e.id))
    source.relations.forEach(r => accept(r.relationId))
  }
  renumber(snapshot.elements)
  return { snapshot, sources: sources.filter(s => s.decision !== 'MANUAL' || ![...mapped.values()].includes(s.targetId)) }
}

export function reconcileSources(snapshot, sources, candidates, reason) {
  const result = []
  for (const entry of [...snapshot.elements, ...snapshot.relations]) {
    const targetId = entry.id || entry.relationId
    const links = sources.filter(s => s.targetId === targetId &&
      (s.decision === 'MANUAL' || candidates.some(c => c.submission.id === s.sourceSubmissionId)))
    if (!links.length) links.push({ targetId, sourceSubmissionId:null, sourceEntryId:null, decision:'MANUAL' })
    for (const link of links) {
      const { sourceSubmissionId, sourceEntryId } = link
      const original = candidates.find(c => c.submission.id === sourceSubmissionId)?.submission.snapshot
      let decision = link.decision
      if (decision === 'ADOPT') {
        const before = original.elements.find(e => e.id === sourceEntryId)
        const relation = original.relations.find(r => r.relationId === sourceEntryId)
        const same = before ? sameElement(entry,before) : entry.kind === relation.kind &&
          relation.args.length === entry.args.length && entry.args.every((a,i) => a.op === relation.args[i].op &&
            sources.some(s => s.targetId === a.id && s.sourceSubmissionId === sourceSubmissionId && s.sourceEntryId === relation.args[i].id))
        if (!same) decision = 'REANNOTATE'
      }
      const note = decision === 'ADOPT' ? null : link.reason || reason.trim()
      if (decision !== 'ADOPT' && !note) throw Error('请填写手工新增或重标的理由。')
      result.push({ targetId, sourceSubmissionId, sourceEntryId, decision, reason:note })
    }
  }
  return result
}
