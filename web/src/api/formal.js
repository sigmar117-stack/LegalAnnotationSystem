import { request } from './request.js'

export const phases = { CUT: '切分', ELEMENT: '要素标注', RELATION: '关系标注' }

export function memberHandoff(scope, memberId) {
  return request(scope + '/members/' + encodeURIComponent(memberId) + '/formal-handoff')
}
const progress = { NOT_STARTED: '未开始', IN_PROGRESS: '进行中', SUBMITTED: '已提交' }
const stages = { DRAFT: '草稿', ANNOTATING: '标注中', REVIEWING: '裁定中', OUTPUT: '已定稿' }

export function localTime(value) {
  return new Date(value).toLocaleString('zh-CN', { dateStyle: 'short', timeStyle: 'short', hour12: false })
}

export async function formalList(scope, page) {
  const items = []
  let number = 1
  while (true) {
    const data = await request(scope + '/' + page + '?page=' + number + '&size=100')
    items.push(...data[page])
    if (!data[page].length || items.length >= data.total) return items
    number++
  }
}

export function assignmentRow(item) {
  const deadline = item.effectiveDeadline ? '截止 ' + localTime(item.effectiveDeadline) : '无截止时间'
  return {
    title: item.documentTitle,
    detail: [item.taskId, item.guideVersion, deadline].join(' · '),
    status: progress[item.progress],
  }
}

export function taskRow(item) {
  return {
    title: item.name,
    detail: item.deadline ? '截止 ' + localTime(item.deadline) : '无截止时间',
    status: stages[item.stage],
  }
}

export function annotationDoc(data) {
  const { text, reasonRange, revisionId } = data.document
  return { ...data, title: revisionId, text, reasonStart: reasonRange.start, reasonEnd: reasonRange.end }
}

export function receiptText(result) {
  if (result.submissionId || result.stageAtSubmit) {
    const stage = stages[result.stageAtSubmit || result.stage]
    return ['已提交', result.submissionId || result.id, localTime(result.submittedAt), stage].join(' · ')
  }
  return phases[result.phase] + '稿已送审 · 第 ' + result.roundNo + ' 轮'
}
