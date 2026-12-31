<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { affected, label, propositionRoles, removeElement, setElement, suggest, types as defaultTypes } from './model.js'
import { addRelation, expand, kinds, print } from './relations.js'
import SourceText from './SourceText.vue'
import ArgumentGraph from './ArgumentGraph.vue'

const { doc, editable } = defineProps({ doc: Object, editable: Boolean })
const emit = defineEmits(['change'])
const snapshot = doc.snapshot
const cutting = doc.phase === 'CUT'
const typing = doc.phase === 'ELEMENT'
const canCut = computed(() => editable && (!doc.phase || cutting))
const canType = computed(() => editable && (!doc.phase || typing))
const canLink = computed(() => editable && (!doc.phase || doc.phase === 'RELATION'))
const selected = ref('')
const range = ref(null)
const types = doc.guide ? Object.fromEntries(doc.guide.elements.map(e => [e.code, e.name])) : defaultTypes
const initialType = Object.keys(types)[0]
const type = ref(initialType)
const message = ref('')
const expression = ref('')
const editingId = ref('')
const field = ref()
const tools = ref()
const activeIds = computed(() => {
  const ids = new Set()
  function visit(id) {
    if (ids.has(id)) return
    ids.add(id)
    snapshot.relations.find(r => r.relationId === id)?.args.forEach(a => visit(a.id))
  }
  if (selected.value) visit(selected.value)
  return ids
})
const kind = ref('S')
const removing = ref(false)
const replacement = ref('')
const cuts = ref(false)
const merging = ref(false)
const marked = computed(() => snapshot.elements.find(e => e.id === selected.value))
const next = computed(() => snapshot.elements[snapshot.elements.indexOf(marked.value) + 1])
const roles = computed(() => propositionRoles(snapshot))
const relations = computed(() => expand(snapshot))
const affectedIds = computed(() => {
  const element = merging.value ? next.value : marked.value
  return affected(snapshot.relations, element?.id || selected.value, element ? 'proposition' : 'relation').map(r => r.relationId)
})
const suggestions = computed(() => suggest(doc.text, doc.reasonStart, doc.reasonEnd)
  .filter(r => !snapshot.elements.some(e => e.start < r.end && r.start < e.end)))
const shortcuts = Object.keys(types).slice(0, 6)
const list = ref()
function cancelEdit() {
  editingId.value = expression.value = message.value = ''
}
function revise(relation) {
  editingId.value = relation.id
  expression.value = print(relation.tree)
  nextTick(() => field.value.focus())
}
function locate(id) {
  choose(id)
  const relation = relations.value.find(r => r.id === id)
  if (relation && canLink.value) revise(relation)
}
defineExpose({ locate, editingId })
function choose(id) {
  if (editingId.value) cancelEdit()
  selected.value = id
  range.value = null
  message.value = replacement.value = ''
  removing.value = merging.value = cuts.value = false
  if (marked.value) type.value = label(marked.value) || initialType
  window.getSelection().removeAllRanges()
}
function selectRange(r) {
  if (editingId.value) cancelEdit()
  if (r.start < doc.reasonStart || r.end > doc.reasonEnd) {
    message.value = '请只在裁判理由范围内标注。'
    return
  }
  selected.value = ''
  removing.value = merging.value = cuts.value = false
  message.value = ''
  range.value = { ...r }
}
function edit(action) {
  if (!editable) return
  message.value = ''
  try {
    const id = action()
    choose(id || '')
    emit('change')
  } catch (error) {
    message.value = error.message
  }
}
function apply(tag) {
  edit(() => {
    const r = range.value || marked.value
    return setElement(doc, r.start, r.end, tag, marked.value?.id)
  })
}
function add(input, replaceId) {
  edit(() => {
    const id = addRelation(snapshot, input, replaceId)
    expression.value = ''
    return id
  })
}
function remove() {
  edit(() => {
    if (merging.value) {
      const right = next.value
      const left = marked.value
      removeElement(snapshot, right.id, affectedIds.value.length ? left.id : '')
      left.end = right.end
      return left.id
    }
    if (marked.value) removeElement(snapshot, selected.value, replacement.value)
    else snapshot.relations = snapshot.relations.filter(r => r.relationId !== selected.value && !affectedIds.value.includes(r.relationId))
  })
}
function keys(e) {
  if (document.querySelector('dialog[open]')) return
  if (e.key === 'Escape') choose('')
  if (e.ctrlKey || e.altKey || e.metaKey || e.target.matches('select, textarea, input')) return
  if ((range.value || (typing && marked.value)) && canType.value && /^[1-6]$/.test(e.key) && shortcuts[e.key - 1]) apply(shortcuts[e.key - 1])
  if (['j', 'k'].includes(e.key.toLowerCase())) {
    const i = snapshot.elements.indexOf(marked.value) + (e.key.toLowerCase() === 'j' ? 1 : -1)
    if (snapshot.elements[i]) choose(snapshot.elements[i].id)
  }
}
watch(selected, () => {
  list.value?.querySelector('.active')?.scrollIntoView({ block: 'nearest' })
  tools.value?.querySelector('.active')?.scrollIntoView({ block: 'nearest' })
}, { flush: 'post' })
onMounted(() => window.addEventListener('keydown', keys))
onUnmounted(() => window.removeEventListener('keydown', keys))
</script>

