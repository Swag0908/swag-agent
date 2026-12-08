<script setup>
import { nextTick, onMounted, onBeforeUnmount, ref, useId, useTemplateRef, watch } from 'vue'

const props = defineProps({ disabled: Boolean })
const emit = defineEmits(['insert'])
const trigger = useTemplateRef('trigger')
const picker = useTemplateRef('picker')
const grid = useTemplateRef('grid')
const gridId = useId()
const limit = 8
const open = ref(false)
const rows = ref(1)
const columns = ref(1)

const arrowOffsets = {
  ArrowUp: [-1, 0],
  ArrowDown: [1, 0],
  ArrowLeft: [0, -1],
  ArrowRight: [0, 1]
}

function highlight(row, column) {
  rows.value = row
  columns.value = column
}

function focusSize(row, column) {
  grid.value?.querySelector(`[data-row="${row}"][data-column="${column}"]`)?.focus()
}

async function togglePicker() {
  open.value = !open.value
  if (!open.value) return
  highlight(1, 1)
  await nextTick()
  focusSize(1, 1)
}

function moveFocus(event, row, column) {
  const offset = arrowOffsets[event.key]
  if (!offset) return
  event.preventDefault()
  const constrain = (value) => Math.max(1, Math.min(limit, value))
  focusSize(constrain(row + offset[0]), constrain(column + offset[1]))
}

function cancel(event) {
  if (!open.value) return
  event.stopPropagation()
  open.value = false
  trigger.value.focus()
}

function dismissOutside(event) {
  const target = event.type === 'focusout' ? event.relatedTarget : event.target
  if (open.value && !picker.value.contains(target)) open.value = false
}

function insert(row, column) {
  open.value = false
  emit('insert', { row, col: column })
}

watch(() => props.disabled, (disabled) => {
  if (disabled) open.value = false
})
onMounted(() => document.addEventListener('pointerdown', dismissOutside, true))
onBeforeUnmount(() => document.removeEventListener('pointerdown', dismissOutside, true))
</script>

<template>
  <div ref="picker" class="table-picker" @focusout="dismissOutside" @keydown.esc="cancel">
    <button
      ref="trigger"
      type="button"
      class="table-trigger"
      title="插入表格并选择行列"
      aria-haspopup="grid"
      :aria-expanded="open"
      :aria-controls="open ? gridId : undefined"
      :disabled="disabled"
      @click="togglePicker"
    >表格 <span aria-hidden="true">▾</span></button>

    <div v-if="open" class="size-popover">
      <p aria-live="polite">{{ rows }} 行 × {{ columns }} 列</p>
      <div :id="gridId" ref="grid" role="grid" aria-label="选择表格行列">
        <div v-for="row in limit" :key="row" role="row" class="size-row">
          <div v-for="column in limit" :key="column" role="gridcell">
            <button
              type="button"
              :class="{ highlighted: row <= rows && column <= columns }"
              :aria-label="`${row} 行 ${column} 列`"
              :tabindex="row === rows && column === columns ? 0 : -1"
              :data-row="row"
              :data-column="column"
              @pointerenter="highlight(row, column)"
              @focus="highlight(row, column)"
              @keydown="moveFocus($event, row, column)"
              @click="insert(row, column)"
            ></button>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.table-trigger {
  min-height: 32px;
  padding: 4px 8px;
  border-radius: 6px;
  color: var(--text-2);
  font-size: 13px;
  white-space: nowrap;
}
.table-trigger:disabled { opacity: 0.5; }
.table-trigger:enabled:hover,
.table-trigger[aria-expanded='true'] {
  background: var(--accent-soft);
  color: var(--accent);
}
.size-popover {
  position: absolute;
  inset-inline-end: 12px;
  top: calc(100% + 6px);
  padding: 12px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: var(--surface-solid);
  box-shadow: var(--shadow);
}
.size-popover p {
  margin: 0 0 8px;
  color: var(--text);
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}
.size-row {
  display: flex;
  gap: 4px;
}
.size-row + .size-row { margin-top: 4px; }
.size-row button {
  display: block;
  width: 27px;
  height: 25px;
  border: 1px solid var(--border-strong);
  border-radius: 3px;
  background: var(--bg-2);
}
.size-row button.highlighted {
  border-color: var(--accent);
  background: var(--accent-soft);
}
.size-row button:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 1px;
}
</style>
