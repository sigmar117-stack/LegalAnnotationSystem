import { newId } from '../id.js'
import { annotationDoc } from './formal.js'
import { request, retryableWrite, writeOutcomeUnknown } from './request.js'

export const workKinds = {
  assignments: { kind: 'annotation', key: 'assignmentId', action: '提交标注' },
  reviews: { kind: 'review', key: 'taskItemId', action: '确认定稿' },
  answers: { kind: 'answer', key: 'revisionId', action: '确认答案' },
  retry: { kind: 'retry', key: 'exerciseItemId', action: '提交补练' },
  practice: { kind: 'exercise', key: 'exerciseItemId', action: '提交作答' },
}

export function workspace(scope, kind, workId) {
  const id = encodeURIComponent(workId)
  const path = scope + '/workspaces/' + kind + '/' + id
  const submitPath = {
    annotation: 'assignments/' + id + '/submissions',
    review: 'task-items/' + id + '/final',
    answer: 'revisions/' + id + '/answers',
    retry: 'exercise-items/' + id + '/retries',
    exercise: 'exercise-items/' + id + '/submissions',
  }[kind]
  const personal = kind === 'annotation'
  const review = kind === 'review'
  const write = retryableWrite()
  let writeDraft = retryableWrite()
  let pendingDraft

  async function saveDraft(serialized) {
    const payload = JSON.parse(serialized)
    pendingDraft = serialized
    try {
      const result = await writeDraft(path + '/draft', 'PUT', payload)
      pendingDraft = null
      const rev = review ? result.reviewRev : result.draftRev
      if (!Number.isInteger(rev) || rev <= payload.expectedRev)
        throw Error('服务器未返回新修订号，请核对草稿。')
      return rev
    } catch (error) {
      if (!writeOutcomeUnknown(error)) pendingDraft = null
      throw error
    }
  }
  return {
    resetDraft() {
      pendingDraft = null
      writeDraft = retryableWrite()
    },
    async withGuide(data) {
      const version = data.snapshot?.guideVersion
      if (version && version !== 'v1.2') data.guide = await request(scope + '/guides/' + encodeURIComponent(version))
      return data
    },
    async read() {
      const data = await this.withGuide(await request(path))
      return personal ? annotationDoc(data) : data
    },
    importDraft(doc, file) {
      const data = new FormData()
      data.append('file', file)
      data.append('expectedRev', doc.draftRev)
      data.append('phaseContext', doc.phaseContext)
      data.append('requestId', newId())
      return request(path + '/imports', 'POST', data)
    },
    async save(doc, onRecoveredRevision = () => {}) {
      const { draftRev, snapshot, layout, sourceSetRev, sources } = doc
      const payload = { expectedRev: draftRev, snapshot, layout }
      if (personal) payload.phaseContext = doc.phaseContext
      if (review) Object.assign(payload, { sourceSetRev, sources })
      const serialized = JSON.stringify(payload)
      if (!pendingDraft || pendingDraft === serialized) return saveDraft(serialized)

      // Confirm the unknown write before sending a newer snapshot. Only rebase on our own receipt.
      const prior = JSON.parse(pendingDraft)
      const recoveredRev = await saveDraft(pendingDraft)
      const next = JSON.parse(serialized)
      if (next.expectedRev === prior.expectedRev && next.phaseContext === prior.phaseContext &&
          next.sourceSetRev === prior.sourceSetRev) {
        next.expectedRev = recoveredRev
        onRecoveredRevision(recoveredRev)
      }
      return saveDraft(JSON.stringify(next))
    },
    submit(doc) {
      if (personal && ['CUT', 'ELEMENT'].includes(doc.phase)) {
        return write(scope + '/assignments/' + id + '/phase-submissions', 'POST', {
          phase: doc.phase, draftRev: doc.draftRev,
        })
      }
      const payload = review
        ? { reviewRev: doc.draftRev, sourceSetRev: doc.sourceSetRev }
        : { draftRev: doc.draftRev }
      return write(scope + '/' + submitPath, 'POST', payload)
    },
  }
}
