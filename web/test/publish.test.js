import test from 'node:test'
import assert from 'node:assert/strict'
import { assignmentChanges, publication } from '../src/organization/publish.js'

const form = {
  name: '案例', deadline: '2026-12-20T10:00', arbiterIds: ['U1'], autoPublish: true,
  items: [
    { revisionId: 'V1', title: '甲', checked: true, annotatorIds: ['U2'], dueAt: '2026-12-19T10:00' },
    { revisionId: 'V2', title: '乙', checked: true, annotatorIds: [], dueAt: '' },
  ],
}
test('逐篇指派，排除未选文书，单篇期限单独发送', () => {
  assert.throws(() => publication(form, true), /乙/)
  const task = publication({ ...form, items: [form.items[0], { ...form.items[1], checked: false }] }, true)
  assert.deepEqual(task.items, [{ revisionId: 'V1', annotatorIds: ['U2'], finalCuratorId: 'U1', deadline: new Date(form.items[0].dueAt).toISOString() }])
  assert.deepEqual(task.curatorIds, ['U1'])
})
test('教学练习面向全班，只提交修订号和练习配置', () => {
  const data = publication(form, false)
  assert.deepEqual(data.items, [{ revisionId: 'V1' }, { revisionId: 'V2' }])
  assert.equal(data.autoPublish, true)
  assert.equal('arbiterIds' in data, false)
})

test('改派分离新增、失效和期限覆盖，清空个人期限后继承篇目期限', () => {
  const data = assignmentChanges([
    { userId: 'U1', checked: false, original: { id:'A1' } },
    { userId: 'U2', checked: true, deadline: '', original: { id:'A2', deadline: '2027-02-10T00:00:00Z' } },
    { userId: 'U3', checked: true, deadline: '' },
    { userId: 'U4', checked: true, deadline: '', original: { id:'A4', deadline: null } },
  ])
  assert.deepEqual(data, {
    add: [{ userId:'U3', deadline:null }], removeAssignmentIds:['A1'],
    deadlineUpdates: [{ assignmentId:'A2', deadline:null }],
  })
})
