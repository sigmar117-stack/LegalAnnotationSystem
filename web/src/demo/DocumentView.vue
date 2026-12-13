<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ArrowLeft, BookOpen, Download, FileText, GitFork, List, Star, Trash2, X } from '@lucide/vue'
import { types } from './cases'
import { addMark, exportTask, removeMark, segments } from './annotations'
import './document.css'

const { task } = defineProps({ task: Object })
const view = ref('裁判理由')
const views = { 裁判理由: BookOpen, 标注清单: List, 论证图: GitFork }
const filter = ref('')
const active = ref(null)
const line = ref(-1)
const selection = ref(null)
const toolbar = ref({})
const notice = ref('')
const preview = ref()
const article = ref()
const shortcuts = Object.keys(types).slice(0, 6)
const lines = computed(() => task.lines.map((_, i) => segments(task, i)))
const data = computed(() => exportTask(task))
const json = computed(() => JSON.stringify(data.value, null, 2))
const relation = computed(() => data.value.relations[0])
const matches = mark => !filter.value || mark.type === filter.value
const number = mark => task.marks.indexOf(mark) + 1
const label = mark => 'P' + number(mark) + ' · ' + types[mark.type]

function clear() {
  clearPanel()
  window.getSelection().removeAllRanges()
}

function pick() {
  if (task.submitted) return
  const sel = window.getSelection()
  if (sel.isCollapsed) return
  const range = sel.getRangeAt(0)
  if (!article.value.contains(range.startContainer)) return
  const row = range.startContainer
  const paragraph = (row.nodeType === Node.TEXT_NODE ? row.parentElement : row).closest('[data-line]')
  clearPanel()
  if (!paragraph || !paragraph.contains(range.endContainer)) {
    notice.value = '请在同一段内划选一个命题。'
    return
  }
  const prefix = range.cloneRange()
  prefix.selectNodeContents(paragraph)
  prefix.setEnd(range.startContainer, range.startOffset)
  const start = prefix.toString().length
  const box = range.getBoundingClientRect()
  line.value = Number(paragraph.dataset.line)
  selection.value = { line: line.value, start, end: start + range.toString().length }
  toolbar.value = {
    left: Math.max(8, Math.min(box.left, window.innerWidth - 552)) + 'px',
    top: (box.top > 95 ? box.top - 88 : box.bottom + 8) + 'px',
  }
}

function clearPanel() {
  selection.value = active.value = null
  notice.value = ''
}

function tag(type) {
  const range = selection.value
  if (!range || task.submitted) return
  clear()
  if (addMark(task, range, type)) {
    filter.value = ''
    active.value = task.marks.find(m => m.line === range.line && m.start === range.start)
  } else {
    notice.value = '选区与已有标注重叠。点击已标文字可修改类型。'
  }
}

function focusMark(mark) {
  clear()
  active.value = mark
  line.value = mark.line
  view.value = '裁判理由'
  requestAnimationFrame(() => scrollToLine())
}

function scrollToLine() {
  article.value?.querySelector('[data-line="' + line.value + '"]')?.scrollIntoView({ block: 'nearest' })
}

function remove() {
  removeMark(task, active.value)
  clear()
  filter.value = ''
}

