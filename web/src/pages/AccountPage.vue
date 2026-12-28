<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { createOrganization, joinOrganization } from '../api/organization.js'
import OrganizationHome from '../organization/OrganizationHome.vue'
import { currentSession, login, logout, register } from '../api/session.js'

const { system } = defineProps({ system: String })
const formal = system === 'formal'
const group = formal ? '团体' : '班级'
const account = ref(null)
const route = useRoute()
const router = useRouter()
const selected = computed(() => account.value?.organizations.find(org => org.id === route.query.org))
const operation = ref('')
const value = ref('')
const restoring = ref(true)
const applying = ref(false)
const pending = ref(false)
const error = ref('')
const notice = ref('')
const email = ref('')
const password = ref('')
const name = ref('')
const unit = ref('')

async function run(action) {
  error.value = ''
  notice.value = ''
  pending.value = true
  try {
    await action()
  } catch (cause) {
    if (cause.status === 401 && account.value) return expired()
    error.value = cause instanceof TypeError ? '无法连接服务器，请检查网络。' : cause.message
  } finally {
    pending.value = false
  }
}

onMounted(async () => {
  await run(refresh)
  restoring.value = false
})

async function refresh() {
  account.value = await currentSession(system)
  if (!account.value || !selected.value) await router.replace({ query: {} })
}

function openForm(mode) {
  operation.value = mode
  value.value = error.value = notice.value = ''
}

function manage() {
  if (!value.value) return
  run(async () => {
    const adding = operation.value === '创建'
    if (adding) await createOrganization(system, value.value)
    else await joinOrganization(system, value.value)
    openForm('')
    notice.value = adding ? group + '已创建。' : formal ? '入团申请已提交，等待团体管理员审核。' : '已加入班级。'
    await refresh()
  })
}

function expired() {
  account.value = null
  error.value = '登录已失效，请重新登录。'
  router.replace({ query: {} })
}

function submit() {
  run(async () => {
    if (applying.value) {
      await register({ name: name.value, email: email.value, unit: unit.value })
      applying.value = false
      notice.value = '申请已提交，请等待审核。'
    } else {
      account.value = await login(system, email.value, password.value)
      password.value = ''
    }
  })
}

function toggleForm() {
  applying.value = !applying.value
  password.value = ''
  error.value = ''
  notice.value = ''
}

function signOut() {
  run(async () => {
    await logout(system)
    await router.replace({ query: {} })
    openForm('')
    account.value = null
  })
}
</script>

<template>
  <p v-if="restoring" class="account muted">正在读取账号…</p>
  <OrganizationHome v-else-if="selected" :key="selected.id" :system="system" :account="account"
    :org="selected" @refresh="run(refresh)" @expired="expired" @sign-out="signOut" @manage="openForm">
    <p v-if="error" role="alert">{{ error }}</p>
  </OrganizationHome>
  <main v-else class="account">
    <section v-if="account">
      <div class="titlebar">
        <h1>选择{{ group }}</h1>
        <button class="link" :disabled="pending" @click="signOut">退出登录</button>
      </div>
      <div class="box">
        <div class="box-head"><strong>{{ account.name }}</strong>
          <button class="link refresh" :disabled="pending" @click="run(refresh)">刷新</button>
        </div>
        <RouterLink v-for="org in account.organizations" :key="org.id" class="org row"
          :to="{ query: { org: org.id } }" @click="openForm('')">
          <strong>{{ org.name }}</strong><small class="muted">{{ org.roles.join('、') || '成员' }}</small>
        </RouterLink>
        <p v-if="!account.organizations.length" class="org muted">还没有加入{{ group }}。</p>
      </div>
      <div class="row org-actions">
        <button class="btn" @click="openForm('加入')">加入{{ group }}</button>
        <button class="btn primary" @click="openForm('创建')">创建{{ group }}</button>
      </div>
      <form v-if="operation" @submit.prevent="manage">
        <label>{{ operation === '创建' ? group + '名称' : formal ? '身份码' : '班级码' }}
          <input v-model.trim="value" required autocomplete="off">
        </label>
        <button class="btn primary" :disabled="pending || !value">{{ operation === '创建' ? '确认创建' : formal ? '提交入团申请' : '确认加入' }}</button>
        <button class="link" type="button" :disabled="pending" @click="openForm('')">取消</button>
      </form>
    </section>
    <template v-else>
      <h1>{{ applying ? '申请标注账号' : formal ? '登录正式标注系统' : '登录教学系统' }}</h1>
      <form @submit.prevent="submit">
        <label v-if="applying">姓名
          <input v-model.trim="name" autocomplete="name" required>
        </label>
        <label>邮箱
          <input v-model.trim="email" type="email" autocomplete="username" required>
        </label>
        <label v-if="applying">单位
          <input v-model.trim="unit" autocomplete="organization" required>
        </label>
        <label v-else>密码
          <input v-model="password" type="password" autocomplete="current-password" required>
        </label>
        <button class="btn primary" :disabled="pending">
          {{ pending ? '请稍候…' : applying ? '提交申请' : '登录' }}
        </button>
      </form>
      <div v-if="formal" class="box row secondary">
        {{ applying ? '已有账号？' : '还没有账号？' }}
        <button type="button" class="link" :disabled="pending" @click="toggleForm">
          {{ applying ? '返回登录' : '申请注册' }}
        </button>
      </div>
    </template>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="notice" role="status">{{ notice }}</p>
  </main>
</template>
