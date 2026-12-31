<script setup>
import { computed, defineAsyncComponent, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { RefreshCw, Search } from '@lucide/vue'
import { request, retryableWrite } from '../api/request.js'
import { assignmentRow, formalList, localTime, taskRow } from '../api/formal.js'
import { workKinds } from '../api/workspace.js'
import DocumentForm from './DocumentForm.vue'
import PublishForm from './PublishForm.vue'
import './forms.css'
import { pages } from './navigation.js'

const { scope, page, roles } = defineProps({ scope: String, page: String, roles: Array })
const emit = defineEmits(['expired'])
const route = useRoute()
const router = useRouter()
const TaskDetails = defineAsyncComponent(() => import('./TaskDetails.vue'))
const ResultsPanel = defineAsyncComponent(() => import('./ResultsPanel.vue'))
const formOpen = ref(false)
const item = ref(null)
const busy = ref(false)
const write = retryableWrite()
const notice = ref('')
const create = {
  documents: roles.some(r => ['最高管理', '管理员', '老师'].includes(r)) ? '导入文书' : '',
  tasks: '新建任务', exercises: '布置练习',
}[page]

function open(record = null) {
  item.value = record
  formOpen.value = true
  notice.value = ''
}
function close() {
  formOpen.value = false
  if (page === 'tasks' && route.query.task) {
    const query = { ...route.query }
    delete query.task
    return router.replace({ query })
  }
}
async function done(message) {
  await close()
  notice.value = message || { documents: '文书已入库。', exercises: '练习已发布。', tasks: '任务已创建。' }[page]
  await reload()
}
async function changeState(record, publish = false) {
  if (busy.value) return
  const formal = page === 'tasks'
  const path = formal ? 'tasks/' + encodeURIComponent(record.taskId) + '/start'
    : 'exercises/' + encodeURIComponent(record.exerciseId) + (publish ? '/publish' : '/close')
  if (!window.confirm((formal ? '确认启动' : publish ? '有标准答案的篇目将停止交卷并公布，缺答案的篇目保持原状。确认公布' : '提前结束后将停止提交，确认结束') + '《' + record.name + '》？')) return
  busy.value = true
  try {
    await write(scope + '/' + path, 'POST')
    await reload()
  } catch (e) {
    if (e.status === 401) emit('expired')
    else error.value = e.message
  } finally { busy.value = false }
}
const sources = {
  documents: 'documents', members: 'members', tasks: 'tasks', assignments: 'assignments',
  exports: 'exports',
  answers: 'documents', exercises: 'exercises', practice: 'exercise-items', grades: 'exercise-items',
  statistics: 'exercises', guide: 'guides/v1.2',
}
const loading = ref(false)
const error = ref('')
const rows = ref([])
const term = ref('')
const filtered = computed(() => rows.value.filter(row => [row.title, row.detail, row.status].join(' ').includes(term.value.trim())))
const linkedTask = computed(() => page === 'tasks' && typeof route.query.task === 'string'
  ? rows.value.find(row => row.item.taskId === route.query.task)?.item : null)
watch(linkedTask, task => { if (task) open(task) })

function display(item) {
  switch (page) {
    case 'members': return { title: item.name, detail: item.email, status: item.roles.join('、') }
    case 'exports': return { title: item.exportId, detail: item.format, status: item.status }
    case 'answers': return { title:item.title, detail:item.kind, status:item.answerReady ? '已确认' : '待标注' }
    case 'guide': return { title: item.code, detail: item.name }
    case 'tasks': return taskRow(item)
    case 'exercises': case 'statistics': return { title: item.name, detail: localTime(item.deadline), status: (item.published || item.closedAt || Date.parse(item.deadline) <= Date.now() ? '已结束' : '进行中') + (item.published ? ' · 已公布' : item.items.some(i => i.answerId) ? ' · 部分已公布' : ' · 未公布') }
    case 'assignments': return assignmentRow(item)
    case 'practice': case 'grades': return { title: item.title, detail: [item.exerciseName, localTime(item.deadline)].filter(Boolean).join(' · '), status: item.status + (item.published && item.submitted ? ' · 已公布' : '') }
    default: return { title: item.title, detail: item.kind, status: item.status }
  }
}

async function reload() {
  error.value = ''
  loading.value = true
  try {
    const data = ['tasks', 'assignments'].includes(page)
      ? await formalList(scope, page) : await request(scope + '/' + sources[page])
    const items = page === 'guide' ? [...data.elements, ...data.relations] : data
    rows.value = items.map(item => ({ item, ...display(item) }))
  } catch (e) {
    if (e.status === 401) emit('expired')
    else error.value = e.status ? e.message : '无法读取' + pages[page] + '，请检查服务。'
  } finally {
    loading.value = false
  }
}
const work = workKinds[page]
function titleOf(id) {
  return rows.value.find(row => row.item.assignmentId === id)?.title
}
defineExpose({ reload, titleOf })
onMounted(reload)
</script>

<template>
  <div class="row">
    <h1>{{ pages[page] }}</h1>
    <div class="row actions">
      <button class="btn" :disabled="loading || formOpen" @click="reload"><RefreshCw />刷新</button>
      <button v-if="create && !formOpen" class="btn primary" @click="open()">{{ create }}</button>
    </div>
  </div>
  <p v-if="notice" role="status">{{ notice }}</p>
  <template v-if="formOpen && !$route.query.work">
    <DocumentForm :manager="!!create" v-if="page === 'documents'" :scope="scope" :item="item" @expired="emit('expired')" @close="formOpen = false" @done="done" />
    <TaskDetails v-else-if="page === 'tasks' && item" :scope="scope" :task="item" @expired="emit('expired')" @close="close" @done="done" />
    <ResultsPanel v-else-if="['grades','statistics'].includes(page)" :scope="scope" :item="item" :teacher="page === 'statistics'"
      @expired="emit('expired')" @close="formOpen = false" />
    <PublishForm v-else :item="item" :scope="scope" :formal="page === 'tasks'" @expired="emit('expired')" @close="formOpen = false" @done="done" />
  </template>
  <div v-show="!formOpen">
    <label class="resource-search"><Search /><input v-model="term" type="search" :placeholder="'搜索' + pages[page]" /></label>
    <p v-if="error" role="alert">{{ error }}</p>
    <div v-else class="box">
      <div class="box-head"><strong>{{ pages[page] }}</strong><span class="muted">{{ filtered.length }} 条</span></div>
      <p v-if="loading" class="resource-empty">正在读取…</p>
      <p v-else-if="!filtered.length" class="resource-empty">{{ term ? '没有匹配的记录。' : '暂无记录。' }}</p>
      <div v-for="row in filtered" :key="row.item" class="resource-line">
        <div>
          <RouterLink v-if="work" class="link" :to="{ query: { ...$route.query, work: row.item[work.key] } }"><strong>{{ row.title }}</strong></RouterLink>
          <button v-else-if="['documents','grades','statistics','tasks','exercises'].includes(page)" class="link" @click="open(row.item)"><strong>{{ row.title }}</strong></button>
          <strong v-else>{{ row.title }}</strong><p class="muted">{{ row.detail }}</p></div>
        <small class="muted">{{ row.status }}</small>
        <button v-if="page === 'tasks' && row.item.stage === 'DRAFT' && roles.some(r => ['最高管理', '管理员'].includes(r))" class="btn" :disabled="busy" @click="changeState(row.item)">启动任务</button>
        <button v-if="page === 'exercises' && !row.item.published && !row.item.closedAt && Date.parse(row.item.deadline) > Date.now()" class="btn" :disabled="busy" @click="changeState(row.item)">提前结束</button>
        <button v-if="page === 'exercises' && !row.item.published && row.item.items.some(i => i.publicationStatus === 'READY')" class="btn" :disabled="busy" @click="changeState(row.item,true)">公布答案</button>
      </div>
    </div>
  </div>
</template>
