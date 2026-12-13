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
  if (!arbiterIds.length) throw Error('请指定本任务的裁定员。')
  return {
    ...base, arbiterIds, guideVersion: 'v1.2',
    items: selected.map(({ title, revisionId, annotatorIds, dueAt }) => {
      if (!annotatorIds.length) throw Error('请为《' + title + '》指定标注员。')
      return { revisionId, annotatorIds, dueAt: timestamp(dueAt) }
    }),
  }
}
