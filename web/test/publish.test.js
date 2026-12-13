import test from 'node:test'
import assert from 'node:assert/strict'
import { publication } from '../src/organization/publish.js'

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
  assert.deepEqual(task.items, [{ revisionId: 'V1', annotatorIds: ['U2'], dueAt: new Date(form.items[0].dueAt).toISOString() }])
  assert.deepEqual(task.arbiterIds, ['U1'])
})
test('教学练习面向全班，只提交修订号和练习配置', () => {
  const data = publication(form, false)
  assert.deepEqual(data.items, [{ revisionId: 'V1' }, { revisionId: 'V2' }])
  assert.equal(data.autoPublish, true)
  assert.equal('arbiterIds' in data, false)
})
