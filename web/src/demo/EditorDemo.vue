<script setup>
import { reactive } from 'vue'
import { Scale, ArrowLeft, Download, GitFork } from '@lucide/vue'
import { exampleTasks } from './cases.js'
import { setElement } from '../workbench/model.js'
import { addRelation } from '../workbench/relations.js'
import Editor from '../workbench/Editor.vue'
import '../workbench/workbench.css'

const sample = exampleTasks()[0]
const heading = sample.number + '\n'
const text = heading + sample.lines.join('\n')
const doc = reactive({
  text, reasonStart: heading.length, reasonEnd: text.length,
  snapshot: { scopeId: 'example', revisionId: 'V1', guideVersion: 'v1.2', elements: [], relations: [] },
})
let offset = heading.length
for (const m of sample.marks) {
  setElement(doc, offset + m.start, offset + m.end, m.type)
  offset += sample.lines[m.line].length + 1
}
addRelation(doc.snapshot, 'S(J(P2, P3), P4)')

function download() {
  const file = new Blob([JSON.stringify(doc, null, 2)], { type: 'application/json' })
  const link = document.createElement('a')
  link.href = URL.createObjectURL(file)
  link.download = '工作台示例.json'
  link.click()
  setTimeout(() => URL.revokeObjectURL(link.href), 1000)
}
</script>

<template>
  <header class="site-head">
    <div class="top"><span class="logo"><Scale /></span>法律论证 / <strong>民事裁判研究组</strong></div>
    <nav class="tabs">
      <RouterLink to="/demo"><ArrowLeft />任务列表示例</RouterLink>
      <RouterLink to="/demo/workbench"><GitFork />标注工作台</RouterLink>
    </nav>
  </header>
  <main class="workbench">
    <div class="row wb-top">
      <h1>{{ sample.title }}</h1>
      <small class="muted">离线示例 · 离开后重置</small>
      <button class="btn primary" @click="download"><Download />下载 JSON</button>
    </div>
    <Editor :doc="doc" :editable="true" />
  </main>
</template>
