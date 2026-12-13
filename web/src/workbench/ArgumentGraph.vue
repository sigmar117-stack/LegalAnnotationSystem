<script setup>
import { computed, ref, watch } from 'vue'
import { Minus, Plus, Download } from '@lucide/vue'
import { layout } from './graph.js'
import { print } from './relations.js'

const { elements, relations, selected, kind, editable } = defineProps({
  elements: Array, relations: Array, selected: String, kind: String, editable: Boolean,
})
const emit = defineEmits(['select', 'connect'])
const graph = computed(() => layout(elements.filter(e => e.seq).map(e => ({ seq: 'P' + e.seq })), relations))
const zoom = ref(1)
const block = ref(-1)
const multi = ref([])
const board = ref()
const svg = ref()
const drag = ref(null)
const visible = computed(() => graph.value.nodes.filter(n => block.value < 0 || n.block === block.value))
const view = computed(() => {
  const b = graph.value.blocks[block.value]
  return b ? [0, b.y - 14, b.w, b.height + 56] : [0, 0, graph.value.width, graph.value.height]
})
watch(graph, () => { block.value = -1; multi.value = [] })

function element(node) {
  return elements.find(e => e.seq && node.seq === 'P' + e.seq)
}
function term(node) {
  if (node.seq) return node.seq
  if (node.seqs) return 'I(' + node.seqs.join(', ') + ')'
  return print(graph.value.graph.nodes[node.id].term)
}
function references(n) {
  const t = term(n)
  return relations.filter(r => print(r.tree) === t ||
    (n.merged && r.tree.t === 'M' && print(r.tree.c[0]) === t))
}
function chosen(n) {
  return selected && (element(n)?.id === selected || references(n).some(r => r.id === selected))
}
watch(() => selected, () => {
  const n = graph.value.nodes.find(chosen)
  if (!n) return
  if (block.value >= 0) block.value = n.block
  board.value.scrollTop = (n.y - view.value[1]) * zoom.value - board.value.clientHeight / 2
  board.value.scrollLeft = n.x * zoom.value - board.value.clientWidth / 2
})
function activate(n, e) {
  if (editable && (e.ctrlKey || e.metaKey)) {
    const id = term(n)
    multi.value = multi.value.includes(id) ? multi.value.filter(x => x !== id) : [...multi.value, id]
  } else if (element(n)) emit('select', element(n).id)
  else {
    const ids = references(n).map(r => r.id)
    if (ids.length) emit('select', ids[(ids.indexOf(selected) + 1) % ids.length])
  }
}
function point(e) {
  return new DOMPoint(e.clientX, e.clientY).matrixTransform(svg.value.getScreenCTM().inverse())
}
function start(e) {
  const id = e.target.closest('[data-node]')?.dataset.node
  const node = visible.value.find(n => n.id === id)
  if (node && e.shiftKey && editable) drag.value = { node, end: point(e) }
  if (!node) drag.value = { x: e.clientX, y: e.clientY, left: board.value.scrollLeft, top: board.value.scrollTop }
  if (drag.value) board.value.setPointerCapture(e.pointerId)
}
function move(e) {
  if (!drag.value) return
  const d = drag.value
  if (d.node) d.end = point(e)
  else {
    board.value.scrollLeft = d.left + d.x - e.clientX
    board.value.scrollTop = d.top + d.y - e.clientY
  }
}
function end(e) {
  const from = drag.value?.node
  drag.value = null
  if (!from) return
  const target = document.elementFromPoint(e.clientX, e.clientY)?.closest('[data-node]')?.dataset.node
  const to = visible.value.find(n => n.id === target)
  if (to && to.id !== from.id) emit('connect', [term(from), term(to)])
}
function tip(a, b) {
  const dx = a.x - b.x
  const dy = a.y - b.y
  const fraction = b.kind === 'rel' ? b.w / 2 / Math.hypot(dx, dy)
    : Math.min(b.w / 2 / Math.abs(dx), b.h / 2 / Math.abs(dy))
  return [b.x + dx * fraction, b.y + dy * fraction]
}
function download() {
  const copy = svg.value.cloneNode(true)
  copy.querySelectorAll('[data-node]').forEach(n => {
    n.removeAttribute('class')
    n.removeAttribute('data-node')
  })
  copy.setAttribute('width', view.value[2])
  copy.setAttribute('height', view.value[3])
  const file = new Blob([new XMLSerializer().serializeToString(copy)], { type: 'image/svg+xml' })
  const a = document.createElement('a')
  a.href = URL.createObjectURL(file)
  a.download = '论证图.svg'
  a.click()
  setTimeout(() => URL.revokeObjectURL(a.href), 1000)
}
</script>

<template>
  <div class="graph-tools">
    <select v-model="block" aria-label="分图">
      <option :value="-1">全部图示</option>
      <option v-for="b in graph.blocks" :key="b.index" :value="b.index">{{ b.isolated ? '未连接' : '分图 ' + (b.index + 1) }}</option>
    </select>
    <button aria-label="缩小" @click="zoom = Math.max(0.5, zoom - 0.25)"><Minus /></button>
    <button @click="zoom = 1">{{ Math.round(zoom * 100) }}%</button>
    <button aria-label="放大" @click="zoom = Math.min(3, zoom + 0.25)"><Plus /></button>
    <button aria-label="下载 SVG" @click="download"><Download /></button>
  </div>
  <div ref="board" class="board" @pointerdown="start" @pointermove="move" @pointerup="end" @pointercancel="drag = null">
    <svg ref="svg" :viewBox="view.join(' ')" :width="view[2] * zoom" :height="view[3] * zoom" font-size="14" font-family="sans-serif">
      <defs><marker id="arrow" markerWidth="7" markerHeight="7" refX="7" refY="3.5" orient="auto"><path d="M0 0 L7 3.5 L0 7Z" /></marker></defs>
      <line v-for="({ a, b, kind: edgeKind }, i) in graph.edges.filter(e => block < 0 || block === e.a.block)" :key="i"
        :x1="a.x" :y1="a.y" :x2="tip(a,b)[0]" :y2="tip(a,b)[1]" stroke="black" :marker-end="edgeKind === 'out' ? 'url(#arrow)' : null" />
      <g v-for="n in visible" :key="n.id" :data-node="n.id" :transform="'translate(' + n.x + ' ' + n.y + ')'"
        :class="{ picked: chosen(n) || multi.includes(term(n)) }" @click="activate(n, $event)">
        <title>{{ term(n) }}</title>
        <template v-if="n.kind === 'rel'">
          <circle :r="n.w / 2" stroke="black" :fill="n.rel === 'solid' ? 'black' : 'white'" />
          <path v-if="n.rel === 'plus'" d="M-5 0H5 M0 -5V5" stroke="black" />
        </template>
        <template v-else>
          <rect :x="-n.w/2" :y="-n.h/2" :width="n.w" :height="n.h" fill="white" stroke="black" />
          <text y="5" text-anchor="middle">{{ (n.seqs || [n.seq]).map(p => p.slice(1)).join(' / ') }}</text>
        </template>
      </g>
      <line v-if="drag?.node" :x1="drag.node.x" :y1="drag.node.y" :x2="drag.end.x" :y2="drag.end.y" stroke="#0969da" pointer-events="none" />
    </svg>
  </div>
  <button v-if="multi.length && editable" class="link" @click="$emit('connect', multi); multi = []">{{ kind }}({{ multi.join(', ') }}) · 建立关系</button>
</template>
