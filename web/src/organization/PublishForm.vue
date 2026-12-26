<script setup>
import { onMounted, reactive, ref } from 'vue'
import { newId } from '../id.js'
import { request } from '../api/request.js'
import { publication } from './publish.js'

const { scope, formal } = defineProps({ scope: String, formal: Boolean })
const emit = defineEmits(['done', 'close', 'expired'])
const form = reactive({ name: '', deadline: '', arbiterIds: [], autoPublish: false, items: [] })
const members = ref([])
const busy = ref(false)
const error = ref('')
async function run(action) {
  busy.value = true
  error.value = ''
  try { await action() }
  catch (e) {
    if (e.status === 401) emit('expired')
    else error.value = e.message
  } finally { busy.value = false }
}
onMounted(() => run(async () => {
  const [docs, users] = await Promise.all([
    request(scope + '/documents'), formal ? request(scope + '/members') : [],
  ])
  form.items = docs.map(d => ({ ...d, checked: false, dueAt: '', annotatorIds: [] }))
  members.value = users
}))
function send() {
  run(async () => {
    await request(scope + (formal ? '/tasks' : '/exercises'), 'POST', { ...publication(form, formal), requestId: newId() })
    emit('done')
  })
}
</script>

<template>
  <form class="box org-form" @submit.prevent="send">
    <div class="box-head row"><strong>{{ formal ? '新建标注任务' : '布置练习' }}</strong>
      <button type="button" class="link" :disabled="busy" @click="$emit('close')">取消</button>
    </div>
    <fieldset :disabled="busy">
      <div class="fields">
        <label>名称<input v-model="form.name" required></label>
        <label>统一截止时间<input v-model="form.deadline" type="datetime-local" required></label>
      </div>
      <div v-if="formal">
        <strong>裁定员</strong>
        <label v-for="u in members.filter(u => u.roles.includes('裁定员'))" :key="u.accountId" class="option">
          <input v-model="form.arbiterIds" type="checkbox" :value="u.accountId">{{ u.name }}
        </label>
        <span v-if="!members.some(u => u.roles.includes('裁定员'))" class="muted"> 暂无裁定员</span>
      </div>
      <label v-else><input v-model="form.autoPublish" type="checkbox"> 到期自动公布答案</label>
      <p v-if="!busy && !form.items.length" class="muted">请先在文书库中导入文书。</p>
      <section v-for="item in form.items" :key="item.revisionId" class="assign">
        <label><input v-model="item.checked" type="checkbox"> {{ item.title }}</label>
        <div v-if="item.checked && formal">
          <span>标注员（启动时至少两人）</span>
          <label v-for="u in members.filter(u => u.roles.includes('标注员'))" :key="u.accountId" class="option">
            <input v-model="item.annotatorIds" type="checkbox" :value="u.accountId">{{ u.name }}
          </label>
          <label>最终裁定负责人
            <select v-model="item.finalCuratorId">
              <option :value="undefined">默认首位裁定员</option>
              <option v-for="u in members.filter(u => form.arbiterIds.includes(u.accountId))" :key="u.accountId" :value="u.accountId">{{ u.name }}</option>
            </select>
          </label>
          <label>单篇截止时间（选填）<input v-model="item.dueAt" type="datetime-local"></label>
        </div>
      </section>
      <p v-if="error" role="alert">{{ error }}</p>
      <button class="btn primary" :disabled="busy || !form.items.length">{{ formal ? '创建任务' : '发布练习' }}</button>
    </fieldset>
  </form>
</template>
