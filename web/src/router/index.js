import { createRouter, createWebHashHistory } from 'vue-router'
import EntryPage from '../pages/EntryPage.vue'
import AccountPage from '../pages/AccountPage.vue'

export default createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: '/', component: EntryPage },
    { path: '/:system(formal|teaching)', component: AccountPage, props: true },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})
