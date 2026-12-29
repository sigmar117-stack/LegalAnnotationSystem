<script setup>
import { computed, onMounted, ref } from 'vue'
import { request, retryableWrite } from '../api/request.js'
import { assignmentChanges, localInput } from './publish.js'
import { localTime } from '../api/formal.js'

const { scope, task } = defineProps({ scope: String, task: Object })
const emit = defineEmits(['done','close','expired'])
const members = ref([])
const error = ref('')
const busy = ref(false)
const write = retryableWrite()
const handoff = ref({ fromUserId: '', toUserId: '', reason: '' })
const curators = computed(() => members.value.filter(m => m.roles.includes('裁定员')))
const editing = ref(null)
const people = ref([])
const name = id => members.value.find(m => m.accountId === id)?.name || id
function edit(item) {
  editing.value = item
  people.value = members.value.filter(m => m.roles.includes('标注员')).map(m => {
    const a = item.assignments.find(a => a.active && a.userId === m.accountId)
    return { userId: m.accountId, checked: !!a, original: a, deadline: localInput(a?.deadline) }
  })
}
async function run(action) {
  if (busy.value) return
  error.value = ''
  busy.value = true
  try { await action() }
  catch (e) {
    if (e.status === 401) emit('expired')
    else error.value = e.message
  } finally { busy.value = false }
}
function send(item) {
  run(async () => {
    const path = item ? '/task-items/' + encodeURIComponent(item.taskItemId) + '/assignments'
      : '/tasks/' + encodeURIComponent(task.taskId) + '/curators'
    const data = item ? assignmentChanges(people.value) : handoff.value
    if (item && data.removeAssignmentIds.length && !confirm('移除指派会使其提交退出当前候选，确认调整？')) return
    await write(scope + path, 'PATCH', data)
    emit('done', '任务已更新。')
  })
}
onMounted(() => run(async () => { members.value = await request(scope + '/members') }))
</script>

<template>
  <div class="box org-form">
    <div class="box-head row"><strong>{{ task.name }}</strong><button class="link" @click="emit('close')">关闭</button></div>
    <fieldset :disabled="busy">
      <p v-if="error" role="alert">{{ error }}</p>
      <section v-for="item in task.items" :key="item.taskItemId" class="assign">
        <div class="row"><strong>{{ item.documentTitle }}</strong><span>{{ item.submitted }} / {{ item.assigned }} 已交</span>
          <button v-if="!item.finalized" class="link" @click="edit(item)">调整指派</button>
          <span v-else>已定稿</span>
        </div>
        <div class="muted">负责人 {{ name(item.finalCuratorId) }} · 截止 {{ localTime(item.deadline || task.deadline) }}</div>
        <template v-if="editing === item">
          <div v-for="m in people" :key="m.userId" class="row">
            <label><input v-model="m.checked" type="checkbox"> {{ name(m.userId) }}</label>
            <label v-if="m.checked">个人截止时间（留空继承）<input type="datetime-local" v-model="m.deadline"></label>
          </div>
          <div class="row"><button class="btn" @click="editing = null">取消</button><button class="btn primary" @click="send(item)">保存指派</button></div>
        </template>
        <div v-else v-for="a in item.assignments" :key="a.id">
          {{ name(a.userId) }} · {{ !a.active ? '已移除' : ({ NOT_STARTED: '未开始', IN_PROGRESS: '进行中', SUBMITTED: '已提交' })[a.progress] }}
          <span v-if="a.deadline"> · {{ localTime(a.deadline) }}</span>
        </div>
      </section>
      <form v-if="task.stage !== 'OUTPUT'" class="assign fields" @submit.prevent="send(null)">
        <label>原裁定员<select v-model="handoff.fromUserId" required>
          <option v-for="id in task.curatorIds" :key="id" :value="id">{{ name(id) }}</option>
        </select></label>
        <label>新裁定员<select v-model="handoff.toUserId" required>
          <option v-for="m in curators.filter(m => m.accountId !== handoff.fromUserId)" :key="m.accountId" :value="m.accountId">{{ m.name }}</option>
        </select></label>
        <label>交接理由<input required v-model.trim="handoff.reason"></label>
        <button class="btn">交接裁定任务</button>
      </form>
    </fieldset>
  </div>
</template>
