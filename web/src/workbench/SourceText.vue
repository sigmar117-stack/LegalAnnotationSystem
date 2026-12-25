<script setup>
import { computed, ref, watch } from 'vue'
import { label } from './model.js'

const { doc, activeIds, editable } = defineProps({ doc: Object, activeIds: Set, editable: Boolean })
const emit = defineEmits(['range', 'select'])
const article = ref()
const full = ref(false)
const start = computed(() => full.value ? 0 : doc.reasonStart)
const parts = computed(() => {
  const result = []
  let cursor = start.value
  for (const item of doc.snapshot.elements) {
    if (item.start > cursor) result.push({ text: doc.text.slice(cursor, item.start) })
    result.push({ text: doc.text.slice(item.start, item.end), item })
    cursor = item.end
  }
  result.push({ text: doc.text.slice(cursor, full.value ? doc.text.length : doc.reasonEnd) })
  return result
})
function select() {
  if (!editable) return
  const sel = window.getSelection()
  if (!sel.rangeCount || sel.isCollapsed) return
  const range = sel.getRangeAt(0)
  if (!article.value.contains(range.commonAncestorContainer)) return
  const before = range.cloneRange()
  before.selectNodeContents(article.value)
  before.setEnd(range.startContainer, range.startOffset)
  const from = start.value + before.toString().length
  emit('range', { start: from, end: from + range.toString().length })
}
function choose(e) {
  if (window.getSelection().isCollapsed) emit('select', e.id)
}
watch(() => activeIds, () => {
  article.value.querySelector('.active')?.scrollIntoView({ block: 'nearest' })
}, { flush: 'post' })
</script>

<template>
  <div class="box-head row">
    <strong>{{ full ? '冻结全文' : '裁判理由' }}</strong>
    <button class="link" @click="full = !full">{{ full ? '只看理由' : '查看全文' }}</button>
  </div>
  <article ref="article" class="source" @pointerup="select" @keyup.shift="select"><template v-for="(p, i) in parts" :key="i"><mark
    v-if="p.item" :class="{ active: activeIds.has(p.item.id), fact: p.item.code?.endsWith('F'), extra: !p.item.seq }"
    :title="(p.item.seq ? 'P' + p.item.seq + ' · ' : '') + (label(p.item) || '待标注')" @click="choose(p.item)">{{ p.text }}</mark><template v-else>{{ p.text }}</template></template></article>
</template>
