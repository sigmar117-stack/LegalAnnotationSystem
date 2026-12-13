import test from 'node:test'
import assert from 'node:assert/strict'
import { sections } from '../src/organization/navigation.js'
import { createOrganization, joinOrganization, scopePath } from '../src/api/organization.js'

test('兼任身份按团体隔离，管理员不会自动获得标注和裁定入口', () => {
  const a = sections('formal', ['管理员', '裁定员'])
  assert.ok(a.管理区.includes('members'))
  assert.ok(a.裁定区.includes('reviews'))
  assert.equal(a.标注区, undefined)
  const b = sections('formal', ['标注员'])
  assert.deepEqual(Object.values(b).flat(), ['overview', 'assignments'])
  assert.equal(sections('teaching', ['学生']).班级管理, undefined)
  assert.ok(sections('teaching', ['老师']).班级管理.includes('answers'))
})

test('两个域分别建组织，入团申请与直接入班使用各自的接口', async t => {
  const calls = []
  t.mock.method(globalThis, 'fetch', async (path, options) => {
    calls.push([path, options.method, JSON.parse(options.body)])
    return Response.json({ ok: true, data: {} })
  })
  await createOrganization('formal', '甲')
  await createOrganization('teaching', '乙')
  await joinOrganization('formal', 'A')
  await joinOrganization('teaching', 'B')
  assert.deepEqual(calls, [
    ['/api/formal/teams', 'POST', { name: '甲' }],
    ['/api/teaching/classes', 'POST', { name: '乙' }],
    ['/api/formal/join-requests', 'POST', { inviteCode: 'A' }],
    ['/api/teaching/memberships', 'POST', { classCode: 'B' }],
  ])
  assert.equal(scopePath('formal', 'G1'), 'formal/teams/G1')
  assert.equal(scopePath('teaching', 'C1'), 'teaching/classes/C1')
})
