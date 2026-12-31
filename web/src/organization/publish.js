function timestamp(value) {
  return value ? new Date(value).toISOString() : null
}

export function publication(form, formal) {
  const { name, deadline, items, arbiterIds, autoPublish } = form
  if (!name.trim()) throw Error('请填写名称。')
  const selected = items.filter(item => item.checked)
  if (!selected.length) throw Error('请至少选择一篇文书。')
  const base = { name: name.trim(), deadline: timestamp(deadline) }
  if (!formal) {
    if (!deadline) throw Error('请填写练习截止时间。')
    return { ...base, autoPublish, items: selected.map(({ revisionId }) => ({ revisionId })) }
  }
  if (!deadline) throw Error('请填写任务截止时间。')
  if (!arbiterIds.length) throw Error('请指定本任务的裁定员。')
  return {
    ...base, curatorIds: arbiterIds, defaultCuratorId: arbiterIds[0], guideVersion: form.guideVersion?.trim() || 'v1.2',
    items: selected.map(({ title, revisionId, annotatorIds, dueAt, finalCuratorId }) => {
      if (!annotatorIds.length) throw Error('请为《' + title + '》指定标注员。')
      if (finalCuratorId && !arbiterIds.includes(finalCuratorId)) throw Error('请重新选择《' + title + '》的负责人。')
      return { revisionId, annotatorIds, deadline: timestamp(dueAt), finalCuratorId: finalCuratorId || arbiterIds[0] }
    }),
  }
}

export function localInput(value) {
  if (!value) return ''
  const date = new Date(value)
  return new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0,16)
}

export function assignmentChanges(rows) {
  const add = [], removeAssignmentIds = [], deadlineUpdates = []
  for (const { userId, original, checked, deadline } of rows) {
    if (!original && checked) add.push({ userId, deadline: timestamp(deadline) })
    if (original && !checked) removeAssignmentIds.push(original.id)
    if (original && checked && localInput(original.deadline) !== deadline)
      deadlineUpdates.push({ assignmentId: original.id, deadline: timestamp(deadline) })
  }
  if (!add.length && !removeAssignmentIds.length && !deadlineUpdates.length) throw Error('指派没有变化。')
  return { add, removeAssignmentIds, deadlineUpdates }
}
