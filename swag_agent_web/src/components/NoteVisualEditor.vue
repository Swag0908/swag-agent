<script setup>
import { onBeforeUnmount, onMounted, ref, shallowRef, useTemplateRef, watch } from 'vue'
import NoteTablePicker from './NoteTablePicker.vue'
import { editableNoteHtml } from './noteHtmlEditor'
import { CrepeBuilder } from '@milkdown/crepe/builder'
import { blockEdit } from '@milkdown/crepe/feature/block-edit'
import { cursor } from '@milkdown/crepe/feature/cursor'
import { imageBlock } from '@milkdown/crepe/feature/image-block'
import { linkTooltip } from '@milkdown/crepe/feature/link-tooltip'
import { listItem } from '@milkdown/crepe/feature/list-item'
import { placeholder } from '@milkdown/crepe/feature/placeholder'
import { table } from '@milkdown/crepe/feature/table'
import { toggleLinkCommand } from '@milkdown/kit/component/link-tooltip'
import { commandsCtx, editorViewCtx } from '@milkdown/kit/core'
import { listenerConfigCtx } from '@milkdown/kit/plugin/listener'
import { undoCommand, redoCommand } from '@milkdown/kit/plugin/history'
import { uploadConfig } from '@milkdown/kit/plugin/upload'
import {
  codeBlockSchema, headingSchema, paragraphSchema, setBlockTypeCommand,
  toggleBlockquoteCommand, toggleBulletListCommand, toggleEmphasisCommand, toggleInlineCodeCommand,
  toggleOrderedListCommand, toggleStrongCommand
} from '@milkdown/kit/preset/commonmark'
import { getGfmFormat, insertTableCommand, toggleStrikethroughCommand, toggleTaskListCommand } from '@milkdown/kit/preset/gfm'
import { CellSelection, isInTable, selectionCell } from '@milkdown/kit/prose/tables'
import { $useKeymap } from '@milkdown/kit/utils'
import '@milkdown/crepe/theme/common/prosemirror.css'
import '@milkdown/crepe/theme/common/reset.css'
import '@milkdown/crepe/theme/common/block-edit.css'
import '@milkdown/crepe/theme/common/cursor.css'
import '@milkdown/crepe/theme/common/image-block.css'
import '@milkdown/crepe/theme/common/link-tooltip.css'
import '@milkdown/crepe/theme/common/list-item.css'
import '@milkdown/crepe/theme/common/placeholder.css'
import '@milkdown/crepe/theme/common/table.css'
import '@milkdown/crepe/theme/frame.css'

const props = defineProps({
  modelValue: { type: String, required: true },
  readonly: { type: Boolean, default: false },
  resolveImage: { type: Function, required: true }
})
const emit = defineEmits(['update:modelValue', 'unavailable'])
const root = useTemplateRef('root')
const ready = ref(false)
const format = shallowRef()
const editingHtml = ref(false)
const shortcuts = useTemplateRef('shortcuts')
const modifier = /Mac|iPhone|iPad/.test(navigator.platform) ? '⌘' : 'Ctrl'
let crepe
let disposed = false

const actions = [
  [
    { label: '撤销', icon: '↶', command: undoCommand, shortcut: 'Z' },
    { label: '重做', icon: '↷', command: redoCommand, shortcut: 'Shift+Z' }
  ],
  [
    { label: '加粗', icon: 'B', command: toggleStrongCommand, active: (f) => f.strong, shortcut: 'B', style: 'bold' },
    { label: '斜体', icon: 'I', command: toggleEmphasisCommand, active: (f) => f.emphasis, shortcut: 'I', style: 'italic' },
    { label: '删除线', icon: 'S', command: toggleStrikethroughCommand, active: (f) => f.strikethrough, shortcut: 'Shift+X', style: 'strike' },
    { label: '行内代码', icon: '</>', command: toggleInlineCodeCommand, active: (f) => f.inlineCode }
  ],
  [
    { label: '无序列表', icon: '• 列表', command: toggleBulletListCommand, active: (f) => f.list === 'bullet' },
    { label: '有序列表', icon: '1.', command: toggleOrderedListCommand, active: (f) => f.list === 'ordered' },
    { label: '待办清单', icon: '☑', command: toggleTaskListCommand, active: (f) => f.list === 'task' },
    { label: '引用', icon: '❝', command: toggleBlockquoteCommand, active: (f) => f.blockquote }
  ],
  [
    { label: '链接', icon: '链接', command: toggleLinkCommand, shortcut: 'K' },
    { label: '代码块', icon: '代码块', run: (ctx) => setBlock(ctx, codeBlockSchema), active: (f) => f.block === 'code_block' }
  ]
]

