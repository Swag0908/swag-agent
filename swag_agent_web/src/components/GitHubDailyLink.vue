<script setup>
import { onMounted, onBeforeUnmount, ref } from 'vue'
import { useRouter } from 'vue-router'
import { getDailyPanel } from '../api/githubDaily'

const router = useRouter()
const unread = ref(0)
let timer
async function refresh() {
  try { unread.value = (await getDailyPanel())?.unreadCount || 0 } catch { /* 入口保持可用，错误在日报页说明。 */ }
}
onMounted(() => {
  refresh()
  timer = window.setInterval(refresh, 60000)
  window.addEventListener('github-daily-updated', refresh)
})
onBeforeUnmount(() => {
  window.clearInterval(timer)
  window.removeEventListener('github-daily-updated', refresh)
})
</script>

<template>
  <button type="button" @click="router.push({ name: 'github-daily' })">
    <span>GitHub 日报</span>
    <span v-if="unread" class="daily-unread" :aria-label="`${unread} 篇未读`">{{ unread > 99 ? '99+' : unread }}</span>
  </button>
</template>

<style scoped>
.daily-unread { display: inline-flex; align-items: center; justify-content: center; min-width: 20px; height: 20px; padding: 0 5px; margin-left: 6px; border-radius: 10px; background: var(--accent-soft); color: var(--accent); font-size: 11px; font-weight: 700; }
</style>
