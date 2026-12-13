<template>
  <main class="container">
    <header class="masthead">
      <RouterLink class="brand" to="/">
        <span class="mark" aria-hidden="true">论</span>
        法律论证标注与教学支持系统
      </RouterLink>
      <RouterLink v-if="$route.path !== '/'" class="back" to="/">← 返回系统选择</RouterLink>
    </header>

    <RouterView :key="$route.path" />
  </main>
</template>