const shortcutRows = [
  ['# … ###### + 空格', '一至六级标题'],
  ['- 或 1. + 空格', '无序或有序列表'],
  ['- [ ] + 空格', '待办清单'],
  ['> + 空格', '引用'],
  ['``` + 空格', '代码块'],
  ['---', '分隔线'],
  ['**文字** / *文字*', '加粗 / 斜体'],
  ['`文字` / ~~文字~~', '行内代码 / 删除线'],
  ['/', '行首打开插入菜单'],
  [`${modifier}+B / I / K / S`, '加粗 / 斜体 / 链接 / 保存']
]

function setBlock(ctx, schema, attrs) {
  ctx.get(commandsCtx).call(setBlockTypeCommand.key, { nodeType: schema.type(ctx), attrs })
}

function insertTable(size) {
  runAction({ command: insertTableCommand, payload: size })
}

function selectTableAxis(axis) {
  runAction({ run: (ctx) => {
    const view = ctx.get(editorViewCtx)
    const { state } = view
    if (!isInTable(state)) return
    const current = state.selection
    const anchor = current instanceof CellSelection ? current.$anchorCell : selectionCell(state)
    const head = current instanceof CellSelection ? current.$headCell : anchor
    const selection = axis === 'row'
      ? CellSelection.rowSelection(anchor, head)
      : CellSelection.colSelection(anchor, head)
    view.dispatch(state.tr.setSelection(selection))
  } })
}

function updateFormat(ctx, state = ctx.get(editorViewCtx).state) {
  format.value = { ...getGfmFormat(ctx, state), inTable: isInTable(state) }
}

function runAction(action) {
  if (!ready.value || props.readonly) return
  crepe.editor.action((ctx) => {
    ctx.get(editorViewCtx).focus()
    if (action.command) ctx.get(commandsCtx).call(action.command.key, action.payload)
    else action.run(ctx)
  })
}

function changeHeading(event) {
  const level = Number(event.target.value)
  runAction({ run: (ctx) => setBlock(ctx, level ? headingSchema : paragraphSchema, { level }) })
}

function actionTitle(action) {
  return action.shortcut ? `${action.label} (${modifier}+${action.shortcut})` : action.label
}

function trackHtmlFocus(event) {
  const target = event.type === 'focusin' ? event.target : event.relatedTarget
  editingHtml.value = !!target?.closest?.('.note-html')
}

const keyboardFormatting = $useKeymap('notesFormatting', {
  Link: { shortcuts: 'Mod-k', command: (ctx) => () => ctx.get(commandsCtx).call(toggleLinkCommand.key) },
  Strike: { shortcuts: 'Mod-Shift-x', command: (ctx) => () => ctx.get(commandsCtx).call(toggleStrikethroughCommand.key) },
  Redo: { shortcuts: 'Mod-Shift-z', command: (ctx) => () => ctx.get(commandsCtx).call(redoCommand.key) }
})

onMounted(async () => {
  try {
    crepe = new CrepeBuilder({ root: root.value, defaultValue: props.modelValue, preserveSource: true })
      .addFeature(cursor)
      .addFeature(placeholder, { text: '开始写笔记，或在行首输入 / 插入内容…' })
      .addFeature(listItem)
      .addFeature(table)
      .addFeature(linkTooltip, { inputPlaceholder: '粘贴链接并按 Enter' })
      .addFeature(imageBlock, {
        proxyDomURL: props.resolveImage,
        inlineUploadPlaceholderText: '粘贴图片地址',
        blockUploadPlaceholderText: '粘贴图片地址',
        blockCaptionPlaceholderText: '添加图片说明',
        blockConfirmButton: '确认'
      })
      .addFeature(blockEdit, {
        textGroup: {
          label: '文本', text: { label: '正文' }, h1: { label: '一级标题' }, h2: { label: '二级标题' },
          h3: { label: '三级标题' }, h4: { label: '四级标题' }, h5: { label: '五级标题' },
          h6: { label: '六级标题' }, quote: { label: '引用' }, divider: { label: '分隔线' }
        },
        listGroup: {
          label: '列表', bulletList: { label: '无序列表' }, orderedList: { label: '有序列表' },
          taskList: { label: '待办清单' }
        },
        advancedGroup: { label: '插入', codeBlock: { label: '代码块' }, table: { label: '表格' }, image: { label: '图片链接' } }
      })
      .on((listener) => listener
        .markdownUpdated((_ctx, markdown) => {
          if (ready.value && !disposed) emit('update:modelValue', markdown)
        })
        .stateUpdated((ctx, state) => {
          if (ready.value && !disposed) updateFormat(ctx, state)
        }))

    crepe.editor.config((ctx) => {
      // Keep the shared Markdown current before a mode switch or a save hotkey.
      ctx.set(listenerConfigCtx, { debounce: 0 })
      // File import is handled by NotesView. The editor only stores durable image URLs.
      ctx.update(uploadConfig.key, (options) => ({ ...options, uploader: async () => [] }))
    }).use(keyboardFormatting).use(editableNoteHtml(props.resolveImage))

    crepe.setReadonly(props.readonly)
    await crepe.create()
    if (disposed) return
    crepe.editor.action((ctx) => {
      const el = ctx.get(editorViewCtx).dom
      el.setAttribute('role', 'textbox')
      el.setAttribute('aria-label', '笔记正文')
      el.setAttribute('aria-multiline', 'true')
      updateFormat(ctx)
    })
    ready.value = true
  } catch (error) {
    if (!disposed) {
      console.error('无法打开笔记编辑器', error)
      emit('unavailable', '可视化编辑器加载失败，可以继续使用 Markdown 源码。')
    }
  }
})

