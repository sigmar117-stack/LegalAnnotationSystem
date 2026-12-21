<script setup>
import { BookOpen, GraduationCap, LayoutGrid, Scale } from '@lucide/vue'
</script>

<template>
  <header v-if="!$route.meta.demo" class="site-head">
    <div class="top">
      <RouterLink class="brand" to="/">
        <span class="logo"><Scale /></span>
        法律论证标注与教学支持系统
      </RouterLink>
    </div>
    <nav class="tabs" aria-label="系统">
      <RouterLink to="/"><LayoutGrid />工作区</RouterLink>
      <RouterLink to="/formal"><BookOpen />正式标注</RouterLink>
      <RouterLink to="/teaching"><GraduationCap />教学练习</RouterLink>
    </nav>
  </header>
  <RouterView :key="$route.path" />
</template>
