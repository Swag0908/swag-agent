import { api } from './http'

export function uploadAttachments(entries) {
  const form = new FormData()
  for (const { file, relativePath } of entries) {
    form.append('files', file, file.name)
    form.append('relativePaths', relativePath)
  }
  return api('/attachments', { method: 'POST', body: form, timeoutMs: 120_000 })
}

export function deleteAttachment(id) {
  return api(`/attachments/${id}`, { method: 'DELETE' })
}