function download() {
  const url = URL.createObjectURL(new Blob([json.value], { type: 'application/json' }))
  const link = document.createElement('a')
  link.href = url
  link.download = '标注-' + task.id + '.json'
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

function keys(e) {
  if (document.querySelector('dialog[open]') || e.target.matches('input,select,textarea') ||
      e.metaKey || e.ctrlKey || e.altKey) return
  if (e.key === 'Escape') {
    clear()
    line.value = -1
  }
  if (view.value !== '裁判理由') return
  if (selection.value && /^[1-6]$/.test(e.key)) tag(shortcuts[Number(e.key) - 1])
  if (['j', 'k'].includes(e.key.toLowerCase())) {
    clear()
    line.value = Math.max(0, Math.min(task.lines.length - 1, line.value + (e.key.toLowerCase() === 'j' ? 1 : -1)))
    scrollToLine()
  }
}

function touchSelection() {
  if (article.value && window.matchMedia('(pointer: coarse)').matches) pick()
}
function dismissToolbar() {
  if (selection.value) clear()
}
onMounted(() => {
  window.addEventListener('keydown', keys)
  window.addEventListener('scroll', dismissToolbar)
  document.addEventListener('selectionchange', touchSelection)
})
onUnmounted(() => {
  window.removeEventListener('keydown', keys)
  window.removeEventListener('scroll', dismissToolbar)
  document.removeEventListener('selectionchange', touchSelection)
})
</script>

<template>
  <main class="centered document">
    <div class="titlebar">
      <h1><FileText />{{ task.title }} <span class="muted">#{{ task.id }}</span></h1>
      <div class="row">
        <button class="btn" :aria-pressed="task.starred" @click="task.starred = !task.starred"><Star />{{ task.starred ? '已收藏' : '收藏' }}</button>
        <button class="btn primary" @click="clear(); preview.showModal()"><Download />导出标注</button>
      </div>
    </div>
    <div class="split">
      <div>
        <div class="row doc-tools">
          <RouterLink class="link" :to="{ query: { tab: $route.query.tab } }"><ArrowLeft />返回列表</RouterLink>
          <select v-if="view !== '论证图'" v-model="filter" aria-label="筛选类型" @change="clear">
            <option value="">全部类型</option>
            <option v-for="code in new Set(task.marks.map(m => m.type))" :key="code" :value="code">{{ code }} · {{ types[code] }}</option>
          </select>
        </div>
        <section class="box">
          <nav class="tabs doc-tabs">
            <button v-for="(icon, name) in views" :key="name" :aria-current="view === name ? 'page' : 'false'" @click="clear(); view = name">
              <component :is="icon" />{{ name }}<span v-if="name === '标注清单'" class="count">{{ task.marks.length }}</span>
            </button>
          </nav>
          <article v-if="view === '裁判理由'" ref="article" class="judgment" @pointerdown="clearPanel" @pointerup="pick">
            <div v-for="(parts, i) in lines" :key="i" class="passage" :class="{ focused: line === i }">
              <span class="line-number">{{ i + 1 }}</span>
              <p :data-line="i"><template v-for="(part, n) in parts" :key="n"><mark
                v-if="part.mark" :title="label(part.mark)" :class="[part.mark.type.slice(0, 2), { faded: !matches(part.mark), chosen: active === part.mark }]"
                @click="!selection && focusMark(part.mark)">{{ part.text }}</mark><template v-else>{{ part.text }}</template></template></p>
            </div>
          </article>
          <div v-else-if="view === '标注清单'">
            <button v-for="m in task.marks.filter(matches)" :key="number(m)" class="mark-item" @click="focusMark(m)">
              <strong>{{ label(m) }}</strong>　<span class="muted">{{ m.type }} · 第 {{ m.line + 1 }} 段</span>
              <p>{{ task.lines[m.line].slice(m.start, m.end) }}</p>
            </button>
            <p v-if="!task.marks.length" class="empty">暂无标注。请在裁判理由中划选文字。</p>
          </div>
          <div v-else class="graph">
            <template v-if="relation">
              <svg viewBox="0 0 500 215" role="img" :aria-label="relation.label">
                <path d="M95 53 L193 107 L95 161 M193 107 H404" fill="none" stroke="currentColor" stroke-width="1.5" />
                <path d="M405 107 l-10 -5 v10 Z" fill="currentColor" />
                <circle cx="193" cy="107" r="13" fill="white" stroke="currentColor" />
                <path d="M186 107 h14 M193 100 v14" stroke="currentColor" stroke-width="1.5" />
                <circle cx="307" cy="107" r="9" fill="currentColor" />
                <g v-for="(m,i) in task.support" :key="i" :transform="['translate(70 53)', 'translate(70 161)', 'translate(430 107)'][i]" @click="focusMark(m)">
                  <rect x="-25" y="-16" width="50" height="32" stroke="currentColor" fill="white" />
                  <text text-anchor="middle" y="5">{{ number(m) }}</text>
                </g>
              </svg>
              <code>{{ relation.label }}</code>
              <p>命题 {{ number(task.support[0]) }} 与命题 {{ number(task.support[1]) }} 共同支持命题 {{ number(task.support[2]) }}。</p>
            </template>
            <p v-else>此文书暂无论证关系。</p>
          </div>
        </section>
      </div>
      <aside class="info">
        <h2>文书信息</h2>
        <p>{{ task.number }}</p>
        <p>{{ task.group }} · {{ task.submitted ? '已提交，只读' : task.marks.length ? '标注中' : '未开始' }} · {{ task.lines.length }} 段</p>
        <section v-if="active" class="inspect">
          <div class="row"><h2>P{{ number(active) }} · 第 {{ active.line + 1 }} 段</h2><button aria-label="关闭标注" @click="clear"><X /></button></div>
          <p>{{ task.lines[active.line].slice(active.start, active.end) }}</p>
          <select v-if="!task.submitted" v-model="active.type" aria-label="修改类型" @change="filter = ''">
            <option v-for="(name, key) in types" :key="key" :value="key">{{ key }} · {{ name }}</option>
          </select>
          <button v-if="!task.submitted" class="delete" @click="remove"><Trash2 /> {{ task.support.includes(active) ? '删除标注和关联关系' : '删除标注' }}</button>
          <strong v-else>{{ types[active.type] }}</strong>
        </section>
        <section>
          <h2>文中标注 <span class="count">{{ task.marks.length }}</span></h2>
          <button v-for="m in task.marks.filter(matches)" :key="number(m)" class="annotation" @click="focusMark(m)">
            <code>P{{ number(m) }}</code><span :class="['key', m.type.slice(0,2)]">{{ m.type }}</span>{{ types[m.type] }}
          </button>
          <p v-if="!task.marks.length">暂无标注</p>
        </section>
        <section v-if="relation"><h2>论证关系</h2><button class="link" @click="clear(); view = '论证图'"><GitFork /><code>{{ relation.label }}</code></button></section>
        <section v-if="!task.submitted" class="muted">划选文字添加标注，点击已标文字可修改类型。<p><kbd>J</kbd> 下一段　<kbd>K</kbd> 上一段</p><p>示例修改仅在当前页面保留，可导出 JSON。</p></section>
      </aside>
    </div>
    <div v-if="selection" class="choices" :style="toolbar" @mousedown.prevent>
      <button v-for="(type,i) in shortcuts" :key="type" @click="tag(type)"><span><kbd>{{ i + 1 }}</kbd> {{ type }}</span>{{ types[type] }}</button>
    </div>
    <button v-if="notice" role="alert" class="warning" @click="clear">{{ notice }} <X /></button>
    <dialog ref="preview" class="help box export">
      <div class="row"><h2>标注预览 · JSON</h2><button aria-label="关闭预览" @click="preview.close()"><X /></button></div>
      <pre>{{ json }}</pre>
      <button class="btn primary" @click="download"><Download />下载 JSON</button>
    </dialog>
  </main>
</template>
