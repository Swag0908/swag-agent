<script setup>
import { computed, onMounted, onBeforeUnmount, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { marked, Renderer } from 'marked'
import DOMPurify from 'dompurify'
import { currentTheme, applyTheme } from '../theme'
import { getDailyPanel, setDailySubscription, generateDaily, listDailyReports, getDailyReport, readDailyReport } from '../api/githubDaily'

const router = useRouter()
const route = useRoute()
const panel = ref(null)
const history = ref({ items: [], total: 0, pageSize: 20 })
const page = ref(1)
const dayFilter = ref('')
const activeDate = ref(typeof route.query.date === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(route.query.date) ? route.query.date : '')
const selected = ref(null)
const loading = ref(true)
const busy = ref(false)
const error = ref('')
const notice = ref('')
const theme = ref(currentTheme())
let timer
let refreshing = false
let selection = 0
const labels = { pending: '等待生成', running: '生成中', ready: '已完成', brief: '简报', failed: '失败' }
const today = computed(() => panel.value?.today)
const complete = (report) => ['ready', 'brief'].includes(report?.status)
const inProgress = computed(() => ['running', 'pending'].includes(today.value?.status))
const canGenerate = computed(() => {
  if (!panel.value?.enabled || inProgress.value || complete(today.value)) return false
  const parts = new Intl.DateTimeFormat('en-GB', { timeZone: 'Asia/Shanghai', hour: '2-digit', hourCycle: 'h23' }).formatToParts(panel.value.serverTimeMs)
  const hour = Number(parts.find((part) => part.type === 'hour')?.value)
  if (hour >= 23 || (today.value?.status === 'failed' && hour < 9)) return false
  return !today.value?.nextAttemptAtMs || today.value.nextAttemptAtMs <= panel.value.serverTimeMs
})
const renderer = new Renderer()
renderer.html = () => ''
const rendered = computed(() => DOMPurify.sanitize(marked.parse(selected.value?.content || '', { gfm: true, breaks: true, renderer }), {
  FORBID_TAGS: ['img', 'svg', 'math', 'style', 'form', 'iframe'],
  ALLOWED_URI_REGEXP: /^https:\/\//i
}))
function formatTime(value) {
  if (!value) return '—'
  return new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', dateStyle: 'short', timeStyle: 'short', hour12: false }).format(new Date(value))
}
function notifyUpdated() { window.dispatchEvent(new Event('github-daily-updated')) }
function toggleTheme() {
  theme.value = theme.value === 'dark' ? 'light' : 'dark'
  applyTheme(theme.value)
}
async function openReport(day) {
  const request = ++selection
  activeDate.value = day
  selected.value = null
  router.replace({ name: 'github-daily', query: { date: day } })
  try {
    const detail = await getDailyReport(day)
    if (request !== selection) return
    selected.value = detail
    await markVisibleRead()
  } catch (e) { if (request === selection) error.value = e.message }
}
async function markVisibleRead() {
  const detail = selected.value
  if (!detail?.unread || !complete(detail)) return
  await readDailyReport(detail.date)
  detail.unread = false
  const item = history.value.items.find((report) => report.date === detail.date)
  if (item) item.unread = false
  if (panel.value?.today?.date === detail.date) panel.value.today.unread = false
  if (panel.value) panel.value.unreadCount = Math.max(0, panel.value.unreadCount - 1)
  notifyUpdated()
}
async function refresh(quiet = false) {
  if (refreshing) return
  refreshing = true
  if (!quiet) loading.value = true
  try {
    panel.value = await getDailyPanel()
    if (!panel.value.available) return
    history.value = await listDailyReports(page.value, dayFilter.value)
    if (activeDate.value) {
      const day = activeDate.value
      const request = selection
      const detail = await getDailyReport(day)
      if (day === activeDate.value && request === selection) { selected.value = detail; await markVisibleRead() }
    } else if (history.value.items.length) {
      await openReport(history.value.items[0].date)
    }
  } catch (e) { error.value = e.message }
  finally { loading.value = false; refreshing = false }
}
async function toggleSubscription() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    panel.value = await setDailySubscription(!panel.value.enabled)
    notice.value = panel.value.enabled ? '已开启每日总结' : '已暂停，历史日报继续保留'
    notifyUpdated()
    await refresh(true)
  } catch (e) { error.value = e.message }
  finally { busy.value = false }
}
async function generate() {
  if (busy.value || !canGenerate.value) return
  busy.value = true
  error.value = ''
  try {
    panel.value = await generateDaily()
    notice.value = '任务已提交，完成后此页会自动更新'
    await refresh(true)
  } catch (e) { error.value = e.message }
  finally { busy.value = false }
}
async function copy() {
  try { await navigator.clipboard.writeText(selected.value.content); notice.value = '已复制 Markdown' }
  catch { error.value = '复制失败，请选中正文手动复制' }
}
function filterChanged() { page.value = 1; error.value = ''; refresh() }
function changePage(delta) { page.value += delta; refresh() }
onMounted(() => { refresh(); timer = window.setInterval(() => refresh(true), 15000) })
onBeforeUnmount(() => { selection++; window.clearInterval(timer) })
</script>

