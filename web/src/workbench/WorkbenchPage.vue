<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate } from 'vue-router'
import { ArrowLeft, Save } from '@lucide/vue'
import { workspace } from '../api/workspace.js'
import Editor from './Editor.vue'
import './workbench.css'

const { scope, work, id } = defineProps({ scope: String, work: Object, id: String })
const emit = defineEmits(['expired', 'submitted'])
const api = workspace(scope, work.kind, id)
const doc = ref(null)
const dirty = ref(false)
const busy = ref(false)
const sending = ref(false)
const error = ref('')
const conflict = ref(false)
const incoming = ref(null)
const compared = ref()
const receipt = ref('')
const version = ref(0)
let serial = 0
let timer
const writable = computed(() => !receipt.value && doc.value.allowedActions.includes('saveDraft'))
const canSubmit = computed(() => !receipt.value && doc.value.allowedActions.includes('submit'))
function load(data) {
  doc.value = data
  version.value++
  dirty.value = conflict.value = false
  error.value = ''
}
function failed(e) {
  if (e.status === 401 && !dirty.value) return emit('expired')
  if (e.status === 409) conflict.value = true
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
  serial++
  dirty.value = true
  clearTimeout(timer)
  timer = setTimeout(save, 800)
}
async function save() {
  if (busy.value || conflict.value || !dirty.value || !writable.value) return
  clearTimeout(timer)
  busy.value = true
  error.value = ''
  const sent = serial
  try {
    doc.value.draftRev = await api.save(doc.value)
    dirty.value = serial !== sent
    if (dirty.value) timer = setTimeout(save, 300)
  } catch (e) { failed(e) }
  finally { busy.value = false }
}
async function submit() {
  if (busy.value || conflict.value || !canSubmit.value || sending.value) return
  if (!window.confirm('确认' + work.action + '？将提交当前版本。')) return
  sending.value = true
  try {
    await save()
    if (dirty.value || conflict.value) return
    const result = await api.submit(doc.value)
    receipt.value = result.attemptNo ? '已提交第 ' + result.attemptNo + ' 版' : work.action + '成功'
    error.value = ''
    emit('submitted')
  } catch (e) { failed(e) }
  finally { sending.value = false }
}
function leave() {
  if (sending.value || (busy.value && dirty.value)) return false
  return !dirty.value || window.confirm('当前修改尚未保存，确定放弃修改并离开？')
}
function preventClose(e) {
  if (dirty.value || sending.value) e.preventDefault()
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
        <h1>{{ doc.title }}</h1>
        <small class="muted">{{ receipt || (conflict ? '版本冲突' : busy ? '保存中…' : dirty ? '未保存' : writable ? '已保存' : '只读') }} · r{{ doc.draftRev }}</small>
        <button v-if="writable" class="btn" :disabled="!dirty || busy || conflict || sending" @click="save"><Save />保存草稿</button>
        <button v-if="canSubmit" class="btn primary" :disabled="busy || conflict || sending" @click="submit">{{ work.action }}</button>
      </template>
    </div>
    <p v-if="error" role="alert">{{ error }}
      <button v-if="conflict" class="link" :disabled="busy" @click="read(true)">查看新稿</button>
      <button v-else-if="!doc" class="link" @click="read(false)">重试</button>
    </p>
    <Editor v-if="doc" :key="version" :doc="doc" :editable="writable && !sending" @change="changed" />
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
