<script setup>
import { ref, computed, onMounted, onUnmounted } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate } from 'vue-router'
import { request, retryableWrite } from '../api/request.js'
import { annotationDoc, localTime, phases } from '../api/formal.js'
import { workspace } from '../api/workspace.js'
import { adopt, reconcileSources, phaseDecision } from './review.js'
import Candidates from './Candidates.vue'
import Editor from '../workbench/Editor.vue'
import '../workbench/workbench.css'

const { scope, id, finals, staged } = defineProps({ scope:String,id:String,finals:Boolean,staged:Boolean })
const emit = defineEmits(['expired'])
const api = workspace(scope,'review',id)
const write = retryableWrite()
const item = scope + '/task-items/' + encodeURIComponent(id)
const phase = ref('CUT')
const data = ref(null)
const doc = ref(null)
const candidates = ref([])
const history = ref([])
const differences = ref([])
const selected = ref('')
const disputes = computed(() => doc.value?.disputes || [])
const entry = ref('')
const kind = ref('GENERAL')
const opinion = ref('')
const participant = ref('')
const resolution = ref({})
const note = ref('')
const error = ref('')
const issues = ref([])
const busy = ref(false)
const dirty = ref(false)
const editor = ref(null)
const key = ref(0)
const actions = computed(() => doc.value?.allowedActions || [])
const editable = computed(() => !busy.value && (staged || actions.value.includes('SAVE')))
const blocked = computed(() => busy.value || !!editor.value?.editingId)
const changedSource = computed(() => doc.value?.draftSourceSetRev != null && doc.value.draftSourceSetRev !== doc.value.sourceSetRev)

function leave() {
  return !busy.value && ((!dirty.value && !editor.value?.editingId) || confirm('当前裁定稿尚未保存，确认放弃修改？'))
}
function prevent(e) { if (dirty.value || busy.value) e.preventDefault() }
onBeforeRouteLeave(leave)
onBeforeRouteUpdate(leave)
onMounted(() => { window.addEventListener('beforeunload',prevent); run(load) })
onUnmounted(() => window.removeEventListener('beforeunload',prevent))

async function run(fn) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  issues.value = []
  try { await fn() }
  catch(e) {
    if (e.status === 401 && !dirty.value) emit('expired')
    else {
      error.value = e.message
      issues.value = e.issues || []
    }
  } finally { busy.value = false }
}

async function load() {
  if (finals) {
    doc.value = annotationDoc(await api.withGuide(await request(scope + '/finals/' + encodeURIComponent(id))))
  } else if (staged) {
    const path = item + '/phase-review'
    const query = '?phase=' + phase.value
    const [view, rounds] = await Promise.all([request(path + query),request(path + '/history' + query)])
    data.value = view
    history.value = rounds
    candidates.value = view.round.status === 'OPEN' ? view.candidates : []
    doc.value = null
  } else {
    const view = await api.read()
    if (!view.finalRecord) {
      const [set, drafts] = await Promise.all([request(item + '/candidates'),request(scope + '/workspaces/review/' + encodeURIComponent(id) + '/history')])
      if (view.sourceSetRev !== set.sourceSetRev) throw Error('候选稿有变动，请刷新比对。')
      candidates.value = set.candidates
      differences.value = set.differenceReport.differences
      history.value = drafts
    } else {
      candidates.value = differences.value = history.value = []
    }
    doc.value = annotationDoc(view)
    resolution.value = Object.fromEntries(disputes.value.map(d => [d.id,{}]))
  }
  selected.value = note.value = entry.value = opinion.value = ''
  api.resetDraft()
  dirty.value = false
  key.value++
}
function refresh(next) {
  if (!leave()) return
  if (next && phase.value !== next) {
    phase.value = next
    candidates.value = history.value = []
    doc.value = data.value = null
    dirty.value = false
  }
  run(load)
}
function accept(submission, entryId) {
  run(async () => {
    if (staged) {
      if (dirty.value && !confirm('替换当前统一稿？')) return
      const snapshot = JSON.parse(JSON.stringify(submission.snapshot))
      snapshot.scopeId = id
      doc.value = annotationDoc(await api.withGuide({ document:data.value.document, snapshot, phase:phase.value }))
    } else {
      Object.assign(doc.value, adopt(doc.value,submission,entryId))
    }
    dirty.value = true
    key.value++
  })
}
function decide(decision) {
  run(async () => {
    const input = phaseDecision(data.value,doc.value?.snapshot,decision,note.value)
    await write(item + '/phase-review/decisions','POST',input)
    dirty.value = false
    await load()
  })
}
function save() {
  run(async () => {
    const draft = doc.value
    const sources = reconcileSources(draft.snapshot,draft.sources,candidates.value,note.value)
    draft.draftRev = await api.save({ ...draft, sources }, rev => { draft.draftRev = rev })
    draft.sources = sources
    dirty.value = false
    await load()
  })
}
function finalize() {
  if (!confirm('确认冻结当前裁定稿？定稿后只能查看。')) return
  run(async () => {
    await api.submit(doc.value)
    await load()
  })
}
function dispute(d) {
  run(async () => {
    const path = item + '/disputes' + (d ? '/' + encodeURIComponent(d.id) + '/resolution' : '')
    const body = d ? resolution.value[d.id] : { entryRef:entry.value, kind:kind.value,
      opinions:[{ participantRef:participant.value, text:opinion.value }] }
    await write(path,'POST',{ ...body, sourceSetRev:doc.value.sourceSetRev })
    await load()
  })
}
</script>

