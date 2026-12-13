<script setup>
import { onMounted, ref } from 'vue'
import { currentSession, login, logout, register } from '../api/session.js'

const { system } = defineProps({ system: String })
const formal = system === 'formal'
const group = formal ? '团体' : '班级'
const account = ref(null)
const selected = ref(null)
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
    error.value = cause instanceof TypeError ? '无法连接服务器，请检查网络。' : cause.message
  } finally {
    pending.value = false
  }
}

onMounted(() => run(async () => {
  account.value = await currentSession(system)
}))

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
    selected.value = null
    account.value = null
  })
}
</script>

<template>
  <main class="account">
    <section v-if="account" class="org-box">
      <h1>选择{{ group }}</h1>
      <div class="row">
        <span>{{ account.name }}</span>
        <button class="link" :disabled="pending" @click="signOut">退出登录</button>
      </div>
      <p v-if="!account.organizations.length">还没有加入任何{{ group }}。</p>
      <ul v-else>
        <li v-for="org in account.organizations" :key="org.id">
          <button class="org row" :aria-pressed="selected === org" @click="selected = org">
            <span>{{ org.name }}</span>
            <span v-if="selected === org">已选择</span>
          </button>
        </li>
      </ul>
      <p v-if="selected">当前身份：{{ selected.roles.join('、') }}</p>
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