<template>
  <div class="panes" :class="{ staged: cutting || typing }">
    <section class="box">
      <SourceText :doc="doc" :editable="canCut" :active-ids="activeIds" @select="choose" @range="selectRange" />
    </section>
    <section class="box">
      <div class="box-head row"><strong>{{ cutting ? '片段' : '要素' }} · {{ snapshot.elements.length }}</strong>
        <button v-if="canCut" class="link" @click="choose(''); cuts = true">切分建议</button>
      </div>
      <div v-if="cuts && canCut" class="cut-list">
        <div class="row"><strong>按句选择未标注片段</strong><button class="link" @click="choose('')">关闭</button></div>
        <button v-for="r in suggestions" :key="r.start" @click="selectRange(r)">{{ doc.text.slice(r.start, r.end) }}</button>
        <p v-if="!suggestions.length">没有整句未标注的内容。</p>
      </div>
      <div v-if="(canCut || canType) && (range || marked) && !removing" class="tag-editor">
        <div class="row"><strong>{{ cutting ? (marked ? '修改片段' : '添加片段') : marked ? '修改要素' : '添加要素' }}</strong><button class="link" @click="choose('')">取消</button></div>
        <p>{{ doc.text.slice((range || marked).start, (range || marked).end) }}</p>
        <div v-if="range" class="bounds">
          <label>起点 <input v-model.number="range.start" type="number" min="0"></label>
          <label>终点 <input v-model.number="range.end" type="number" min="1"></label>
        </div>
        <button v-if="cutting && range" class="btn primary" @click="apply(null)">{{ marked ? '更新范围' : '添加片段' }}</button>
        <div v-if="canType" class="row">
          <select v-model="type" aria-label="要素类型">
            <option v-for="(name, code, i) in types" :key="code" :value="code">{{ i < 6 ? (i + 1) + ' ' : '' }}{{ code }} · {{ name }}</option>
          </select>
          <button class="btn primary" @click="apply(type)">{{ marked ? '更新' : '添加' }}</button>
        </div>
        <div v-if="canCut && marked" class="row">
          <button class="link" @click="range = { start: marked.start, end: marked.end }">调整范围</button>
          <button v-if="next" class="link" @click="merging = removing = true">合并下一项</button>
          <button class="danger" @click="removing = true">删除</button>
        </div>
      </div>
      <div v-if="removing && editable" class="tag-editor">
        <strong>{{ merging ? (cutting ? '确认合并相邻片段' : '合并后沿用前一项的类型，端点移至前一项。') : '确认删除所选内容？' }}</strong>
        <p v-if="merging">合并范围将包含两项之间的全部文字。</p>
        <template v-if="affectedIds.length">
          <p>以下关系将受影响</p>
          <code v-for="r in relations.filter(r => affectedIds.includes(r.id))" :key="r.id">{{ print(r.tree) }}</code>
          <select v-if="marked && !merging" v-model="replacement" aria-label="重新指定端点">
            <option value="">同时删除这些关系</option>
            <option v-for="e in snapshot.elements.filter(e => e.seq && e !== marked)" :key="e.id" :value="e.id">端点改为 P{{ e.seq }}</option>
          </select>
        </template>
        <div class="row"><button class="btn" @click="choose(selected)">取消</button><button class="btn danger" @click="remove">{{ merging ? '确认合并' : '确认删除' }}</button></div>
      </div>
      <p v-if="message" role="alert" class="wb-hint">{{ message }}</p>
      <div ref="list" class="element-list">
        <button v-for="e in snapshot.elements" :key="e.id" :class="{ active: activeIds.has(e.id) }" @click="choose(e.id)">
          <template v-if="cutting"><strong>片段</strong>　<code>[{{ e.start }}, {{ e.end }})</code></template>
          <template v-else><strong>{{ e.seq ? 'P' + e.seq : '—' }}</strong>　<code>{{ label(e) }}</code>　{{ types[label(e)] || '待标注' }}</template>
          <small v-if="roles.has(e.id)" class="muted"> · {{ roles.get(e.id) }}</small>
          <p>{{ doc.text.slice(e.start, e.end) }}</p>
        </button>
        <p v-if="!snapshot.elements.length" class="wb-hint">{{ canCut ? '划选原文或使用切分建议添加片段。' : '暂无要素。' }}</p>
      </div>
    </section>
    <section v-if="!cutting && !typing" class="box">
      <div class="box-head"><strong>论证图</strong></div>
      <ArgumentGraph :elements="snapshot.elements" :relations="relations" :selected="selected" :kind="kind" :editable="canLink && !editingId"
        @select="choose" @connect="items => add(kind + '(' + items.join(',') + ')')" />
      <div ref="tools" class="relation-tools">
        <form v-if="canLink" @submit.prevent="add(expression, editingId)">
          <div v-if="editingId" class="row">
            <strong>修改关系</strong>
            <small v-if="affectedIds.length">同步更新 {{ affectedIds.length }} 条引用</small>
            <button type="button" class="link" @click="cancelEdit">取消</button>
          </div>
          <div v-else class="row">
            <select v-model="kind" aria-label="拖线关系">
              <option v-for="(name,k) in kinds" :key="k" :value="k">{{ k }} {{ name }}</option>
            </select>
            <small class="muted">Shift 拖线 · Ctrl 多选</small>
          </div>
          <div class="row"><input ref="field" v-model="expression" aria-label="关系表达式" placeholder="S(J(P1, P2), P3)" required>
            <button class="btn">{{ editingId ? '更新关系' : '添加关系' }}</button></div>
        </form>
        <div v-for="r in relations" :key="r.id" class="row relation" :class="{ active: selected === r.id }">
          <button @click="choose(r.id)"><code>{{ print(r.tree) }}</code></button>
          <template v-if="canLink && selected === r.id && !editingId && !removing">
            <button class="link" @click="revise(r)">修改</button>
            <button class="danger" @click="removing = true">删除</button>
          </template>
        </div>
      </div>
    </section>
  </div>
</template>
