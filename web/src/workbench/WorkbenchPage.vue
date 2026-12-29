<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate } from 'vue-router'
import { ArrowLeft, Save } from '@lucide/vue'
import { phases, receiptText } from '../api/formal.js'
import { workspace } from '../api/workspace.js'
import { describeIssue } from './issues.js'
import Editor from './Editor.vue'
import './workbench.css'

const { scope, work, id, documentTitle } = defineProps({ scope: String, work: Object, id: String, documentTitle: String })
const emit = defineEmits(['expired', 'submitted'])
const api = workspace(scope, work.kind, id)
const doc = ref(null)
const dirty = ref(false)
const busy = ref(false)
const sending = ref(false)
const error = ref('')
const editor = ref()
const importer = ref()
const imported = ref(null)
const issues = ref([])
const conflict = ref(false)
const incoming = ref(null)
const compared = ref()
const receipt = ref('')
const evaluation = ref(null)
const version = ref(0)
let serial = 0
let timer
const personal = work.kind === 'annotation'
const phaseReview = computed(() => personal && doc.value.phase !== 'RELATION')
const action = computed(() => phaseReview.value ? '送审' + phases[doc.value.phase] + '稿' : work.action)
const writable = computed(() => !receipt.value && doc.value.allowedActions.includes(personal ? 'SAVE' : 'saveDraft'))
const canSubmit = computed(() => writable.value && doc.value.allowedActions.includes(
  personal ? (phaseReview.value ? 'SUBMIT_PHASE' : 'SUBMIT') : 'submit'))
let savedInPhase = false
function load(data) {
  api.resetDraft()
  issues.value = []
  doc.value = data
  savedInPhase = false
  receipt.value = personal && data.submission ? receiptText(data.submission) : ''
  version.value++
  dirty.value = conflict.value = false
  error.value = ''
}
function failed(e) {
  if (e.issues?.length && doc.value) issues.value = e.issues.map(issue => describeIssue(doc.value.snapshot, issue))
  if (e.status === 401 && !dirty.value) return emit('expired')
  if (e.status === 409 && ['DRAFT_CHANGED', 'SOURCE_CHANGED', 'VERSION_CONFLICT'].includes(e.code)) conflict.value = true
  error.value = e.status === 401 ? '登录已失效。请在新标签页登录后重试保存。'
    : e instanceof TypeError ? '请求失败，请检查服务后重试。' : e.message
}
async function read(compare) {
  busy.value = true
  try {
    const data = await api.read()
    if (compare) {
      incoming.value = data
      compared.value.showModal()
    } else load(data)
  } catch (e) { failed(e) }
  finally { busy.value = false }
}
function changed() {
  issues.value = []
  serial++
  dirty.value = true
  clearTimeout(timer)
  timer = setTimeout(save, 800)
}
async function save(force = false) {
  if (busy.value || conflict.value || (!dirty.value && !force) || !writable.value) return false
  clearTimeout(timer)
  busy.value = true
  error.value = ''
  const sent = serial
  try {
    doc.value.draftRev = await api.save(doc.value, rev => { doc.value.draftRev = rev })
    savedInPhase = true
    dirty.value = serial !== sent
    if (dirty.value) timer = setTimeout(save, 300)
    return !dirty.value
  } catch (e) {
    if (serial === sent || e.status !== 422) failed(e)
    if (serial !== sent && !conflict.value) timer = setTimeout(save, 300)
  } finally { busy.value = false }
}
async function importDraft(event) {
  const file = event.target.files[0]
  event.target.value = ''
  if (!file || busy.value || dirty.value || !writable.value || sending.value) return
  if (!confirm('导入会替换当前阶段草稿，确认导入？')) return
  sending.value = true
  try {
    const result = await api.importDraft(doc.value, file)
    imported.value = result.importReport
    await read(false)
  } catch (e) { failed(e) }
  finally { sending.value = false }
}
async function submit() {
  if (busy.value || conflict.value || !canSubmit.value || sending.value) return
  if (!window.confirm(phaseReview.value ? '确认' + action.value + '？送审后等待复核。' : '确认' + action.value + '？将提交当前版本。')) return
  sending.value = true
  try {
    // 退回或切换阶段后，旧修订号仍在，须先按新 phaseContext 保存一次。
    if ((dirty.value || (personal && !savedInPhase)) && !await save(true)) return
    issues.value = []
    const result = await api.submit(doc.value)
    evaluation.value = result.evaluation
    receipt.value = personal ? receiptText(result) : result.attemptNo ? '已提交第 ' + result.attemptNo + ' 版' : work.action + '成功'
    error.value = ''
    emit('submitted')
  } catch (e) { failed(e) }
  finally { sending.value = false }
}
function leave() {
  if (sending.value || (busy.value && dirty.value)) return false
  return (!dirty.value && !editor.value?.editingId) || window.confirm('当前修改尚未保存，确定放弃修改并离开？')
}
function preventClose(e) {
  if (dirty.value || sending.value || editor.value?.editingId) e.preventDefault()
}
onBeforeRouteLeave(leave)
onBeforeRouteUpdate(leave)
onMounted(() => {
  window.addEventListener('beforeunload', preventClose)
  read(false)
})
onUnmounted(() => {
  clearTimeout(timer)
  window.removeEventListener('beforeunload', preventClose)
})
</script>

