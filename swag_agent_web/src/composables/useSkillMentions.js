import { computed, nextTick, ref, useId } from 'vue'
import { listAvailableSkills } from '../api/skills'

const MENTION_AT_CARET = /(?<![a-z0-9._%+@＠-])[@＠]([\p{L}\p{N}-]*)$/iu

export function useSkillMentions(text, textarea) {
  const mention = ref(null)
  const skills = ref([])
  const status = ref('idle')
  const activeIndex = ref(0)
  const listId = `skill-mentions-${useId()}`
  let dismissed = null

  const filtered = computed(() => {
    const query = mention.value?.query.toLowerCase() ?? ''
    return skills.value.filter(({ name, description }) =>
      name.toLowerCase().includes(query) || (description || '').toLowerCase().includes(query)
    )
  })
  const menu = computed(() => mention.value && {
    options: filtered.value,
    status: status.value,
    activeIndex: activeIndex.value
  })
  const optionId = (index) => `${listId}-option-${index}`

  async function loadSkills() {
    if (status.value === 'loading') return
    status.value = 'loading'
    skills.value = []
    try {
      skills.value = await listAvailableSkills()
      status.value = 'ready'
    } catch {
      status.value = 'error'
    }
  }

  function close() {
    mention.value = null
  }

  function update() {
    const el = textarea.value
    const caret = el?.selectionStart
    const value = el?.value ?? ''
    const match = el === document.activeElement && caret === el?.selectionEnd
      ? value.slice(0, caret).match(MENTION_AT_CARET)
      : null
    if (!match) {
      dismissed = null
      close()
      return
    }
    if (dismissed?.start === match.index && dismissed.value === value) return
    dismissed = null

    const opening = mention.value?.start !== match.index
    if (opening || mention.value?.query !== match[1]) activeIndex.value = 0
    mention.value = { start: match.index, query: match[1] }
    if (opening) void loadSkills()
  }

  async function choose(skill) {
    const el = textarea.value
    if (!el || !mention.value || !skill) return
    const start = mention.value.start
    const afterCaret = el.value.slice(el.selectionStart)
    const suffix = afterCaret.replace(/^[a-z0-9-]*/i, '')
    const inserted = `@${skill.name}${suffix.startsWith(' ') ? '' : ' '}`
    const cursor = start + inserted.length + (suffix.startsWith(' ') ? 1 : 0)
    text.value = el.value.slice(0, start) + inserted + suffix
    close()
    await nextTick()
    el.setSelectionRange(cursor, cursor)
    el.focus()
  }

  function handleKeydown(event) {
    if (!mention.value) return false
    const { key, shiftKey } = event
    const options = filtered.value
    if (key === 'Escape') {
      dismissed = { start: mention.value.start, value: textarea.value.value }
      close()
    } else if ((key === 'ArrowDown' || key === 'ArrowUp') && options.length) {
      const direction = key === 'ArrowDown' ? 1 : -1
      activeIndex.value = (activeIndex.value + direction + options.length) % options.length
      nextTick(() => document.getElementById(optionId(activeIndex.value))?.scrollIntoView({ block: 'nearest' }))
    } else if (!shiftKey && (key === 'Enter' || (key === 'Tab' && options.length))) {
      if (options.length) void choose(options[activeIndex.value])
    } else {
      return false
    }
    event.preventDefault()
    return true
  }

  return { menu, listId, optionId, update, close, choose, handleKeydown }
}
