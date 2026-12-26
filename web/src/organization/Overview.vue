<script setup>
import { onMounted, ref } from 'vue'
import { request } from '../api/request.js'
import { formalList } from '../api/formal.js'
import { assignedReviews } from '../review/review.js'
import { pages } from './navigation.js'

const { scope, actor, allowed, icons } = defineProps({ scope:String,actor:String,allowed:Set,icons:Object })
const emit = defineEmits(['expired'])
const badges = ref({})
const failed = ref([])
async function load() {
  failed.value = []
  const count = (rows, predicate) => rows.filter(predicate).length
  let tasks
  const list = () => tasks ??= formalList(scope,'tasks')
  const metrics = {
    assignments: async () => count(await formalList(scope,'assignments'), x => x.progress !== 'SUBMITTED') + ' 篇待交',
    tasks: async () => count(await list(),t => t.stage !== 'OUTPUT') + ' 项未完成',
    reviews: async () => assignedReviews(await list(),actor).length + ' 篇跟进中',
    finals: async () => (await formalList(scope,'finals')).length + ' 篇',
    members: async () => scope.startsWith('formal/') ? (await request(scope + '/join-requests?status=PENDING')).length + ' 人待审核'
      : (await request(scope + '/members')).length + ' 人',
    exercises: async () => count(await request(scope + '/exercises'), e => !e.published && !e.closedAt && Date.parse(e.deadline) > Date.now()) + ' 项进行中',
    practice: async () => count(await request(scope + '/exercise-items'), i => !i.submitted && !i.closed) + ' 篇待交',
  }
  await Promise.all([...allowed].filter(k => metrics[k]).map(async k => {
    try { badges.value[k] = await metrics[k]() }
    catch(e) {
      if (e.status === 401) emit('expired')
      else failed.value.push(pages[k])
    }
  }))
}
onMounted(load)
</script>
<template>
  <div class="box">
    <div class="box-head row"><strong>工作区</strong><button class="link" @click="load">刷新</button></div>
    <p v-if="failed.length" role="alert">暂时无法读取{{ failed.join('、') }}的统计。</p>
    <RouterLink v-for="key in [...allowed].slice(1)" :key="key" class="resource-link"
      :to="{query:{org:$route.query.org,page:key}}">
      <component :is="icons[key]" />{{ pages[key] }}
      <span class="muted" style="margin-left:auto">{{ badges[key] }}</span>
    </RouterLink>
  </div>
</template>
