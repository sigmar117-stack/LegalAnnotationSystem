<script setup>
import { onMounted, reactive, ref } from 'vue'
import { request, retryableWrite } from '../api/request.js'
import { publication, localInput } from './publish.js'

const { scope, formal, item:exercise } = defineProps({ scope: String, formal: Boolean, item:Object })
const emit = defineEmits(['done', 'close', 'expired'])
const form = reactive({ guideVersion: 'v1.2', name: '', deadline: '', arbiterIds: [], autoPublish: false, items: [] })
const members = ref([])
const busy = ref(false)
const error = ref('')
const write = retryableWrite()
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
onMounted(() => run(async () => {
  const [docs, users] = await Promise.all([
    request(scope + '/documents'), formal ? request(scope + '/members') : [],
  ])
  const selected = new Set()
  if (exercise) {
    form.name = exercise.name
    form.deadline = localInput(exercise.deadline)
    form.autoPublish = exercise.autoPublish
    for (const e of exercise.items) {
      selected.add(e.revisionId)
      if (!docs.some(d => d.revisionId === e.revisionId)) docs.push(e)
    }
  }
  form.items = docs.map(d => ({ ...d, checked:selected.has(d.revisionId), dueAt: '', annotatorIds: [] }))
  members.value = users
}))
function send() {
  run(async () => {
    const path = formal ? '/tasks' : exercise ? '/exercises/' + encodeURIComponent(exercise.exerciseId) : '/exercises'
    await write(scope + path, exercise ? 'PUT' : 'POST', {
      ...publication(form, formal), expectedRev:exercise?.revision,
    })
    emit('done',exercise ? '练习已修改。' : '')
  })
}
function publishItem(entry) {
  if (!window.confirm('公布《' + entry.title + '》后，本篇将停止交卷。确认公布？')) return
  run(async () => {
    await write(scope + '/exercise-items/' + encodeURIComponent(entry.exerciseItemId) + '/publication', 'POST')
    emit('done', '本篇答案已公布。')
  })
}
</script>

<template>
  <form class="box org-form" @submit.prevent="send">
    <div class="box-head row"><strong>{{ formal ? '新建标注任务' : exercise ? '修改练习' : '布置练习' }}</strong>
      <button type="button" class="link" :disabled="busy" @click="$emit('close')">取消</button>
    </div>
    <section v-if="exercise">
      <strong>逐篇公布答案</strong>
      <div v-for="entry in exercise.items" :key="entry.exerciseItemId" class="row">
        <span>{{ entry.title }}</span>
        <small v-if="entry.answerId">已公布</small>
        <small v-else-if="!entry.answerReady">标准答案待补</small>
        <button v-else type="button" class="btn" :disabled="busy" @click="publishItem(entry)">公布本篇</button>
      </div>
    </section>
    <fieldset :disabled="busy || !!exercise?.closedAt || exercise?.items.some(i => i.answerId) || Date.parse(exercise?.deadline) <= Date.now()">
      <div class="fields">
        <label>名称<input v-model="form.name" required></label>
        <label>统一截止时间<input v-model="form.deadline" type="datetime-local" required></label>
      </div>
      <div v-if="formal">
        <label>指南版本<input v-model="form.guideVersion" required maxlength="128"></label>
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
      <button class="btn primary" :disabled="busy || !form.items.length">{{ formal ? '创建任务' : exercise ? '保存修改' : '发布练习' }}</button>
    </fieldset>
  </form>
</template>