<template>
  <div class="app daily-app">
    <header class="topbar">
      <div class="brand daily-brand"><span class="daily-mark" aria-hidden="true">⌘</span><div class="brand-text"><span class="brand-name">GitHub 日报</span><span class="brand-tag">每天一个，了解值得关注的开源项目</span></div></div>
      <div class="topbar-actions"><button class="nav-btn" @click="toggleTheme">{{ theme === 'dark' ? '浅色模式' : '深色模式' }}</button><button class="nav-btn" @click="router.push({ name: 'chat' })">返回聊天</button></div>
    </header>
    <main class="daily-main">
      <section class="daily-intro">
        <div><div class="daily-eyebrow">OPEN SOURCE / DAILY PICK</div><h1>每日一份开源灵感</h1><p>北京时间 09:00，聚焦采集时 GitHub Trending 日榜第 1 名。用中文读懂它的价值与上手方式。</p></div>
        <div class="daily-subscription" v-if="panel?.available"><span class="daily-state" :class="{ enabled: panel.enabled }">{{ panel.enabled ? '每日总结已开启' : '尚未订阅' }}</span><button class="daily-primary" :disabled="busy" @click="toggleSubscription">{{ busy ? '处理中…' : panel.enabled ? '暂停每日总结' : '开启每日总结' }}</button><small v-if="panel.nextRunAt">下次计划：{{ formatTime(panel.nextRunAt) }}（北京时间）</small><small v-else>开启后自动生成，无需保持页面在线</small></div>
      </section>
      <p v-if="error" role="alert" class="daily-alert">{{ error }} <button @click="error = ''; refresh()">重新加载</button></p>
      <p v-if="notice" role="status" class="daily-notice">{{ notice }}</p>
      <section v-if="panel && !panel.available" class="daily-empty"><h2>日报尚未启用</h2><p>{{ panel.reason }}</p></section>
      <p v-else-if="loading && !panel" class="daily-empty" role="status">正在加载日报…</p>
      <template v-else-if="panel?.available">
        <section class="daily-today" aria-label="今日状态">
          <div><span class="daily-eyebrow">{{ panel.todayDate }} · TODAY</span><h2>{{ today?.repo || (panel.enabled ? '等待今天的热门项目' : '开启订阅，开始发现') }}</h2><p>{{ today?.summary || '每天精选一个榜首项目，保留可追溯的来源与历史记录。' }}</p><p v-if="today?.error" class="daily-error-text">{{ today.error }}</p><small v-if="today?.nextAttemptAtMs && today.status === 'failed'">最早可重试时间：{{ formatTime(today.nextAttemptAtMs) }} · 以剩余次数及执行窗口为准</small></div>
          <div class="daily-today-actions"><span class="daily-status" :class="today?.status">{{ labels[today?.status] || '未生成' }}</span><button v-if="complete(today)" class="daily-primary" @click="openReport(today.date)">阅读今日日报</button><button v-else class="daily-primary" :disabled="busy || !canGenerate" @click="generate">{{ inProgress ? '正在生成…' : today?.status === 'failed' ? '重试今日总结' : '生成今日总结' }}</button><small v-if="today?.status === 'failed'">剩余人工重试 {{ today.manualRetriesRemaining }} 次</small></div>
        </section>
        <div class="daily-workspace">
          <aside class="daily-history" aria-label="日报历史">
            <div class="daily-history-head"><h2>历史日报 <span>{{ history.total }}</span></h2><span>{{ panel.unreadCount }} 未读</span></div>
            <label class="daily-filter">按日期查看<input v-model="dayFilter" type="date" @change="filterChanged" /></label>
            <button v-if="dayFilter" class="daily-text-button" @click="dayFilter = ''; filterChanged()">清除筛选</button>
            <p v-if="!history.items.length" class="daily-list-empty">{{ dayFilter ? '这一天暂无日报' : panel.enabled ? '第一份日报生成后，会出现在这里。' : '开启每日总结后，日报将按日期保存在这里。' }}</p>
            <button v-for="report in history.items" :key="report.date" class="daily-history-item" :class="{ selected: activeDate === report.date }" @click="openReport(report.date)"><span class="daily-row-date">{{ report.date }}<span v-if="report.unread" class="daily-dot" title="未读"></span><span class="daily-status" :class="report.status">{{ labels[report.status] }}</span></span><strong>{{ report.repo || '等待确认榜首' }}</strong><span class="daily-history-summary">{{ report.summary || report.error || '任务已安排，等待生成' }}</span></button>
            <div v-if="history.total > history.pageSize" class="daily-pagination"><button :disabled="page === 1 || loading" @click="changePage(-1)">上一页</button><span>{{ page }} / {{ Math.ceil(history.total / history.pageSize) }}</span><button :disabled="page * history.pageSize >= history.total || loading" @click="changePage(1)">下一页</button></div>
          </aside>
          <article class="daily-article" aria-label="日报详情" :aria-busy="activeDate && !selected">
            <template v-if="selected"><div class="daily-article-toolbar"><span>{{ selected.date }} · {{ labels[selected.status] }}</span><button v-if="selected.content" class="daily-text-button" @click="copy">复制 Markdown</button></div><div v-if="selected.content" class="markdown daily-content" v-html="rendered"></div><div v-else class="daily-empty"><h2>{{ labels[selected.status] }}</h2><p>{{ selected.error || '任务完成后会自动更新，你可以稍后回来阅读。' }}</p></div></template>
            <div v-else class="daily-empty"><span class="daily-empty-icon" aria-hidden="true">↗</span><h2>{{ activeDate ? '正在读取日报' : '从一个好项目开始' }}</h2><p>选择左侧日报，查看项目介绍、上手方式与原始来源。</p></div>
          </article>
        </div>
      </template>
    </main>
  </div>
