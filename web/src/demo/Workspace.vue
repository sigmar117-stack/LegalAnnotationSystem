<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { BookOpen, ChevronRight, CircleCheck, CircleDashed, CircleDot, ClipboardList,
  Keyboard, ListFilter, Menu, PanelLeftClose, Scale, Search, Star, X } from '@lucide/vue'
import { exampleTasks, types } from './cases'
import DocumentView from './DocumentView.vue'
import './workspace.css'

const router = useRouter()
const route = useRoute()
const tasks = ref(exampleTasks())
const current = computed(() => tasks.value.find(t => t.id === Number(route.query.doc)))
const starred = computed(() => route.query.tab === 'stars')
const guide = computed(() => route.query.tab === 'guide')
const list = computed(() => !guide.value && !current.value)
const compact = window.matchMedia('(max-width: 800px)')
const collapsed = ref(compact.matches)
function resize() {
  collapsed.value = compact.matches
}
const finder = ref()
const term = ref('')
const matchText = (t, q) => (t.title + t.number + '#' + t.id).includes(q.trim())
const hits = computed(() => tasks.value.filter(t => matchText(t, term.value)))
function openSearch() {
  if (list.value) return search.value.focus()
  term.value = ''
  finder.value.showModal()
}
const help = ref()
const search = ref()
const query = ref('')
const group = ref('')
const order = ref('desc')
const status = ref('open')
const selected = computed(() => tasks.value.filter(t =>
  (!starred.value || t.starred) && (!group.value || group.value === t.group) &&
  matchText(t, query.value)))
const filters = {
  open: { title: '待提交', icon: ClipboardList, match: t => !t.submitted },
  doing: { title: '标注中', icon: CircleDot, match: t => !t.submitted && t.marks.length },
  new: { title: '未开始', icon: CircleDashed, match: t => !t.submitted && !t.marks.length },
  done: { title: '已提交', icon: CircleCheck, match: t => t.submitted },
}
const rows = computed(() => {
  const result = selected.value.filter(filters[status.value].match)
  return order.value === 'desc' ? result : result.reverse()
})
const target = computed(() => rows.value.find(t => !t.submitted && t.marks.length) || rows.value[0])
function showAll() {
  query.value = group.value = ''
  status.value = 'open'
  router.push('/demo')
}
function keyboard(e) {
  if (document.querySelector('dialog[open]') || e.ctrlKey || e.metaKey || e.altKey || e.target.matches('input, select, textarea')) return
  if (e.key === '?') help.value.showModal()
  if (e.key === '/') {
    e.preventDefault()
    openSearch()
  }
}
onMounted(() => {
  window.addEventListener('keydown', keyboard)
  compact.addEventListener('change', resize)
})
onUnmounted(() => {
  window.removeEventListener('keydown', keyboard)
  compact.removeEventListener('change', resize)
})
</script>

