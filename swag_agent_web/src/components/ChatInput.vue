<script setup>
import { ref, watch } from 'vue'
import { formatAttachmentSize, isLargePaste } from '../composables/useAttachments'
import { useSkillMentions } from '../composables/useSkillMentions'

const props = defineProps({
  sending: Boolean,
  uploading: Boolean,
  disabled: Boolean,
  attachments: { type: Array, default: () => [] },
  errors: { type: Array, default: () => [] }
})
const emit = defineEmits(['send', 'stop', 'files-selected', 'text-pasted', 'remove-attachment', 'attach-error'])
const text = defineModel({ type: String, required: true })
const ta = ref(null)
const fileInput = ref(null)
const folderInput = ref(null)
const supportsFolderPicker = 'webkitdirectory' in document.createElement('input')
const {
  menu: skillMenu, listId: skillListId, optionId: skillOptionId,
  update: updateMentions, close: closeMentions, choose: chooseSkill, handleKeydown: handleMentionKey
} = useSkillMentions(text, ta)

function autosize() {
  const el = ta.value
  if (!el) return
  el.style.height = 'auto'
  el.style.height = Math.min(el.scrollHeight, 180) + 'px'
}

watch(text, autosize, { flush: 'post' })
watch(() => props.sending || props.disabled, (locked) => {
  if (locked) closeMentions()
})

function updateSkillMenu(event) {
  if (!props.sending && !props.disabled && !event.isComposing) updateMentions()
}

function submit() {
  if (props.sending) {
    emit('stop')
    return
  }
  const value = text.value.trim()
  if (props.disabled || props.uploading || (!value && !props.attachments.length)) return
  emit('send', value || '请阅读并分析我上传的附件。')
}

function onKeydown(event) {
  if (event.isComposing || event.keyCode === 229 || handleMentionKey(event)) return
  if (event.key === 'Enter' && !event.shiftKey) {
    event.preventDefault()
    submit()
  }
}

function onFilePick(event) {
  const files = Array.from(event.target.files ?? [])
  event.target.value = ''
  if (files.length) emit('files-selected', files)
}

function onPaste(event) {
  const clipboard = event.clipboardData
  if (!clipboard) return

  const files = Array.from(clipboard.files ?? [])
  const items = Array.from(clipboard.items ?? []).filter((item) => item.kind === 'file')
  const hasDirectory = items.some((item) => item.webkitGetAsEntry?.()?.isDirectory)
  if (hasDirectory || (!files.length && Array.from(clipboard.types ?? []).includes('Files'))) {
    event.preventDefault()
    emit('attach-error', '浏览器无法读取剪贴板中的文件夹，请把文件夹拖进聊天区或点击“选择文件夹”。')
    return
  }
  if (files.length) {
    event.preventDefault()
    emit('files-selected', files)
    return
  }

  const plain = clipboard.getData('text/plain')
  if (isLargePaste(plain)) {
    event.preventDefault()
    emit('text-pasted', plain)
  }
}

function shortName(name) {
  const characters = Array.from(name)
  if (characters.length <= 24) return name
  return `${characters.slice(0, 11).join('')}…${characters.slice(-12).join('')}`
}

defineExpose({ focus: () => ta.value?.focus() })
</script>

