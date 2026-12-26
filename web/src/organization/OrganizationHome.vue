<script setup>
import { computed, defineAsyncComponent, ref, watch, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { BookOpen, CircleCheck, ClipboardList, FileText, GraduationCap, ListChecks, Users,
  ChartColumn, Download, Scale, NotebookPen, PanelLeft, LayoutDashboard, ScrollText } from '@lucide/vue'
import { workKinds } from '../api/workspace.js'
import { scopePath } from '../api/organization.js'
import { pages, sections } from './navigation.js'
import ResourcePage from './ResourcePage.vue'
import './organization.css'

const { system, org, account } = defineProps({ system: String, org: Object, account: Object })
const emit = defineEmits(['expired', 'sign-out', 'manage', 'refresh'])
const route = useRoute()
const router = useRouter()
const scope = scopePath(system, org.id)
const Exports = defineAsyncComponent(() => import('../exchange/Exports.vue'))
const ReviewList = defineAsyncComponent(() => import('../review/ReviewList.vue'))
const ReviewPage = defineAsyncComponent(() => import('../review/ReviewPage.vue'))
const Members = defineAsyncComponent(() => import('./Members.vue'))
const WorkbenchPage = defineAsyncComponent(() => import('../workbench/WorkbenchPage.vue'))
const group = system === 'formal' ? '团体' : '班级'
const menus = computed(() => sections(system, org.roles))
const allowed = computed(() => new Set(Object.values(menus.value).flat()))
const page = computed(() => allowed.value.has(route.query.page) ? route.query.page : 'overview')
const review = computed(() => ['reviews','finals'].includes(page.value))
const work = computed(() => workKinds[page.value])
const editing = computed(() => (review.value || work.value) && typeof route.query.work === 'string' && route.query.work)
const resources = ref()
let scroll = 0
watch(editing, async id => {
  if (id) scroll = window.scrollY
  await nextTick()
  window.scrollTo(0, id ? 0 : scroll)
})
const icons = {
  overview: LayoutDashboard, documents: FileText, tasks: ListChecks, members: Users,
  assignments: ClipboardList, reviews: Scale, finals: CircleCheck, guide: BookOpen, exports: Download,
  practice: NotebookPen, grades: GraduationCap, statistics: ChartColumn, answers: ScrollText, exercises: ListChecks,
}
const collapsed = ref(window.innerWidth <= 800)
function closeOnMobile() {
  if (window.innerWidth <= 800) collapsed.value = true
}
function changeGroup(e) {
  const id = e.target.value
  e.target.value = org.id
  router.push({ query: { org: id } })
}
async function manage() {
  if (!await router.push({ query: {} })) emit('manage', '')
}
</script>

<template>
  <ReviewPage v-if="editing && review" :key="page + editing + $route.query.phase" :scope="scope" :id="editing"
    :finals="page === 'finals'" :staged="page === 'reviews' && $route.query.phase === 'CUT'" @expired="emit('expired')" />
  <WorkbenchPage v-else-if="editing" :key="page + editing" :work="work" :id="editing" :scope="scope"
    :document-title="page === 'assignments' ? resources?.titleOf(editing) : undefined"
    @expired="emit('expired')" @submitted="resources?.reload()" />
  <div v-show="!editing">
    <div class="org-bar">
      <button class="btn square" aria-label="切换侧栏" @click="collapsed = !collapsed"><PanelLeft /></button>
      <select :aria-label="'当前' + group" :value="org.id" @change="changeGroup">
        <option v-for="item in account.organizations" :key="item.id" :value="item.id">{{ item.name }}</option>
      </select>
      <button class="link" @click="manage">创建或加入{{ group }}</button>
      <span class="person">{{ account.name }} · {{ org.roles.join('、') || '成员' }}</span>
      <button class="btn" @click="$emit('sign-out')">退出登录</button>
    </div>
    <slot />
    <div class="org-layout">
      <aside v-if="!collapsed" class="org-nav">
        <section v-for="(items, label) in menus" :key="label">
          <h2 v-if="label !== '工作区'">{{ label }}</h2>
          <RouterLink v-for="item in items" :key="item" :to="{ query: { org: org.id, page: item } }"
            :class="{ current: page === item }" @click="closeOnMobile">
            <component :is="icons[item]" />{{ pages[item] }}
          </RouterLink>
        </section>
      </aside>
      <main class="org-main">
        <section v-if="page === 'overview'">
          <div class="titlebar"><h1>{{ org.name }}</h1><span class="muted">当前身份：{{ org.roles.join('、') || '成员' }}</span></div>
          <div v-if="allowed.size > 1" class="box">
            <h2 class="box-head"><LayoutDashboard />工作区</h2>
            <RouterLink v-for="key in [...allowed].slice(1)" :key="key" class="resource-link"
              :to="{ query: { org: org.id, page: key } }"><component :is="icons[key]" />{{ pages[key] }}</RouterLink>
          </div>
          <p v-else class="muted">已加入{{ group }}，等待分配身份。</p>
        </section>
        <Exports v-else-if="page === 'exports'" :scope="scope" @expired="emit('expired')" />
        <ReviewList v-else-if="review && !editing" :key="page" :scope="scope" :actor-id="account.accountId" :finals="page === 'finals'" @expired="emit('expired')" />
        <template v-else-if="review"></template>
        <Members v-else-if="page === 'members'" :scope="scope" :owner="org.roles.includes('最高管理')" :actor-id="account.accountId"
          @refresh="emit('refresh')" @expired="emit('expired')" />
        <ResourcePage v-else ref="resources" :key="page" :page="page" :scope="scope" :roles="org.roles" @expired="$emit('expired')" />
      </main>
    </div>
  </div>
</template>
