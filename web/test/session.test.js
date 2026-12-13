import test from 'node:test'
import assert from 'node:assert/strict'
import { login, currentSession, logout, register } from '../src/api/session.js'

test('正式登录仅传入邮箱与密码，返回用户和团体', async t => {
  const user = { name: '甲', organizations: [{ id: 'G1', name: '一组', roles: ['标注员'] }] }
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    assert.equal(url, '/api/formal/sessions')
    assert.equal(options.method, 'POST')
    assert.deepEqual(JSON.parse(options.body), { email: 'a@example.org', password: 'test' })
    return Response.json({ ok: true, data: user })
  })
  assert.deepEqual(await login('formal', 'a@example.org', 'test'), user)
})

test('未登录时显示登录页，服务器错误不能当作未登录', async t => {
  const fetch = t.mock.method(globalThis, 'fetch', async url => {
    assert.equal(url, '/api/teaching/sessions/current')
    return Response.json({ message: '未登录' }, { status: 401 })
  })
  assert.equal(await currentSession('teaching'), null)
  fetch.mock.mockImplementation(async () => new Response(null, { status: 503 }))
  await assert.rejects(currentSession('teaching'), /服务暂时不可用/)
})

test('教学退出只删除本域会话，支持 204 响应', async t => {
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    assert.equal(url, '/api/teaching/sessions/current')
    assert.equal(options.method, 'DELETE')
    return new Response(null, { status: 204 })
  })
  await logout('teaching')
})

test('重复注册显示服务器返回的原因', async t => {
  t.mock.method(globalThis, 'fetch', async url => {
    assert.equal(url, '/api/formal/registrations')
    return Response.json({ message: '邮箱已注册' }, { status: 409 })
  })
  await assert.rejects(register({ email: 'a@example.org' }), /邮箱已注册/)
})
