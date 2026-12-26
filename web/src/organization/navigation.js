const admin = ['documents', 'guide', 'tasks', 'members', 'exports']
const teacher = ['documents', 'answers', 'exercises', 'members', 'statistics']
export const pages = {
  overview: '概览', documents: '文书库', guide: '标签体系', tasks: '任务创建与分配',
  members: '成员与身份', exports: '结果输出', assignments: '我的任务',
  reviews: '待裁定', finals: '已定稿', answers: '标准答案', exercises: '练习',
  statistics: '班级统计', practice: '我的练习', grades: '我的成绩',
}

export function sections(system, roles) {
  const groups = { 工作区: ['overview'] }
  if (system === 'formal') {
    if (roles.includes('最高管理') || roles.includes('管理员')) groups.管理区 = admin
    if (roles.includes('标注员')) groups.标注区 = ['assignments']
    if (roles.includes('裁定员')) groups.裁定区 = ['reviews', 'finals']
  } else {
    if (roles.includes('老师')) {
      groups.班级管理 = teacher
      groups.试做 = ['practice']
    }
    if (roles.includes('学生')) groups.学生区 = ['documents', 'practice', 'grades']
  }
  return groups
}
