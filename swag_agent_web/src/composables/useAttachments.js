import { ref } from 'vue'
import { deleteAttachment, uploadAttachments } from '../api/attachments'

const MAX_FILES = 20
const MIB = 1024 * 1024
const MAX_FILE_MIB = 5
const MAX_FILE_BYTES = MAX_FILE_MIB * MIB
const MAX_REQUEST_BYTES = 100 * MIB
const SKIP_DIRS = new Set([
  'node_modules', 'dist', 'build', 'target', 'coverage', 'vendor'
])

// Match AttachmentTextExtractor. The server still validates the actual contents.
const TEXT_EXTENSIONS = new Set((
  'txt text md markdown mdx rst log out json jsonl ndjson csv tsv yaml yml toml ' +
  'xml html htm css scss sass less js mjs cjs jsx ts tsx vue svelte astro ' +
  'java kt kts groovy scala py pyi rb go rs c h cc cpp cxx hpp hh cs fs swift m mm php ' +
  'sh bash zsh fish ps1 bat cmd sql properties conf config ini cfg gradle patch diff tex ' +
  'proto graphql gql sol lua pl r dart ex exs erl clj cljs hs ml nim zig tf hcl srt vtt'
).split(' '))
const TEXT_NAMES = new Set([
  'dockerfile', 'makefile', 'readme', 'license', 'procfile',
  'gemfile', 'rakefile', 'justfile', 'pom', 'build'
])
const SECRET_NAMES = new Set(['id_rsa', 'id_ed25519', 'id_ecdsa', 'credentials'])
const SECRET_EXTENSIONS = new Set('pem key p12 pfx jks keystore crt cer der kdbx gpg asc env'.split(' '))

function skipDirectory(name) {
  return name.startsWith('.') || SKIP_DIRS.has(name.toLowerCase())
}

function fileEntry(file, relativePath = file.webkitRelativePath || file.name) {
  return { file, relativePath }
}

function validationError(file) {
  const name = file.name.toLowerCase()
  const dot = name.lastIndexOf('.')
  const extension = dot > 0 ? name.slice(dot + 1) : ''
  if (name.startsWith('.') || SECRET_NAMES.has(name) || SECRET_EXTENSIONS.has(extension)) {
    return '不接受隐藏文件、密钥或证书'
  }
  if (!(extension ? TEXT_EXTENSIONS.has(extension) : TEXT_NAMES.has(name))) {
    return '仅支持文本类文件，图片、PDF、Word、Excel 和压缩包无法上传'
  }
  if (!file.size) return '文件为空'
  if (file.size > MAX_FILE_BYTES) return `文件超过 ${MAX_FILE_MIB} MiB 上限`
  return ''
}

async function* walkEntry(entry, parent = '') {
  if (entry.isDirectory && skipDirectory(entry.name)) return
  const path = parent ? `${parent}/${entry.name}` : entry.name
  try {
    if (entry.isFile) {
      const file = await new Promise((resolve, reject) => entry.file(resolve, reject))
      yield fileEntry(file, path)
    } else if (entry.isDirectory) {
      const reader = entry.createReader()
      while (true) {
        const batch = await new Promise((resolve, reject) => reader.readEntries(resolve, reject))
        if (!batch.length) break
        for (const child of batch) yield* walkEntry(child, path)
      }
    }
  } catch {
    yield { relativePath: path, error: '无法读取文件或文件夹' }
  }
}

export function isFileDrag(transfer) {
  return Array.from(transfer?.types ?? []).includes('Files') || Boolean(transfer?.files?.length)
}

export function isLargePaste(text) {
  return text.length >= 3000 || text.split(/\r\n|\r|\n/, 30).length === 30
}

export function formatAttachmentSize(bytes) {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < MIB) return `${(bytes / 1024).toFixed(1)} KiB`
  return `${(bytes / MIB).toFixed(1)} MiB`
}

async function discard(items) {
  await Promise.all(items.map(async ({ id }) => {
    try {
      await deleteAttachment(id)
    } catch (error) {
      console.warn('清理聊天附件失败', id, error)
    }
  }))
}

