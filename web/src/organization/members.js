export const roleCodes = { 管理员: 'ADMIN', 标注员: 'ANNOTATOR', 裁定员: 'CURATOR' }

export function editableRoles(member, owner, actorId) {
  if (owner && !member.owner) return Object.keys(roleCodes)
  if (!owner && (member.owner || member.roles.includes('管理员') && member.accountId !== actorId)) return []
  return ['标注员', '裁定员']
}
