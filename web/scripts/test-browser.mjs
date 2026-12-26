import { chromium } from 'playwright'
import { unzipSync } from 'fflate'
import { readFile } from 'node:fs/promises'
import assert from 'node:assert/strict'
const origin = 'http://127.0.0.1:' + (process.env.WEB_PORT || 5187)
const password = process.env.LEGAL_TEST_PASSWORD
assert.ok(password,'Set LEGAL_TEST_PASSWORD to the seeded password')
const browser = await chromium.launch({ channel:process.env.PLAYWRIGHT_CHANNEL || undefined })
const errors=[]
async function login(user, domain='formal') {
  const p=await browser.newPage({ viewport:{ width:1280, height:720 }, acceptDownloads:true })
  p.on('pageerror',e=>errors.push(e.message))
  p.on('response',r=>{ if (r.status()>=400 && !r.url().endsWith('sessions/current')) errors.push(r.url()+' '+r.status()) })
  p.on('dialog',d=>d.accept())
  p.setDefaultTimeout(10000)
  await p.goto(origin+'/#/'+domain)
  await p.getByLabel('邮箱').fill(user+'@test.local')
  await p.getByLabel('密码').fill(password)
  await p.getByRole('button',{name:'登录',exact:true}).click()
  await p.locator('a.org').last().click()
  await p.locator('.org-nav').waitFor()
  return p
}
const nav=(page,name)=>page.locator('.org-nav').getByRole('link',{name,exact:true}).click()
const click=(page,name)=>page.getByRole('button',{name,exact:true}).first().click()
try {
  const teacher = await login('teacher','teaching')
  await nav(teacher,'班级统计')
  await teacher.locator('.resource-line button').first().click()
  await teacher.getByText(/平均相似率/).waitFor()
  await nav(teacher,'成员与身份')
  await teacher.getByText(/班级码/).waitFor()
  const student = await login('stu1','teaching')
  await nav(student,'我的成绩')
  await student.locator('.resource-line button').first().click()
  await student.getByText(/相似率 100/).waitFor()
  await student.getByLabel('切换作答').selectOption('submission')
  assert.equal(await student.locator('mark').count(),2)
  assert.equal(await student.getByLabel('关系表达式').count(),0)
  console.log('Teaching pages passed')
  const admin = await login('admin')
  if (await admin.getByLabel('当前团体').inputValue() !== 'team-a') await admin.getByLabel('当前团体').selectOption('team-a')
  await nav(admin,'成员与身份')
  await admin.getByText(/团体身份码/).waitFor()
  await nav(admin,'任务创建与分配')
  await admin.locator('.resource-line button.link').first().click()
  await admin.getByText(/负责人/).first().waitFor()
  await nav(admin,'结果输出')
  const downloaded=admin.waitForEvent('download')
  await click(admin,'下载 ZIP')
  const files=unzipSync(await readFile(await (await downloaded).path()))
  const names=Object.keys(files)
  const bytes=ext => files[names.find(n => n.endsWith(ext))]
  assert.ok(new TextDecoder().decode(bytes('.svg')).includes('<svg'))
  assert.deepEqual([...bytes('.png').slice(0,4)],[137,80,78,71])
  assert.deepEqual([...bytes('.jpg').slice(0,2)],[255,216])
  assert.ok(files['images.json'])
  const curator=await login('cur1')
  await nav(curator,'已定稿')
  await curator.getByRole('link',{name:'查看定稿'}).first().click()
  await curator.locator('.board svg').waitFor()
  assert.equal(await curator.getByLabel('关系表达式').count(),0)
  console.log('Formal pages and image archive passed')
  assert.deepEqual(errors,[])
} catch (e) {
  for (const ctx of browser.contexts()) for (const p of ctx.pages()) console.error(p.url(),(await p.locator('body').innerText()).slice(-380))
  console.error(errors)
  throw e
} finally { await browser.close() }