watch(() => props.readonly, (value) => crepe?.setReadonly(value))

onBeforeUnmount(() => {
  disposed = true
  crepe?.destroy().catch((error) => console.error('无法关闭笔记编辑器', error))
})
</script>

<template>
  <section class="visual-note" aria-label="可视化笔记编辑器" @focusin="trackHtmlFocus" @focusout="trackHtmlFocus">
    <div class="note-tools" role="group" aria-label="正文格式">
      <select :value="format?.headingLevel || 0" :disabled="!ready || readonly || editingHtml" aria-label="段落样式" @change="changeHeading">
        <option value="0">正文</option>
        <option v-for="level in 6" :key="level" :value="level">标题 {{ level }}</option>
      </select>
      <div v-for="(group, index) in actions" :key="group[0].label" class="tool-group">
        <button
          v-for="action in group"
          :key="action.label"
          type="button"
          :class="action.style"
          :aria-label="action.label"
          :aria-pressed="action.active ? !!(format && action.active(format)) : undefined"
          :title="actionTitle(action)"
          :disabled="!ready || readonly || (editingHtml && index > 0)"
          @pointerdown.prevent
          @click="runAction(action)"
        >{{ action.icon }}</button>
      </div>
      <div class="tool-group">
        <NoteTablePicker :disabled="!ready || readonly || editingHtml" @insert="insertTable" />
      </div>
      <div v-if="format?.inTable && !editingHtml" class="tool-group" role="group" aria-label="表格选择">
        <button type="button" :disabled="readonly" @pointerdown.prevent @click="selectTableAxis('row')">选中整行</button>
        <button type="button" :disabled="readonly" @pointerdown.prevent @click="selectTableAxis('col')">选中整列</button>
      </div>
      <details ref="shortcuts" class="note-shortcuts" @keydown.esc.stop="shortcuts.open = false" @focusout="!shortcuts.contains($event.relatedTarget) && (shortcuts.open = false)">
        <summary title="Markdown 快捷键">快捷键</summary>
        <dl>
          <template v-for="[keys, purpose] in shortcutRows" :key="keys">
            <dt><kbd>{{ keys }}</kbd></dt><dd>{{ purpose }}</dd>
          </template>
        </dl>
      </details>
    </div>
    <div class="note-paper-scroll" :aria-busy="!ready">
      <div ref="root" class="note-paper"></div>
    </div>
  </section>
</template>