<template>
  <main class="workbench">
    <div class="row wb-top">
      <RouterLink class="link" :to="{ query: { org: $route.query.org, page: $route.query.page } }"><ArrowLeft />返回列表</RouterLink>
      <template v-if="doc">
        <h1>{{ documentTitle || doc.title }}</h1>
        <span v-if="work.kind === 'retry'" class="phase">补练 · 不计入排名</span>
        <span v-if="personal" class="phase">{{ phases[doc.phase] }}阶段</span>
        <small class="muted">{{ receipt || (conflict ? '版本冲突' : busy ? '保存中…' : dirty ? '未保存' : writable ? '已保存' : '只读') }} · r{{ doc.draftRev }}</small>
        <template v-if="personal && writable">
          <input type="file" ref="importer" hidden accept=".json" @change="importDraft">
          <button class="btn" :disabled="busy || dirty || conflict || sending || !!editor?.editingId" @click="importer.click()">导入 JSON</button>
        </template>
        <button v-if="writable" class="btn" :disabled="!dirty || busy || conflict || sending" @click="save()"><Save />保存草稿</button>
        <button v-if="canSubmit" class="btn primary" :disabled="busy || conflict || sending || !!editor?.editingId" @click="submit">{{ action }}</button>
        <button v-if="personal && !writable" class="btn" :disabled="busy" @click="read(false)">刷新进度</button>
      </template>
    </div>
    <section v-if="evaluation" class="phase-note" role="status">
      <strong>补练相似率 {{ evaluation.similarity }}%</strong>
      <p v-for="tip in evaluation.feedback" :key="tip">{{ tip }}</p>
    </section>
    <p v-if="imported" role="status">已导入 {{ imported.elementCount }} 个要素、{{ imported.importedRelationCount }} 条关系。</p>
    <p v-if="doc?.returnReason && !receipt" class="phase-note">退回原因 · {{ doc.returnReason }}</p>
    <div v-if="error" role="alert">{{ error }}
      <button v-if="conflict" class="link" :disabled="busy" @click="read(true)">查看新稿</button>
      <button v-else-if="!doc" class="link" @click="read(false)">重试</button>
      <ul v-if="issues.length" class="issue-list">
        <li v-for="(issue, index) in issues" :key="index">
          <button v-if="issue.target" class="link" @click="editor.locate(issue.target)">{{ issue.text }}</button>
          <span v-else>{{ issue.text }}</span>
        </li>
      </ul>
    </div>
    <Editor v-if="doc" ref="editor" :key="version" :doc="doc" :editable="writable && !sending" @change="changed" />
    <p v-else-if="busy">正在加载文书…</p>
    <dialog ref="compared" class="box compare">
      <template v-if="incoming">
        <h2>对比草稿</h2>
        <div class="versions">
          <section v-for="(item,i) in [doc,incoming]" :key="i">
            <strong>{{ i ? '服务器' : '本地' }} · r{{ item.draftRev }}</strong>
            <pre>{{ JSON.stringify(item.snapshot, null, 2) }}</pre>
          </section>
        </div>
        <div class="row">
          <button class="btn" @click="compared.close()">保留本地修改</button>
          <button class="btn danger" @click="load(incoming); compared.close()">放弃本地修改并载入新稿</button>
        </div>
      </template>
    </dialog>
  </main>
</template>
