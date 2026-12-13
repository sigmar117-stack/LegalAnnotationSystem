<script setup>
defineProps({ task: Object })
</script>

<template>
  <main class="centered">
    <div class="titlebar"><h1>{{ task.title }}</h1><RouterLink class="btn" :to="{ query: { tab: $route.query.tab } }">返回列表</RouterLink></div>
    <p v-for="line in task.lines" :key="line">{{ line }}</p>
  </main>
</template>