<template>
  <div class="composer-box">
    <div v-if="skillMenu" class="skill-mention-menu">
      <div class="skill-mention-heading">选择技能</div>
      <p v-if="skillMenu.status === 'loading'" class="skill-mention-status" role="status">正在加载技能…</p>
      <p v-else-if="skillMenu.status === 'error'" class="skill-mention-status" role="status">加载失败，重新输入 @ 重试</p>
      <p v-else-if="!skillMenu.options.length" class="skill-mention-status" role="status">没有可用的匹配技能</p>
      <div v-else :id="skillListId" role="listbox" aria-label="可用技能">
        <button
          v-for="(skill, index) in skillMenu.options"
          :id="skillOptionId(index)"
          :key="skill.name"
          type="button"
          tabindex="-1"
          role="option"
          class="skill-mention-option"
          :aria-selected="index === skillMenu.activeIndex"
          @mousedown.prevent
          @click="chooseSkill(skill)"
        >
          <span class="skill-mention-name">@{{ skill.name }}</span>
          <span v-if="skill.description" class="skill-mention-description">{{ skill.description }}</span>
        </button>
      </div>
    </div>
    <div v-if="attachments.length || uploading" class="attachment-strip" aria-label="本轮附件">
      <span
        v-for="item in attachments"
        :key="item.id"
        class="attachment-chip"
        :title="item.name"
      >
        <span class="chip-name" :aria-label="item.name">{{ shortName(item.name) }}</span>
        <span class="chip-meta">{{ formatAttachmentSize(item.sizeBytes) }}</span>
        <span
          v-if="item.truncated"
          class="chip-truncated"
          title="此附件由旧版截断，请重新上传原文件"
        >需重新上传</span>
        <button
          type="button"
          class="attach-btn chip-remove"
          :aria-label="`移除附件 ${item.name}`"
          title="移除附件"
          :disabled="sending"
          @click="emit('remove-attachment', item)"
        >×</button>
      </span>
      <span v-if="uploading" class="attachment-uploading" role="status">上传中…</span>
    </div>
    <textarea
      ref="ta"
      v-model="text"
      class="composer-input"
      rows="1"
      placeholder="输入消息，输入 @ 选择技能"
      aria-label="聊天消息"
      aria-autocomplete="list"
      :aria-controls="skillMenu?.options.length ? skillListId : undefined"
      :aria-activedescendant="skillMenu?.options.length ? skillOptionId(skillMenu.activeIndex) : undefined"
      @keydown="onKeydown"
      @input="updateSkillMenu"
      @keyup="updateSkillMenu"
      @click="updateSkillMenu"
      @focus="updateSkillMenu"
      @blur="closeMentions"
      @paste="onPaste"
    ></textarea>
    <div class="composer-footer">
      <div class="composer-runtime">
        <button
          type="button"
          class="attach-btn"
          title="添加文件"
          aria-label="添加文件"
          :disabled="sending || uploading || disabled"
          @click="fileInput?.click()"
        >
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
            <path d="M21.44 11.05l-9.19 9.19a6 6 0 0 1-8.49-8.49l9.19-9.19a4 4 0 0 1 5.66 5.66l-9.2 9.19a2 2 0 0 1-2.83-2.83l8.49-8.49" />
          </svg>
        </button>
        <button
          v-if="supportsFolderPicker"
          type="button"
          class="attach-btn folder-btn"
          title="选择文件夹"
          aria-label="选择文件夹"
          :disabled="sending || uploading || disabled"
          @click="folderInput?.click()"
        >
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
            <path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z" />
          </svg>
        </button>
        <span class="runtime-dot"></span>
        COWHOURSE CORE
        <span class="composer-shortcut">Enter 发送</span>
      </div>
      <button
        type="button"
        class="send-btn"
        :class="{ stop: sending }"
        :disabled="!sending && (disabled || uploading || (!text.trim() && !attachments.length))"
        :title="sending ? '停止生成' : '发送'"
        @click="submit"
      >
        <svg v-if="!sending" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
          <path d="M5 12h14M13 6l6 6-6 6" />
        </svg>
        <svg v-else viewBox="0 0 24 24" fill="currentColor">
          <rect x="7" y="7" width="10" height="10" rx="1.5" />
        </svg>
      </button>
    </div>
    <ul v-if="errors.length" class="attachment-errors" role="alert">
      <li v-for="(error, index) in errors" :key="index">{{ error }}</li>
    </ul>
    <input ref="fileInput" type="file" multiple hidden @change="onFilePick" />
    <input v-if="supportsFolderPicker" ref="folderInput" type="file" webkitdirectory directory multiple hidden @change="onFilePick" />
  </div>
</template>

<style scoped>
.composer-box {
  position: relative;
}

.skill-mention-menu {
  position: absolute;
  z-index: 2;
  inset-inline-start: 0;
  bottom: calc(100% + 8px);
  width: min(420px, 100%);
  max-height: min(36dvh, 300px);
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 6px;
  border: 1px solid var(--border-strong);
  border-radius: 8px;
  background: var(--surface-solid);
  box-shadow: var(--shadow);
}

.skill-mention-heading,
.skill-mention-status {
  margin: 0;
  padding: 6px 8px;
  color: var(--text-2);
  font-size: 12px;
}

.skill-mention-option {
  display: grid;
  gap: 2px;
  width: 100%;
  padding: 7px 8px;
  border: 0;
  border-radius: 5px;
  background: transparent;
  color: var(--text);
  text-align: start;
  cursor: pointer;
}

.skill-mention-option:hover,
.skill-mention-option[aria-selected="true"] {
  background: var(--accent-soft);
}

.skill-mention-name {
  overflow-wrap: anywhere;
  font-size: 13px;
  font-weight: 600;
}

.skill-mention-description {
  display: -webkit-box;
  overflow: hidden;
  overflow-wrap: anywhere;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  color: var(--text-2);
  font-size: 12px;
}

.attachment-strip {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  max-height: min(23vh, 140px);
  overflow-y: auto;
  margin-bottom: 6px;
}

.attachment-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 100%;
  min-height: 30px;
  padding: 0 4px 0 9px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--accent-soft);
  font-size: 12px;
}

.chip-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chip-meta, .attachment-uploading {
  color: var(--text-muted);
  font-size: 12px;
  white-space: nowrap;
}

.chip-truncated {
  white-space: nowrap;
  text-decoration: underline dotted;
  text-underline-offset: 3px;
}

.attach-btn {
  display: inline-grid;
  place-items: center;
  flex: none;
  width: 32px;
  height: 32px;
  padding: 0;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--text);
  cursor: pointer;
}

.attach-btn svg {
  width: 17px;
  height: 17px;
}

.attach-btn:hover:not(:disabled), .attach-btn:focus-visible {
  background: var(--accent-soft);
}

.attach-btn:disabled {
  opacity: 0.4;
  cursor: default;
}

.chip-remove {
  width: 25px;
  height: 25px;
  font-size: 17px;
}

.attachment-errors {
  max-height: 85px;
  margin: 6px 0 0;
  padding-inline-start: 19px;
  overflow-y: auto;
  overflow-wrap: anywhere;
  color: var(--danger);
  font-size: 12px;
}

@media (max-width: 760px), (hover: none) and (pointer: coarse) {
  .folder-btn {
    display: none;
  }
}
</style>
