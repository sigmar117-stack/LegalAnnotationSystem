<script setup>
import { ref } from 'vue'
import { request } from '../api/request.js'

const { scope, item } = defineProps({ scope: String, item: Object })
const emit = defineEmits(['close', 'done', 'expired'])
const text = ref('')
const file = ref(null)
const preview = ref(null)
const title = ref('')
const error = ref('')
const busy = ref(false)
const source = ref()
const kind = ref('判决书')
const caseNumber = ref('')
const court = ref('')
async function run(action) {
  busy.value = true
  error.value = ''
  try { await action() }
  catch (e) {
    if (e.status === 401) emit('expired')
    else error.value = e.message
  } finally { busy.value = false }
}
function read() {
  run(async () => {
    let body
    if (file.value) {
      if (file.value.size > 50 * 1024 * 1024) throw Error('单个文件不能超过 50 MB。')
      body = new FormData()
      body.append('file', file.value)
    } else body = { text: text.value }
    preview.value = await request(scope + '/previews', 'POST', body)
    title.value = preview.value.title || file.value?.name || ''
    caseNumber.value = preview.value.meta?.caseNumber || ''
    court.value = preview.value.meta?.court || ''
  })
}
function adjust() {
  const sel = window.getSelection()
  if (!sel.rangeCount || sel.isCollapsed) return
  const range = sel.getRangeAt(0)
  if (!source.value.contains(range.commonAncestorContainer)) return
  const before = range.cloneRange()
  before.selectNodeContents(source.value)
  before.setEnd(range.startContainer, range.startOffset)
  const start = before.toString().length
  preview.value.reasonStart = start
  preview.value.reasonEnd = start + range.toString().length
  sel.removeAllRanges()
}
function save() {
  run(async () => {
    const { previewId, reasonStart, reasonEnd, text } = preview.value
    if (!Number.isInteger(reasonStart) || !Number.isInteger(reasonEnd) || reasonStart < 0 ||
      reasonEnd > text.length || reasonEnd <= reasonStart || !text.slice(reasonStart, reasonEnd).trim())
      throw Error('请在正文中重新划选裁判理由。')
    if (!title.value) throw Error('请填写文书标题。')
    await request(scope + '/documents', 'POST', {
      previewId, title: title.value, kind: kind.value, reasonStart, reasonEnd,
      meta: { ...preview.value.meta, caseNumber: caseNumber.value, court: court.value },
    })
    emit('done')
  })
}
if (item) run(async () => {
  preview.value = await request(scope + '/documents/' + encodeURIComponent(item.documentId))
})
</script>

<template>
  <div class="box org-form">
    <div class="box-head row"><strong>{{ item ? item.title : '导入文书' }}</strong>
      <button class="link" :disabled="busy" @click="$emit('close')">关闭</button>
    </div>
    <fieldset :disabled="busy">
      <template v-if="!preview && !item">
        <label>上传文件（TXT、DOCX、PDF）
          <input type="file" accept=".txt,.docx,.pdf" @change="file = $event.target.files[0]">
        </label>
        <label>或粘贴全文<textarea v-model="text" rows="6" :disabled="!!file" /></label>
        <button class="btn primary" :disabled="!file && !text.trim()" @click="read">预览正文</button>
      </template>
      <template v-if="preview">
        <div v-if="!item" class="fields">
          <label>文书标题<input v-model.trim="title" /></label>
          <label>文书类型<select v-model="kind"><option>判决书</option><option>案例</option></select></label>
          <label>案号<input v-model.trim="caseNumber" /></label>
          <label>法院<input v-model.trim="court" /></label>
        </div>
        <p class="muted">高亮部分为裁判理由。{{ item ? '' : '重新划选正文可调整范围。' }}</p>
        <article ref="source" class="review-text" @pointerup="!item && adjust()">{{ preview.text.slice(0, preview.reasonStart) }}<mark>{{ preview.text.slice(preview.reasonStart, preview.reasonEnd) }}</mark>{{ preview.text.slice(preview.reasonEnd) }}</article>
        <div v-if="!item" class="row">
          <button class="btn" @click="preview = null; file = null">重新选择原文</button>
          <button class="btn primary" @click="save">确认入库</button>
        </div>
      </template>
      <p v-if="error" role="alert">{{ error }}</p>
      <p v-if="busy" class="muted">正在处理文书…</p>
    </fieldset>
  </div>
</template>