<template>
  <main class="workbench review">
    <div class="row wb-top">
      <RouterLink class="link" :to="{query:{org:$route.query.org,page:$route.query.page}}">返回列表</RouterLink>
      <h1>{{ finals ? doc?.summary?.title : staged ? '分步复核' : '比对裁定' }}</h1>
      <button v-if="staged" v-for="p in ['CUT','ELEMENT']" :key="p" class="btn" :disabled="busy || p===phase" @click="refresh(p)">{{ phases[p] }}</button>
      <button class="btn" :disabled="busy" @click="refresh()">刷新</button>
    </div>
    <p role="alert" v-if="error">{{ error }}
      <button v-for="(i,k) in issues" :key="k" class="link" @click="editor?.locate(i.id)">{{ i.path }} {{ i.reason }}</button>
    </p>
    <template v-if="staged && data">
      <p>第 {{ data.round.roundNo }} 轮 · 已交 {{ data.submittedCount }} / {{ data.round.participants.length }}
        <span v-if="data.metric"> · {{ phase === 'CUT' ? '颗粒度差异' : '要素一致率' }} {{ data.metric.percent }}%</span>
        <span v-if="data.round.status === 'PASSED'"> · 复核通过</span>
      </p>
      <details><summary>复核记录</summary>
        <p v-for="r in history" :key="r.roundId">第 {{ r.roundNo }} 轮 · {{ r.status === 'PASSED' ? '通过' : r.status === 'RETURNED' ? '退回' : r.current ? '收稿中' : '已失效' }} {{ r.reason }}</p>
      </details>
    </template>
    <div v-if="differences.length" class="row">
      <label>差异定位
        <select v-model="selected" @change="entry = selected">
          <option value="">全部差异</option>
          <option v-for="d in differences" :key="d.id" :value="d.id">{{ d.description }}</option>
        </select>
      </label>
    </div>
    <fieldset v-if="candidates.length" :disabled="blocked">
      <Candidates :candidates="candidates" :staged="staged" :text="staged ? data.document.text : doc.text"
        :highlight="differences.find(d => d.id===selected)?.entries" @adopt="accept" />
    </fieldset>
    <div v-if="staged && candidates.length" class="row review-actions">
      <input v-model="note" placeholder="复核意见，退回时必填">
      <button class="btn" :disabled="blocked" @click="decide('RETURN')">退回修改</button>
      <button class="btn primary" :disabled="blocked || !doc" @click="decide('PASS')">确认统一稿</button>
    </div>
    <template v-if="doc">
      <p v-if="changedSource" class="phase-note">候选版本已变更，重新核对来源后保存裁定稿。</p>
      <div v-if="actions.includes('SAVE')" class="row review-actions">
        <strong>裁定稿 · r{{ doc.draftRev }} {{ dirty ? '未保存' : '' }}</strong>
        <input v-model="note" placeholder="手工新增、重标或来源变更的理由">
        <button class="btn" :disabled="blocked || (!dirty && !changedSource)" @click="save">保存裁定稿</button>
        <button class="btn primary" v-if="actions.includes('FINALIZE')" :disabled="blocked || dirty" @click="finalize">确认定稿</button>
      </div>
      <p v-if="doc.finalRecord || finals">已定稿 · {{ localTime((doc.finalRecord || doc.summary).finalizedAt) }}</p>
      <Editor ref="editor" :key="key" :doc="doc" :editable="editable" @change="dirty=true" />
      <details v-if="!staged && history.length"><summary>裁定历史 · {{ history.length }}</summary>
        <details v-for="h in history" :key="h.rev"><summary>r{{ h.rev }} · {{ localTime(h.updatedAt) }} · {{ h.updatedBy }}</summary>
          <Editor :doc="{...doc,snapshot:h.snapshot}" :editable="false" />
          <p v-for="(s,i) in h.sources" :key="i">{{ s.targetId }} · {{ s.decision }} · {{ s.sourceSubmissionId }} {{ s.reason }}</p>
        </details>
      </details>
      <fieldset v-if="disputes.length || actions.includes('DISPUTE')" :disabled="blocked || dirty">
        <h2>争议记录</h2>
        <form v-if="actions.includes('DISPUTE')" class="row" @submit.prevent="dispute()">
          <select v-model="entry" required>
            <option value="">选择差异或稿件条目</option>
            <option v-for="d in differences" :key="d.id" :value="d.id">{{ d.description }}</option>
            <optgroup v-for="c in candidates" :key="c.userId" :label="c.userId">
              <option v-for="e in c.submission.snapshot.elements" :key="e.id" :value="c.submission.id+':'+e.id">{{ doc.text.slice(e.start,e.end) }}</option>
              <option v-for="r in c.submission.snapshot.relations" :key="r.relationId" :value="c.submission.id+':'+r.relationId">{{ r.kind }} · {{ r.relationId }}</option>
            </optgroup>
          </select>
          <select v-model="kind"><option value="GENERAL">一般争议</option><option value="CORE">核心争议</option></select>
          <input required v-model.trim="participant" placeholder="参与人"><input required v-model.trim="opinion" placeholder="争议意见">
          <button class="btn">记录争议</button>
        </form>
        <section v-for="d in disputes" :key="d.id">
          <p v-for="(o,i) in d.opinions" :key="i">{{ o.participantRef }} · {{ o.text }}</p>
          <p v-if="d.resolution">已解决 · {{ d.resolution.decision }} · {{ d.resolution.reason }}</p>
          <form v-else-if="actions.includes('RESOLVE_DISPUTE')" class="row" @submit.prevent="dispute(d)">
            <input required v-model.trim="resolution[d.id].decision" placeholder="处理结论">
            <input v-if="d.kind === 'CORE'" required v-model.trim="resolution[d.id].expertRef" placeholder="专家或项目负责人">
            <input required v-model.trim="resolution[d.id].reason" placeholder="处理理由"><button class="btn">解决争议</button>
          </form>
        </section>
      </fieldset>
    </template>
  </main>
</template>

<style scoped>
.review > * + *, details, fieldset > * + * { margin-top:12px; }
fieldset { padding:0; margin-inline:0; border:0; min-width:0; }
.row { flex-wrap:wrap; }
select { max-width:min(420px,85vw); }
summary { cursor:pointer; color:var(--blue); }
.review-actions input { flex:1; }
</style>
