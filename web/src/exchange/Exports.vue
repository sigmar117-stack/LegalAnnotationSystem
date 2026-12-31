<script setup>
import { ref,onMounted } from 'vue'
import { request } from '../api/request.js'
import { formalList,localTime,annotationDoc } from '../api/formal.js'
import { newId } from '../id.js'
import { assemble } from './archive.js'
import { render } from './render.js'
import Editor from '../workbench/Editor.vue'
import '../workbench/workbench.css'

const {scope} = defineProps({scope:String})
const emit = defineEmits(['expired'])
const finals = ref([])
const chosen = ref([])
const formats = ref(['JSON'])
const records = ref([])
const error = ref('')
const busy = ref(false)
const viewing = ref()
const labels = { PENDING:'待生成', GENERATING:'生成中', COMPLETED:'可下载', FAILED:'失败', CANCELLED:'已取消' }
let last
async function run(action) {
  busy.value = true
  error.value = ''
  try { await action() }
  catch(e) {
    if (e.status === 401) emit('expired')
    else error.value = e.message
  } finally { busy.value = false }
}
async function load() {
  const [items, exports] = await Promise.all([formalList(scope,'finals'),formalList(scope,'exports')])
  finals.value = items
  records.value = exports
}
function view(id) {
  run(async () => { viewing.value = annotationDoc(await request(scope + '/finals/' + encodeURIComponent(id))) })
}
function create() {
  run(async () => {
    const input = { finalIds:chosen.value, formats:formats.value }
    const key = JSON.stringify(input)
    if (key !== last?.key) last = { key, requestId:newId() }
    const record = await request(scope + '/exports','POST',{ ...input, requestId:last.requestId })
    if (record.status !== 'FAILED') {
      last = null
      chosen.value = []
    }
    await load()
  })
}
function cancel(id) {
  run(async () => {
    await request(scope + '/exports/' + encodeURIComponent(id) + '/cancel','POST')
    last = null
    await load()
  })
}
function download(record) {
  run(async () => {
    const r = await fetch('/api/' + scope + '/exports/' + encodeURIComponent(record.exportId) + '/file')
    if (r.status === 401) return emit('expired')
    if (!r.ok || !r.headers.get('Content-Type')?.includes('application/zip')) throw Error('未能下载归档，请刷新记录。')
    const bytes = await assemble(new Uint8Array(await r.arrayBuffer()),record,render)
    const a = document.createElement('a')
    a.href = URL.createObjectURL(new Blob([bytes],{ type:'application/zip' }))
    a.download = '定稿-' + record.exportId + '.zip'
    a.click()
    setTimeout(() => URL.revokeObjectURL(a.href),1000)
  })
}
onMounted(() => run(load))
</script>

<template>
  <fieldset :disabled="busy">
    <div class="row"><h1>结果输出</h1><button class="btn" @click="run(load)">刷新</button></div>
    <p v-if="error" role="alert">{{ error }}</p>
    <section class="box">
      <div class="box-head">选择定稿</div>
      <p class="resource-empty" v-if="!finals.length">暂无定稿。</p>
      <div class="resource-line" v-for="f in finals" :key="f.finalId">
        <input type="checkbox" :disabled="!f.exportable" v-model="chosen" :value="f.finalId" :aria-label="f.title">
        <button class="link" @click="view(f.finalId)">{{ f.title }}</button>
        <small>{{ f.exportable ? localTime(f.finalizedAt) : '待全任务定稿' }}</small>
      </div>
      <div class="resource-line">
        <label v-for="f in ['JSON','CSV','XLSX','SVG','PNG','JPG']" :key="f">
          <input type="checkbox" v-model="formats" :value="f"> {{ f }}
        </label>
        <button class="btn primary" @click="create" :disabled="!chosen.length || !formats.length">生成归档</button>
      </div>
    </section>
    <template v-if="viewing">
      <div class="row"><strong>{{ viewing.summary.title }}</strong><button class="link" @click="viewing = null">关闭预览</button></div>
      <Editor :key="viewing.summary.finalId" :doc="viewing" :editable="false" />
    </template>
    <section class="box">
      <div class="box-head">导出记录</div>
      <p class="resource-empty" v-if="!records.length">暂无导出记录。</p>
      <div class="resource-line" v-for="r in records" :key="r.exportId">
        <div>{{ r.finalIds.length }} 篇 · {{ r.formats.join(' / ') }}
          <p class="muted">{{ localTime(r.createdAt) }} · {{ r.exportId }}</p>
          <p v-if="r.failureReason">{{ r.failureReason }}</p>
        </div>
        <small>{{ labels[r.status] }}</small>
        <button v-if="r.status==='COMPLETED'" class="btn" @click="download(r)">下载 ZIP</button>
        <button v-if="['PENDING','FAILED'].includes(r.status)" class="link" @click="cancel(r.exportId)">取消</button>
      </div>
    </section>
  </fieldset>
</template>
<style scoped>
fieldset { border:0; padding:0; margin:0; display:grid; gap:16px; min-width:0; }
.resource-line { flex-wrap:wrap; }
.panes { grid-template-columns:repeat(auto-fit,minmax(min(300px,100%),1fr)); }
</style>