<template>
  <header class="site-head">
    <div class="top">
      <button class="btn square" :aria-label="list ? '切换侧栏' : '返回任务'" @click="list ? collapsed = !collapsed : showAll()"><Menu /></button>
      <RouterLink class="logo" to="/" aria-label="系统入口"><Scale /></RouterLink>
      <RouterLink to="/demo" class="project"><span>法律论证　<span class="muted">/</span>　</span><strong>民事裁判研究组</strong></RouterLink>
      <span class="pill">示例</span>
      <button class="btn quick muted" aria-label="查找任务" @click="openSearch"><Search /><span>按 <kbd>/</kbd> 搜索任务</span></button>
      <button class="btn square" aria-label="快捷键" title="快捷键 (?)" @click="help.showModal()"><Keyboard /></button>
      <span class="avatar" title="郑淮霖 · 标注员">郑</span>
    </div>
    <nav class="tabs" aria-label="研究组">
      <RouterLink to="/demo" :aria-current="!starred && !guide ? 'page' : 'false'" @click="status = 'open'"><ClipboardList />我的任务 <span class="count">{{ tasks.filter(filters.open.match).length }}</span></RouterLink>
      <RouterLink to="/demo?tab=stars" :aria-current="starred ? 'page' : 'false'" @click="status = 'open'"><Star />我的收藏</RouterLink>
      <RouterLink to="/demo?tab=guide" :aria-current="guide ? 'page' : 'false'"><BookOpen />标注指南</RouterLink>
      <RouterLink to="/demo/workbench"><ListFilter />标注工作台</RouterLink>
    </nav>
  </header>
  <dialog ref="finder" class="help box finder">
    <div class="row"><input v-model="term" type="search" autofocus placeholder="搜索所有任务" aria-label="搜索所有任务">
      <button aria-label="关闭搜索" @click="finder.close()"><X /></button>
    </div>
    <RouterLink v-for="t in hits" :key="t.id" :to="{ query: { doc: t.id } }" @click="finder.close()">
      <span class="muted">#{{ t.id }}</span> {{ t.title }}
    </RouterLink>
    <p v-if="!hits.length">没有符合条件的任务。</p>
  </dialog>
  <dialog ref="help" class="help box">
    <div class="row"><h2>键盘快捷键</h2><button aria-label="关闭" @click="help.close()"><X /></button></div>
    <p>搜索任务 <kbd>/</kbd></p><p>上段 / 下段 <kbd>K</kbd> <kbd>J</kbd></p>
    <p>划选文字后打标 <kbd>1–6</kbd></p><p>取消选区或关闭弹窗 <kbd>Esc</kbd></p>
    <p class="muted">示例使用模拟文书，刷新或离开示例后修改会丢失。可在文书页导出 JSON。</p>
  </dialog>
  <DocumentView v-if="current" :key="current.id" :task="current" />
  <main v-else-if="guide" class="centered guide">
    <h1 class="titlebar">命题类型速查</h1>
    <p v-for="(name, code) in types" :key="code"><code>{{ code }}</code>{{ name }}</p>
    <p class="muted">摘自《中文裁判文书说理部分法律论证结构标注与图示指南》v1.2。合同与合同解释归入 SM-C。</p>
  </main>
  <div v-else class="task-layout">
    <aside v-if="!collapsed" class="side">
      <button class="status-filter" v-for="(item, key) in filters" :key="key" :aria-pressed="key === status"
        @click="status = key; collapsed = compact.matches"><component :is="item.icon" />{{ item.title }}<small>{{ selected.filter(item.match).length }}</small></button>
      <hr>
      <h2>案件分类</h2>
      <button class="group-filter" v-for="g in ['', ...new Set(tasks.map(t => t.group))]" :key="g" :aria-pressed="group === g" @click="group = g; collapsed = compact.matches">
        <ListFilter v-if="!g" /><span v-else class="cat-dot" :class="'cat-' + g"></span>{{ g || '全部分类' }}
      </button>
      <button class="collapse" @click="collapsed = true"><PanelLeftClose />收起侧栏</button>
    </aside>
    <main class="task-main">
      <div class="row">
        <h1>{{ starred ? '我的收藏' : '我的任务' }}</h1>
        <RouterLink v-if="target && !target.submitted" class="btn primary" :to="{ query: { ...route.query, doc: target.id } }">
          {{ target.marks.length ? '继续标注' : '开始标注' }}<ChevronRight />
        </RouterLink>
      </div>
      <label class="searchbar">
        <Search /><input ref="search" v-model="query" type="search" placeholder="按案名、案号或任务编号搜索" aria-label="搜索任务">
      </label>
      <section class="box">
        <div class="box-head list-controls">
          <button v-for="key in ['open', 'done']" :key="key" :aria-pressed="status === key" @click="status = key">
            <component :is="filters[key].icon" />{{ filters[key].title }} <span class="count">{{ selected.filter(filters[key].match).length }}</span>
          </button>
          <select v-model="order" aria-label="排序"><option value="desc">最新分配</option><option value="asc">最早分配</option></select>
        </div>
        <ul>
          <li v-for="t in rows" :key="t.id" class="task-row">
            <component :is="t.submitted ? CircleCheck : t.marks.length ? CircleDot : CircleDashed" :class="t.submitted ? 'done' : t.marks.length ? 'started' : 'muted'" />
            <div><RouterLink :to="{ query: { ...route.query, doc: t.id } }">{{ t.title }}</RouterLink>
              <span class="pill">{{ t.group }}</span>
              <p>#{{ t.id }} · {{ t.number }} · {{ t.submitted ? '已提交' : t.marks.length ? '标注中' : '未开始' }}</p>
            </div>
            <span class="amount">{{ t.marks.length }} 处标注</span>
            <button class="favorite" :aria-label="t.starred ? '取消收藏' : '收藏'" :aria-pressed="t.starred" @click="t.starred = !t.starred"><Star /></button>
          </li>
        </ul>
        <div v-if="!rows.length" class="empty">没有符合条件的任务。 <button class="link" @click="showAll">查看全部待提交任务</button></div>
      </section>
    </main>
  </div>
</template>