export function useAttachments() {
  const attachments = ref([])
  const uploading = ref(false)
  const errors = ref([])
  let draft = { sending: false }

  function reportError(message) {
    errors.value = [message]
  }

  async function uploadEntries(entries) {
    if (uploading.value || draft.sending) return
    const current = draft
    uploading.value = true
    errors.value = []
    try {
      await collectAndUpload(entries, current)
    } finally {
      if (draft === current) uploading.value = false
    }
  }

  async function collectAndUpload(entries, current) {
    const accepted = []
    const failures = []
    let totalBytes = 0
    let inspected = 0
    try {
      for await (const entry of entries) {
        if (draft !== current) return
        if (++inspected > MAX_FILES || attachments.value.length + accepted.length >= MAX_FILES) {
          failures.push(`每轮最多添加 ${MAX_FILES} 个附件`)
          break
        }
        const reason = entry.error || validationError(entry.file)
        if (reason) {
          failures.push(`${entry.relativePath}：${reason}`)
          continue
        }
        if (totalBytes + entry.file.size >= MAX_REQUEST_BYTES) {
          failures.push(`${entry.relativePath}：超出单次上传 100 MiB 总大小上限`)
          continue
        }
        totalBytes += entry.file.size
        accepted.push(entry)
      }
    } catch (error) {
      failures.push(`读取文件失败：${error?.message || '无法访问文件或文件夹'}`)
    }
    if (draft !== current) return

    try {
      if (accepted.length) {
        const result = await uploadAttachments(accepted)
        const uploaded = result.attachments ?? []
        if (draft !== current) {
          await discard(uploaded)
          return
        }
        attachments.value.push(...uploaded)
        failures.push(...(result.failures ?? []).map(({ name, message }) => `${name}：${message}`))
      } else if (!failures.length) {
        failures.push('没有找到可添加的文件')
      }
    } catch (error) {
      failures.push(error?.message || '附件上传失败')
    }
    if (draft === current) errors.value = failures
  }

  function addFiles(files) {
    function* entries() {
      for (const file of files) {
        const entry = fileEntry(file)
        if (!entry.relativePath.split('/').slice(0, -1).some(skipDirectory)) yield entry
      }
    }
    return uploadEntries(entries())
  }

  function addPastedText(text) {
    const stamp = new Date().toISOString().slice(0, 19).replaceAll(':', '-')
    return addFiles([new File([text], `粘贴文本-${stamp}.txt`, { type: 'text/plain' })])
  }

  function addDrop(transfer) {
    // Capture entry handles before the drop event ends and the drag data becomes protected.
    const items = Array.from(transfer.items ?? []).filter((item) => item.kind === 'file')
    const roots = items.map((item) => {
      const entry = item.webkitGetAsEntry?.()
      return entry || item.getAsFile?.()
    }).filter(Boolean)
    if (!roots.length) return addFiles(Array.from(transfer.files ?? []))

    return uploadEntries((async function* () {
      for (const root of roots) {
        if (root instanceof File) yield fileEntry(root)
        else yield* walkEntry(root)
      }
    })())
  }

  function remove(item) {
    attachments.value = attachments.value.filter(({ id }) => id !== item.id)
    return discard([item])
  }

  async function sendWithAttachments(send) {
    const current = draft
    const submitted = attachments.value
    let retry = submitted
    current.sending = true
    attachments.value = []
    errors.value = []
    try {
      const result = await send(submitted)
      if (draft !== current) return
      if (result.ok) {
        retry = []
      } else if (result.error?.status === 400) {
        const reupload = result.error.message.match(
          /(附件不存在或已过期|附件已截断或超过当前大小上限)，请重新上传(?:：\[([\d,\s]+)\])?/
        )
        if (reupload) {
          const ids = new Set(reupload[2]?.match(/\d+/g) ?? submitted.map(({ id }) => String(id)))
          retry = submitted.filter(({ id }) => !ids.has(String(id)))
          const reason = reupload[1] === '附件不存在或已过期' ? '附件已过期' : reupload[1]
          reportError(`${reason}，请重新上传`)
        }
      }
      return result
    } finally {
      if (draft === current) attachments.value = retry
      current.sending = false
    }
  }

  function reset() {
    // 正在发送的附件已离开草稿，交由后端按保留期限清理。
    const pending = attachments.value
    draft = { sending: false }
    attachments.value = []
    errors.value = []
    uploading.value = false
    return discard(pending)
  }

  return {
    attachments, uploading, errors, addFiles, addDrop, addPastedText,
    reportError, remove, sendWithAttachments, reset
  }
}
