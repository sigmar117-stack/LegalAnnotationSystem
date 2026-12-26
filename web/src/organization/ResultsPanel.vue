<script setup>
import { onMounted, ref } from 'vue'
import { request } from '../api/request.js'
import Editor from '../workbench/Editor.vue'
import '../workbench/workbench.css'

const { scope, item, teacher } = defineProps({ scope: String, item: Object, teacher: Boolean })
const emit = defineEmits(['close', 'expired'])
const data = ref()
const message = ref('')
const tab = ref('answer')

onMounted(async () => {
  const path = teacher ? 'exercises/' + encodeURIComponent(item.exerciseId) + '/statistics'
    : 'exercise-items/' + encodeURIComponent(item.exerciseItemId) + '/feedback'
  try { data.value = await request(scope + '/' + path) }
  catch (e) {
    if (e.status === 401) emit('expired')
    else message.value = e.message
  }
})
</script>

<template>
  <section class="box org-form">
    <div class="box-head row"><strong>{{ teacher ? item.name : item.title }}</strong>
      <button class="link" @click="$emit('close')">关闭</button>
    </div>
    <p v-if="message" class="wb-hint" role="alert">{{ message }}</p>
    <template v-else-if="data">
      <div v-if="teacher" class="wb-hint">
        <p>已完成 {{ data.completedCount }} / {{ data.totalCount }}　平均相似率 {{ data.average == null ? '暂无' : data.average + '%' }}</p>
        <p>已完成　{{ data.completed.map(u => u.name).join('、') || '无' }}</p>
        <p>未完成　{{ data.incomplete.map(u => u.name).join('、') || '无' }}</p>
        <div v-for="u in data.ranking" :key="u.accountId" class="resource-line">
          <strong>{{ u.rank }}　{{ u.name }}</strong><small>{{ u.similarity == null ? '待评分' : u.similarity + '%' }}</small>
        </div>
      </div>
      <p v-else-if="!data.submitted" class="wb-hint">未提交</p>
      <p v-else-if="!data.published" class="wb-hint">已提交，等待公布答案。</p>
      <div v-else class="wb-hint">
        <div class="row">
          <strong>{{ data.similarity == null ? '待评分' : '相似率 ' + data.similarity + '%' }}</strong>
          <select v-model="tab" aria-label="切换作答">
            <option value="answer">标准答案</option><option value="submission">我的作答</option>
            <option v-if="data.retry" value="retry">最近补练</option>
          </select>
          <RouterLink class="btn" :to="{ query: { ...$route.query, work: item.exerciseItemId } }">独立补练</RouterLink>
        </div>
        <p v-if="data.retry">第 {{ data.retry.attemptNo }} 次补练 · 相似率 {{ data.retry.evaluation.similarity }}%　正式成绩保持不变</p>
        <p v-for="tip in (tab === 'retry' ? data.retry.evaluation.feedback : data.feedback)" :key="tip">{{ tip }}</p>
        <Editor :key="tab" :doc="tab === 'retry' ? data.retry.submission : data[tab]" :editable="false" />
      </div>
    </template>
  </section>
</template>
