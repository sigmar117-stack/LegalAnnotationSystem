import { newId } from '../id.js'
import { annotationDoc } from './formal.js'
import { request } from './request.js'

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
  let lastRequest
  async function write(url, method, payload) {
    const key = url + JSON.stringify(payload)
    if (key !== lastRequest?.key) lastRequest = { key, requestId: newId() }
    const result = await request(url, method, { ...payload, requestId: lastRequest.requestId })
    lastRequest = null
    return result
  }
  return {
    async read() {
      const data = await request(path)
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
    async save(doc) {
      const { draftRev, snapshot, layout, sourceSetRev, sources } = doc
      const payload = { expectedRev: draftRev, snapshot, layout }
      if (personal) payload.phaseContext = doc.phaseContext
      if (review) Object.assign(payload, { sourceSetRev, sources })
      const result = await write(path + '/draft', 'PUT', payload)
      const rev = review ? result.reviewRev : result.draftRev
      if (!Number.isInteger(rev) || rev <= draftRev) throw Error('服务器未返回新修订号，请核对草稿。')
      return rev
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
