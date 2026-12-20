<script setup>
import { ArrowRight, BookOpen, ChevronRight, GraduationCap, Layers, Users } from '@lucide/vue'
const showDemo = import.meta.env.DEV || import.meta.env.MODE === 'showcase'
</script>

<template>
  <main class="centered">
    <div class="titlebar"><h1>工作区</h1>
      <RouterLink v-if="showDemo" to="/demo" class="btn">查看交互示例 <ArrowRight /></RouterLink>
    </div>
    <div class="split">
      <section class="box">
        <h2 class="box-head"><Layers />选择系统</h2>
        <RouterLink to="/formal" class="system-row">
          <BookOpen />
          <div><strong>正式标注</strong><p>进入研究团体，领取文书、标注论证关系或比对定稿。</p></div>
          <ChevronRight />
        </RouterLink>
        <RouterLink to="/teaching" class="system-row">
          <GraduationCap />
          <div><strong>教学练习</strong><p>进入班级，布置练习、提交作答或查看已公布的答案。</p></div>
          <ChevronRight />
        </RouterLink>
      </section>
      <aside class="about">
        <h2><Users />账号与身份</h2>
        <p>两个系统分别登录。标注权限由团体管理员分配，班级成员使用教学账号。</p>
        <RouterLink to="/formal" class="link">前往正式标注 <ArrowRight /></RouterLink>
      </aside>
    </div>
  </main>
</template>
