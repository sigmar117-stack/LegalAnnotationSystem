<script setup>
import { computed, onMounted, ref } from 'vue'
import { request } from '../api/request.js'
import { memberHandoff } from '../api/formal.js'
import { roleCodes, editableRoles } from './members.js'

const { scope, owner, actorId } = defineProps({ scope: String, owner: Boolean, actorId: String })
const emit = defineEmits(['refresh', 'expired'])
const formal = scope.startsWith('formal/')
const members = ref([])
const applications = ref([])
const details = ref({})
const search = ref('')
const selected = ref(null)
const roles = ref([])
const handoff = ref(null)
const busy = ref(false)
const error = ref('')
const visible = computed(() => members.value.filter(m => [m.name, m.email, ...m.roles].join(' ').includes(search.value.trim())))
const options = m => editableRoles(m, owner, actorId)

async function load() {
  const [info, people, pending] = await Promise.all([
    request(scope), request(scope + '/members'), formal ? request(scope + '/join-requests?status=PENDING') : [],
  ])
  details.value = info
  members.value = people
  applications.value = pending
  selected.value = null
  handoff.value = null
}

async function run(action) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try { await action() }
  catch (e) {
    if (e.status === 401) emit('expired')
    else error.value = e.message
  } finally { busy.value = false }
}

function modify(path, body, prompt, method = 'POST') {
  if (prompt && !window.confirm(prompt)) return
  run(async () => {
    await request(scope + '/' + path, method, body)
    emit('refresh')
    if (!['dissolve', 'transfer-owner'].includes(path)) await load()
  })
}

function edit(m) {
  selected.value = m.accountId
  roles.value = m.roles.filter(role => roleCodes[role])
}
function memberPath(m) {
  return 'members/' + encodeURIComponent(m.accountId)
}
function changeRoles(m) {
  modify(memberPath(m) + '/roles', { roles: roles.value.map(role => roleCodes[role]) }, '', 'PATCH')
}
function checkHandoff(m) {
  run(async () => {
    handoff.value = null
    handoff.value = { name: m.name, ...await memberHandoff(scope, m.accountId) }
  })
}
function decide(item, approve) {
  modify('join-requests/' + encodeURIComponent(item.id) + '/decision', { approve })
}
onMounted(() => run(load))
</script>

<template>
  <div class="row"><h1>{{ formal ? '成员与身份' : '班级成员' }}</h1>
    <button class="btn" :disabled="busy" @click="run(load)">刷新</button>
  </div>
  <fieldset class="people" :disabled="busy">
    <div class="row" v-if="details.inviteCode || details.classCode">
      <span>{{ formal ? '团体身份码' : '班级码' }}　<code>{{ details.inviteCode || details.classCode }}</code></span>
      <button v-if="owner" class="link" @click="modify('invite-code/reset', {}, '重置后原身份码立即失效，确认重置？')">重置身份码</button>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <section v-if="handoff" class="box handoff">
      <div class="row">
        <h2>{{ handoff.name }}的待交接责任</h2>
        <button class="link" @click="handoff = null">关闭交接信息</button>
      </div>
      <p v-if="!handoff.assignments.length && !handoff.curatorResponsibilities.length">当前没有待交接责任。</p>
      <template v-else>
        <h3 v-if="handoff.assignments.length">标注指派</h3>
        <ul v-if="handoff.assignments.length">
          <li v-for="a in handoff.assignments" :key="a.assignmentId">
            <RouterLink :to="{ query: { org: $route.query.org, page: 'tasks', task: a.taskId } }">
              {{ a.documentTitle }}
            </RouterLink>
          </li>
        </ul>
        <h3 v-if="handoff.curatorResponsibilities.length">裁定任务</h3>
        <ul v-if="handoff.curatorResponsibilities.length">
          <li v-for="t in handoff.curatorResponsibilities" :key="t.taskId">
            <RouterLink :to="{ query: { org: $route.query.org, page: 'tasks', task: t.taskId } }">
              {{ t.taskName }}
            </RouterLink>
          </li>
        </ul>
      </template>
    </section>
    <section class="box" v-if="applications.length">
      <h2 class="box-head">待审核 · {{ applications.length }}</h2>
      <div class="resource-line" v-for="a in applications" :key="a.id">
        <div>{{ a.accountName }} · {{ a.accountEmail }}<p>{{ a.note }}</p></div>
        <button class="btn" @click="decide(a,false)">拒绝</button>
        <button class="btn primary" @click="decide(a,true)">通过</button>
      </div>
    </section>
    <input type="search" v-model="search" placeholder="搜索姓名、邮箱或身份" aria-label="搜索成员">
    <section class="box">
      <h2 class="box-head">成员 · {{ visible.length }}</h2>
      <div v-for="m in visible" :key="m.accountId" class="resource-line">
        <div><strong>{{ m.name }}</strong><p class="muted">{{ m.email }}</p></div>
        <button v-if="formal && m.roles.some(r => ['标注员', '裁定员'].includes(r))" class="link"
          @click="checkHandoff(m)">查看待交接</button>
        <template v-if="selected === m.accountId">
          <label v-for="role in options(m)" :key="role"><input type="checkbox" v-model="roles" :value="role"> {{ role }}</label>
          <button class="btn" @click="selected = null">取消</button>
          <button class="btn primary" @click="changeRoles(m)">保存身份</button>
        </template>
        <template v-else>
          <span>{{ m.roles.join('、') || '未指定' }}</span>
          <button v-if="formal && options(m).length" class="link" @click="edit(m)">修改身份</button>
          <button v-if="owner && !m.owner" class="link" @click="modify('transfer-owner',{newOwnerId:m.accountId},'确认将最高管理转交给'+m.name+'？')">转交管理</button>
          <button v-if="formal && !m.owner && (owner || !m.roles.includes('管理员'))" class="link danger"
            @click="modify(memberPath(m),undefined,'确认移除成员'+m.name+'？','DELETE')">移除</button>
        </template>
      </div>
    </section>
    <button v-if="owner" class="btn danger" @click="modify('dissolve',{},'解散后所有成员都将失去团体访问权限。确认解散 '+details.name+'？')">解散团体</button>
  </fieldset>
</template>

<style scoped>
.people { border: 0; margin: 16px 0; padding: 0; min-width: 0; display: grid; gap: 16px; }
.resource-line { flex-wrap: wrap; gap: 14px; }
.resource-line > div { margin-right: auto; }
.handoff { padding: 14px; }
.handoff h2, .handoff h3 { margin: 0; }
.handoff h3 { margin-top: 10px; font-size: inherit; }
.danger { color: #cf222e; justify-self: start; }
</style>
