import { api } from './http'

export const getDailyPanel = () => api('/github-daily', { timeoutMs: 15000 })
export const setDailySubscription = (enabled) => api('/github-daily/subscription', { method: 'PUT', body: { enabled }, timeoutMs: 15000 })
export const generateDaily = () => api('/github-daily/generate', { method: 'POST', timeoutMs: 15000 })
export const listDailyReports = (page = 1, day = '') => api(`/github-daily/reports?page=${page}${day ? `&day=${encodeURIComponent(day)}` : ''}`, { timeoutMs: 15000 })
export const getDailyReport = (day) => api(`/github-daily/reports/${encodeURIComponent(day)}`, { timeoutMs: 15000 })
export const readDailyReport = (day) => api(`/github-daily/reports/${encodeURIComponent(day)}/read`, { method: 'PUT', timeoutMs: 15000 })
