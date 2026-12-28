import { createRouter, createWebHashHistory } from 'vue-router'
import EntryPage from '../pages/EntryPage.vue'
import AccountPage from '../pages/AccountPage.vue'

const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: '/', component: EntryPage },
    { path: '/:system(formal|teaching)', component: AccountPage, props: true },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})
if (import.meta.env.DEV || import.meta.env.MODE === 'showcase') {
  router.addRoute({ path: '/demo/workbench', component: () => import('../demo/EditorDemo.vue'), meta: { demo: true } })
  router.addRoute({ path: '/demo', component: () => import('../demo/Workspace.vue'), meta: { demo: true } })
}

export default router
