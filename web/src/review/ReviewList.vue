<script setup>
import { onMounted, ref } from 'vue'
import { formalList, localTime } from '../api/formal.js'
import { assignedReviews } from './review.js'

const { scope, actorId, finals } = defineProps({ scope: String, actorId: String, finals: Boolean })
const emit = defineEmits(['expired'])
const items = ref([])
const busy = ref(false)
const error = ref('')
async function reload() {
  busy.value = true
  error.value = ''
  try {
    items.value = finals ? await formalList(scope,'finals') : assignedReviews(await formalList(scope,'tasks'), actorId)
  } catch(e) {
    if (e.status === 401) emit('expired')
    else error.value = e.message
  } finally { busy.value = false }
}
onMounted(reload)
</script>
<template>
  <div class="row"><h1>{{ finals ? '已定稿' : '待裁定' }}</h1><button class="btn" @click="reload" :disabled="busy">刷新</button></div>
  <p v-if="error" role="alert">{{ error }}</p>
  <section class="box" style="margin-top:16px">
    <div class="box-head">篇目 · {{ items.length }}</div>
    <p v-if="!items.length" class="resource-empty">{{ busy ? '正在读取…' : '暂无篇目。' }}</p>
    <div v-for="m in items" :key="m.taskItemId" class="resource-line">
      <div><strong>{{ m.documentTitle || m.title }}</strong>
        <p class="muted">{{ finals ? localTime(m.finalizedAt) : m.name + ' · 正式提交 ' + m.submitted + ' / ' + m.assigned }}</p>
      </div>
      <small></small>
      <RouterLink class="btn" :to="{query:{...$route.query,work: finals ? m.finalId : m.taskItemId,phase:m.stage === 'ANNOTATING' ? 'CUT' : undefined}}">
        {{ finals ? '查看定稿' : m.stage === 'ANNOTATING' ? '分步复核' : '比对裁定' }}
      </RouterLink>
    </div>
  </section>
</template>
