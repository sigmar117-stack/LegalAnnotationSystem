const reasons = {
  EXPECTED_GENERAL: '此处需要一般判断',
  EXPECTED_SPECIFIC: '此处需要个别判断',
  UNKNOWN_PROP: '找不到引用的命题',
  UNKNOWN_RELATION: '找不到引用的关系',
  CYCLE: '存在循环引用',
  MISSING_TEXT: '裁判理由中还有未切分的文字',
  INVALID_SEQUENCE: '请核对命题序号',
  INVALID_LABEL: '请选择有效的要素类型',
  INVALID_RANGE: '请检查片段边界和重叠区间',
  INVALID_NESTING: '关系嵌套方向不符合指南第 5.3 节',
  DUPLICATE_RELATION: '存在内容相同的关系',
  DUPLICATE_ENDPOINT: '端点重复',
  IDENTITY_REPRESENTATIVE: '同一关系后续连线使用组内最大序号命题',
}

export function describeIssue(snapshot, issue) {
  const relations = snapshot.relations
  const element = snapshot.elements.find(e => e.id === issue.id)
  let relation = relations.find(r => r.relationId === issue.id)
  const location = []
  if (element) location.push(element.seq ? 'P' + element.seq : '片段 ' + (snapshot.elements.indexOf(element) + 1))
  if (relation) location.push(relation.kind + ' 关系')
  const target = relation?.relationId || element?.id
  let owner = target
  const indices = [...(issue.path || '').matchAll(/(?:args|c)\[(\d+)\]/g)]
  for (const [, index] of indices) {
    if (!relation) break
    owner = relation.relationId
    const arg = relation.args[index]
    const prop = snapshot.elements.find(e => e.id === arg?.id)
    relation = relations.find(r => r.relationId === arg?.id)
    const label = prop?.seq ? ' P' + prop.seq : relation ? ' ' + relation.kind : ''
    location.push('第 ' + (Number(index) + 1) + ' 项' + label)
  }
  if (issue.path && !indices.length) location.push(issue.path)
  location.push(reasons[issue.reason] || issue.reason)
  return { target: owner, text: location.join(' · ') }
}