</template>

<style scoped>
.daily-main { overflow: auto; flex: 1; padding: 34px max(24px, calc((100vw - 1320px) / 2)); position: relative; }
.daily-brand { min-width: 0; }.daily-mark { color: var(--accent); font-size: 30px; padding-right: 12px; }
.daily-intro { display: flex; justify-content: space-between; gap: 32px; align-items: center; margin-bottom: 30px; }
.daily-eyebrow { color: var(--accent); font: 10px var(--font-mono); letter-spacing: 2px; }
.daily-intro h1 { font-size: clamp(25px, 3vw, 36px); letter-spacing: -1px; margin: 12px 0; font-weight: 600; }
.daily-intro p, .daily-today p { color: var(--text-2); line-height: 1.8; font-size: 13px; max-width: 680px; }
.daily-subscription { min-width: 230px; display: flex; flex-direction: column; align-items: flex-end; gap: 10px; }
.daily-state { font-size: 12px; color: var(--text-muted); }.daily-state.enabled { color: var(--accent); }
small { color: var(--text-muted); font-size: 11px; line-height: 1.7; }
.daily-primary { border: 1px solid var(--accent-ring); background: var(--accent-soft); color: var(--accent); padding: 10px 16px; border-radius: 8px; font-size: 12px; white-space: nowrap; }
button:disabled { cursor: default; opacity: .45; }button:focus-visible, input:focus-visible { outline: 2px solid var(--accent); outline-offset: 3px; }
.daily-today { display: flex; justify-content: space-between; align-items: center; gap: 24px; padding: 24px; background: var(--surface); border: 1px solid var(--border); border-radius: 14px; margin-bottom: 24px; }
.daily-today h2 { font-size: 19px; margin: 10px 0 6px; overflow-wrap: anywhere; }.daily-today-actions { display: flex; flex-direction: column; align-items: flex-end; gap: 12px; }
.daily-status { display: inline-flex; font-size: 10px; color: var(--text-muted); padding: 3px 7px; border: 1px solid var(--border); border-radius: 5px; white-space: nowrap; }.daily-status.ready { color: var(--accent); border-color: var(--accent-ring); }.daily-status.failed, .daily-error-text { color: var(--danger) !important; }.daily-status.brief { color: var(--accent-2); }.daily-status.running, .daily-status.pending { color: var(--text-2); }
.daily-alert, .daily-notice { padding: 12px 16px; border-radius: 8px; font-size: 13px; margin-bottom: 20px; line-height: 1.7; }.daily-alert { color: var(--danger); border: 1px solid var(--danger); }.daily-alert button { text-decoration: underline; margin-left: 8px; }.daily-notice { background: var(--accent-soft); color: var(--accent); }
.daily-workspace { display: grid; grid-template-columns: 285px minmax(0, 1fr); border: 1px solid var(--border); border-radius: 14px; background: var(--surface); overflow: hidden; min-height: 460px; }
.daily-history { border-right: 1px solid var(--border); padding: 18px 14px; }.daily-history-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 18px; }.daily-history-head h2 { font-size: 13px; }.daily-history-head span { font-size: 11px; color: var(--text-muted); }.daily-history-head h2 span { margin-left: 6px; }
.daily-filter { display: flex; justify-content: space-between; align-items: center; font-size: 11px; color: var(--text-muted); gap: 8px; padding-bottom: 16px; }.daily-filter input { background: var(--bg-2); color: var(--text-2); border: 1px solid var(--border); border-radius: 6px; padding: 6px; font-family: inherit; min-width: 0; }
.daily-history-item { width: 100%; display: flex; flex-direction: column; gap: 8px; text-align: left; padding: 14px 12px; border: 1px solid transparent; border-radius: 9px; margin-top: 6px; }.daily-history-item:hover { background: var(--surface-2); }.daily-history-item.selected { background: var(--accent-soft); border-color: var(--accent-ring); }.daily-row-date { display: flex; align-items: center; gap: 7px; font: 11px var(--font-mono); color: var(--text-muted); }.daily-row-date .daily-status { margin-left: auto; }.daily-history-item strong { font-size: 13px; font-weight: 500; overflow-wrap: anywhere; }.daily-history-summary { color: var(--text-muted); font-size: 11px; line-height: 1.7; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }.daily-dot { width: 5px; height: 5px; border-radius: 50%; background: var(--accent); }
.daily-article { min-width: 0; }.daily-article-toolbar { padding: 16px 28px; display: flex; justify-content: space-between; align-items: center; gap: 12px; border-bottom: 1px solid var(--border); font-size: 11px; color: var(--text-muted); }.daily-text-button { color: var(--accent); font-size: 11px; }.daily-content { padding: 26px 32px; font-size: 14px; line-height: 1.85; overflow-wrap: anywhere; }.daily-empty { text-align: center; padding: 70px 24px; color: var(--text-muted); }.daily-empty h2 { font-size: 19px; color: var(--text-2); margin: 18px 0 12px; font-weight: 500; }.daily-empty p { font-size: 13px; line-height: 1.8; }.daily-empty-icon { font-size: 40px; color: var(--accent); }.daily-list-empty { color: var(--text-muted); font-size: 12px; padding: 22px 10px; line-height: 1.8; }.daily-pagination { display: flex; justify-content: space-between; align-items: center; margin-top: 20px; font-size: 11px; color: var(--text-muted); gap: 8px; }
@media (max-width: 760px) { .daily-main { padding: 22px 16px; }.daily-intro { flex-direction: column; align-items: flex-start; gap: 20px; }.daily-subscription { align-items: flex-start; }.daily-today { flex-direction: column; align-items: flex-start; padding: 18px; }.daily-today-actions { flex-direction: row; flex-wrap: wrap; align-items: center; }.daily-workspace { grid-template-columns: minmax(0, 1fr); }.daily-history { border-right: none; border-bottom: 1px solid var(--border); max-height: 360px; overflow: auto; }.daily-content { padding: 20px; }.daily-article-toolbar { padding: 14px 20px; }.daily-brand .brand-tag { display: none; }.daily-mark { font-size: 23px; padding-right: 6px; }.daily-app .topbar { padding-left: 16px; padding-right: 16px; }.daily-app .topbar-actions { gap: 8px; }.daily-app .brand-name { font-size: 15px; } }
</style>