<style scoped>
.visual-note {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}
.note-tools {
  position: relative;
  z-index: 2;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 8px;
  padding: 8px 14px;
  border-bottom: 1px solid var(--border);
  background: var(--surface-solid);
}
.tool-group {
  display: inline-flex;
  gap: 2px;
  padding-left: 8px;
  border-left: 1px solid var(--border);
}
.note-tools :is(button, select, summary) {
  min-height: 32px;
  padding: 4px 8px;
  border-radius: 6px;
  color: var(--text-2);
  white-space: nowrap;
  font: inherit;
  font-size: 13px;
}
.note-tools select {
  border: 1px solid var(--border);
  background: var(--surface-solid);
}
.note-tools button {
  min-width: 30px;
}
.note-tools button:disabled {
  opacity: 0.5;
}
.note-tools :is(button, summary):hover,
.note-tools button[aria-pressed='true'],
.note-shortcuts[open] summary {
  background: var(--accent-soft);
  color: var(--accent);
}
.note-tools .bold { font-weight: 800; }
.note-tools .italic { font-style: italic; }
.note-tools .strike { text-decoration: line-through; }
.note-shortcuts { margin-left: auto; }
.note-shortcuts summary {
  cursor: pointer;
  list-style: none;
  display: flex;
  align-items: center;
}
.note-shortcuts dl {
  position: absolute;
  top: calc(100% + 6px);
  right: 12px;
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 7px 13px;
  max-width: calc(100% - 24px);
  margin: 0;
  padding: 14px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: var(--surface-solid);
  box-shadow: var(--shadow);
  font-size: 12px;
}
.note-shortcuts dd { margin: 0; }
.note-shortcuts kbd { font-family: var(--font-mono); }
.note-paper-scroll {
  flex: 1;
  overflow: auto;
  padding: 20px clamp(12px, 3vw, 44px) 44px;
}
.note-paper {
  min-height: 100%;
  max-width: 920px;
  margin: 0 auto;
  background: var(--surface-solid);
  border: 1px solid var(--border);
  border-radius: 16px;
}
.note-paper :deep(.milkdown) {
  --crepe-color-background: var(--surface-solid);
  --crepe-color-on-background: var(--text);
  --crepe-color-surface: var(--surface-solid);
  --crepe-color-surface-low: var(--bg-2);
  --crepe-color-on-surface: var(--text);
  --crepe-color-on-surface-variant: var(--text-2);
  --crepe-color-outline: var(--text-muted);
  --crepe-color-primary: var(--accent);
  --crepe-color-secondary: var(--accent-soft);
  --crepe-color-on-secondary: var(--text);
  --crepe-color-inverse: var(--surface-2);
  --crepe-color-on-inverse: var(--text);
  --crepe-color-hover: var(--surface-2);
  --crepe-color-selected: var(--accent-soft);
  --crepe-color-inline-code: var(--accent);
  --crepe-color-inline-area: var(--bg-2);
  --crepe-color-error: var(--danger);
  --crepe-font-title: inherit;
  --crepe-font-default: inherit;
  --crepe-font-code: var(--font-mono);
  border-radius: inherit;
}
.note-paper :deep(.milkdown .ProseMirror) {
  min-height: 360px;
  padding: 32px clamp(25px, 5vw, 70px) 64px;
  overflow-wrap: anywhere;
}
.note-paper :deep(.milkdown .image-edit .uploader) {
  display: none;
}
.note-paper :deep(.milkdown .milkdown-table-block .selectedCell::after) {
  opacity: 1;
}
.note-paper :deep(.milkdown .milkdown-table-block .selectedCell) {
  outline: 1px solid var(--crepe-color-primary);
  outline-offset: -1px;
}
.note-paper :deep(.note-html-block) {
  position: relative;
  margin: 0.65em 0;
}
.note-paper :deep(.note-html-text) {
  display: inline-block;
  min-width: 0.6em;
  min-height: 1em;
  white-space: pre-wrap;
}
.note-paper :deep(.note-html-text:focus) {
  outline: 1px solid var(--accent);
  border-radius: 2px;
}
.note-paper :deep(.note-html-toggle) {
  padding: 2px 5px;
  color: var(--text-muted);
  border-radius: 4px;
  font-family: var(--font-mono);
  font-size: 11px;
  cursor: pointer;
}
.note-paper :deep(.note-html-block:not(.note-html-no-text) > .note-html-toggle[aria-expanded="false"]) {
  position: absolute;
  inset: 0 0 auto auto;
  opacity: 0;
}
.note-paper :deep(.note-html-block:hover > .note-html-toggle[aria-expanded="false"]),
.note-paper :deep(.note-html-block:focus-within > .note-html-toggle[aria-expanded="false"]) {
  opacity: 1;
}
.note-paper :deep(.note-html-inline:not(.note-html-no-text) > .note-html-toggle) {
  display: none;
}
.note-paper :deep(.note-html-toggle:focus-visible) {
  outline: 1px solid var(--accent);
}
.note-paper :deep(.note-html-markup) {
  display: block;
  width: 100%;
  padding: 8px;
  border: 1px solid var(--border);
  border-radius: 6px;
  background: var(--bg-2);
  color: var(--text);
  font: 13px/1.5 var(--font-mono);
}
.note-paper :deep(.note-html-markup[hidden]) {
  display: none;
}
@media (max-width: 560px) {
  .note-tools { padding: 6px 8px; gap: 3px 4px; }
  .tool-group { padding-left: 4px; }
  .note-paper-scroll { padding-top: 12px; }
  .note-paper :deep(.milkdown .ProseMirror) { padding: 22px 24px 40px; }
}
</style>
