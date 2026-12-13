<script setup>
import { computed, onMounted, ref } from 'vue'
import { RefreshCw, Search } from '@lucide/vue'
import { request } from '../api/request.js'
import { workKinds } from '../api/workspace.js'
import { pages } from './navigation.js'

const { scope, page, roles } = defineProps({ scope: String, page: String, roles: Array })
const emit = defineEmits(['expired'])
const sources = {
  documents: 'documents', members: 'members', tasks: 'tasks', assignments: 'assignments',
  reviews: 'reviews?status=pending', finals: 'reviews?status=final', exports: 'exports',
  answers: 'documents', exercises: 'exercises', practice: 'exercise-items', grades: 'exercise-items',
  statistics: 'exercises', guide: 'guides/v1.2',
}
const loading = ref(false)
const error = ref('')
const rows = ref([])
const term = ref('')
const filtered = computed(() => rows.value.filter(row => [row.title, row.detail, row.status].join(' ').includes(term.value.trim())))

function display(item) {
  switch (page) {
    case 'members': return { title: item.name, detail: item.email, status: item.roles.join('、') }
    case 'exports': return { title: item.exportId, detail: item.format, status: item.status }
    case 'guide': return { title: item.code, detail: item.name }
    case 'tasks': return { title: item.name, detail: item.deadline, status: item.stage }
    case 'exercises': case 'statistics': return { title: item.name, detail: item.deadline, status: item.closedAt ? '已结束' : '进行中' }
    case 'assignments': return { title: item.title, detail: [item.taskName, item.dueAt].filter(Boolean).join(' · '), status: item.status }
    case 'practice': case 'grades': return { title: item.title, detail: [item.exerciseName, item.deadline].filter(Boolean).join(' · '), status: item.status }
    default: return { title: item.title, detail: item.kind, status: item.status }
  }
}

async function reload() {
  error.value = ''
  loading.value = true
  try {
    const data = await request(scope + '/' + sources[page])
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
defineExpose({ reload })
onMounted(reload)
</script>

<template>
  <div class="row">
    <h1>{{ pages[page] }}</h1>
    <button class="btn" :disabled="loading" @click="reload"><RefreshCw />刷新</button>
  </div>
  <label class="resource-search"><Search /><input v-model="term" type="search" :placeholder="'搜索' + pages[page]" /></label>
  <p v-if="error" role="alert">{{ error }}</p>
  <div v-else class="box">
    <div class="box-head"><strong>{{ pages[page] }}</strong><span class="muted">{{ filtered.length }} 条</span></div>
    <p v-if="loading" class="resource-empty">正在读取…</p>
    <p v-else-if="!filtered.length" class="resource-empty">{{ term ? '没有匹配的记录。' : '暂无记录。' }}</p>
    <div v-for="row in filtered" :key="row.item" class="resource-line">
      <div>
        <RouterLink v-if="work" class="link" :to="{ query: { ...$route.query, work: row.item[work.key] } }"><strong>{{ row.title }}</strong></RouterLink>
        <strong v-else>{{ row.title }}</strong><p class="muted">{{ row.detail }}</p></div>
      <small class="muted">{{ row.status }}</small>
    </div>
  </div>
</template>
