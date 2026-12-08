import DOMPurify from 'dompurify'
import { htmlSchema } from '@milkdown/kit/preset/commonmark'
import { $nodeSchema, $remark, $view } from '@milkdown/kit/utils'

const flow = new Set(['root', 'blockquote', 'listItem', 'footnoteDefinition'])
const voidTags = new Set(['area', 'base', 'br', 'col', 'embed', 'hr', 'img', 'input', 'link', 'meta', 'param', 'source', 'track', 'wbr'])
const rawTextTags = new Set(['iframe', 'noscript', 'option', 'script', 'style', 'textarea', 'title', 'xmp'])
const emptyTextTags = new Set(['blockquote', 'caption', 'dd', 'div', 'dt', 'figcaption', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'li', 'p', 'pre', 'span', 'summary', 'td', 'th'])
const plainBreak = /^<br\s*\/?\s*>$/i
let htmlParser

const htmlBlock = $nodeSchema('note_html_block', () => ({
  group: 'block',
  atom: true,
  attrs: { value: { default: '', validate: 'string' } },
  parseDOM: [{
    tag: 'div[data-note-html-block]',
    getAttrs: (element) => ({ value: element.getAttribute('data-note-html-block') })
  }],
  toDOM: (node) => ['div', { 'data-note-html-block': node.attrs.value }, node.attrs.value],
  parseMarkdown: {
    match: (node) => node.type === 'noteHtmlBlock',
    runner: (state, node, type) => state.addNode(type, { value: node.value })
  },
  toMarkdown: {
    match: (node) => node.type.name === 'note_html_block',
    runner: (state, node) => state.addNode('html', undefined, node.attrs.value)
  }
}))

function groupInlineHtml(children, source) {
  const grouped = []
  const openings = []
  for (const node of children) {
    if (node.type !== 'html') {
      grouped.push(node)
      continue
    }
    const closing = /^<\/([\w:-]+)\s*>$/i.exec(node.value)?.[1].toLowerCase()
    const opening = openings.at(-1)
    if (closing && opening?.tag === closing && node.position) {
      openings.pop()
      grouped.splice(opening.index, grouped.length - opening.index, {
        type: 'html',
        value: source.slice(opening.start.offset, node.position.end.offset),
        position: { start: opening.start, end: node.position.end }
      })
      continue
    }
    const tag = /^<([a-z][\w:-]*)(?=\s|\/?>)/i.exec(node.value)?.[1].toLowerCase()
    if (tag && !voidTags.has(tag) && !node.value.endsWith('/>') && node.position) {
      openings.push({ tag, index: grouped.length, start: node.position.start })
    }
    grouped.push(node)
  }
  return grouped
}

const prepareNoteHtml = $remark('editableNoteHtml', () => () => (tree, file) => {
  const source = String(file)
  function adapt(node) {
    if (!Array.isArray(node.children)) return node
    if (!flow.has(node.type)) {
      return { ...node, children: groupInlineHtml(node.children.map(adapt), source) }
    }
    return {
      ...node,
      children: node.children.map((child) => {
        // CommonMark wraps block HTML in a paragraph containing one HTML leaf.
        const onlyChild = child.type === 'paragraph' && child.children.length === 1 ? child.children[0] : child
        if (onlyChild.type === 'html' && !plainBreak.test(onlyChild.value)) {
          return { type: 'noteHtmlBlock', value: onlyChild.value, position: child.position }
        }
        return adapt(child)
      })
    }
  }
  return adapt(tree)
})

function replaceText(source, ranges, replacement) {
  let cursor = 0
  const pieces = []
  ranges.forEach((range, index) => {
    pieces.push(source.slice(cursor, range.from), replacement(range, index))
    cursor = range.to
  })
  pieces.push(source.slice(cursor))
  return pieces.join('')
}

function findTextRanges(source, parseFragment) {
  const ranges = []
  function visit(node) {
    if (rawTextTags.has(node.tagName) || (node.namespaceURI && node.namespaceURI !== 'http://www.w3.org/1999/xhtml')) return
    const location = node.sourceCodeLocation
    if (node.nodeName === '#text' && location && node.value.trim()) {
      const { startOffset: from, endOffset: to } = location
      // Foster-parented text may span other markup in malformed tables.
      if (!/<[a-z!?/]/i.test(source.slice(from, to))) ranges.push({ from, to })
      return
    }
    if (emptyTextTags.has(node.tagName) && location?.startTag && location.endTag
        && node.childNodes.every((child) => child.nodeName === '#text' && !child.value.trim())) {
      ranges.push({ from: location.startTag.endOffset, to: location.endTag.startOffset })
      return
    }
    node.childNodes?.forEach(visit)
  }
  visit(parseFragment(source, { sourceCodeLocationInfo: true }))
  ranges.sort((a, b) => a.from - b.from)
  return ranges.filter((range, index) => !index || range.from >= ranges[index - 1].to)
}

const htmlEntities = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '\n': '&#10;' }

function captureHtmlText(source, parseFragment) {
  const ranges = findTextRanges(source, parseFragment)
  let marker = 'data-note-html-text'
  const lowercase = source.toLowerCase()
  while (lowercase.includes(marker)) marker += '-text'
  const marked = replaceText(source, ranges, ({ from, to }, index) =>
    `<span ${marker}="${index}">${source.slice(from, to)}</span>`)
  const fragment = DOMPurify.sanitize(marked, {
    RETURN_DOM_FRAGMENT: true,
    USE_PROFILES: { html: true },
    FORBID_TAGS: ['button', 'form', 'iframe', 'input', 'select', 'style', 'textarea'],
    FORBID_ATTR: ['class', 'contenteditable', 'id', 'name', 'style', 'tabindex'],
    ALLOW_DATA_ATTR: false,
    ADD_ATTR: [marker]
  })
  for (const element of fragment.querySelectorAll(`span[${marker}]`)) {
    const range = ranges[Number(element.getAttribute(marker))]
    range.element = element
    range.original = element.textContent
    element.className = 'note-html-text'
    element.setAttribute('role', 'textbox')
    element.setAttribute('aria-label', 'HTML 正文')
  }
  return { fragment, ranges }
}

function insertPlainText(element, text) {
  const selection = element.ownerDocument.getSelection()
  if (!selection?.rangeCount) return
  const range = selection.getRangeAt(0)
  if (!element.contains(range.commonAncestorContainer)) return
  range.deleteContents()
  const inserted = element.ownerDocument.createTextNode(text)
  range.insertNode(inserted)
  selection.collapse(inserted, inserted.length)
}

function renderHtmlNode(initial, view, getPos, resolveImage) {
  const doc = view.dom.ownerDocument
  const inline = initial.isInline
  if (inline && plainBreak.test(initial.attrs.value)) return { dom: doc.createElement('br') }

  const dom = doc.createElement(inline ? 'span' : 'div')
  const body = doc.createElement(inline ? 'span' : 'div')
  const markup = doc.createElement('textarea')
  const toggle = doc.createElement('button')
  dom.className = inline ? 'note-html note-html-inline' : 'note-html note-html-block'
  dom.contentEditable = 'false'
  body.className = inline ? 'note-html-body' : 'note-html-body markdown'
  toggle.className = 'note-html-toggle'
  toggle.type = 'button'
  toggle.title = '修改此处的 HTML 标签'
  toggle.textContent = 'HTML'
  markup.className = 'note-html-markup'
  markup.setAttribute('aria-label', '编辑此处 HTML')
  markup.spellcheck = false
  markup.rows = inline ? 2 : 4
  markup.hidden = true
  dom.append(body, toggle, markup)

  let value = initial.attrs.value
  let source = value
  let ranges = []
  let renderVersion = 0

  function syncEditable() {
    for (const { element } of ranges) {
      if (element) element.contentEditable = view.editable ? 'plaintext-only' : 'false'
    }
    markup.readOnly = !view.editable
    toggle.disabled = !view.editable
  }

  async function render() {
    const version = ++renderVersion
    const snapshot = value
    let captured
    try {
      htmlParser ??= import('parse5')
      const { parseFragment } = await htmlParser
      if (version !== renderVersion || snapshot !== value) return
      captured = captureHtmlText(snapshot, parseFragment)
    } catch {
      if (version === renderVersion) showMarkup(true, false)
      return
    }
    source = snapshot
    ranges = captured.ranges
    // Resolve imported images before inserting their elements into the document.
    for (const image of captured.fragment.querySelectorAll('img[src]')) {
      const original = image.getAttribute('src')
      const resolved = resolveImage(original)
      image.removeAttribute('src')
      Promise.resolve(resolved).then((url) => {
        if (url && body.contains(image)) image.setAttribute('src', url)
      }).catch(() => {})
    }
    body.replaceChildren(captured.fragment)
    dom.classList.toggle('note-html-no-text', !ranges.some(({ element }) => element))
    syncEditable()
  }

  function save(next) {
    const pos = getPos()
    if (!view.editable || pos == null || next === value) return
    value = next
    view.dispatch(view.state.tr.setNodeAttribute(pos, 'value', value))
  }

  function saveText() {
    save(replaceText(source, ranges, ({ from, to, element, original }) => {
      const text = element?.textContent
      return text == null || text === original
        ? source.slice(from, to)
        : text.replace(/[&<>\n]/g, (character) => htmlEntities[character])
    }))
  }

  function showMarkup(show, focus = true) {
    if (show) markup.value = value
    else render()
    markup.hidden = !show
    body.hidden = show
    toggle.textContent = show ? '完成' : 'HTML'
    toggle.setAttribute('aria-expanded', String(show))
    if (show && focus) markup.focus()
  }

  body.addEventListener('beforeinput', (event) => {
    if (!view.editable || event.inputType === 'insertFromDrop') event.preventDefault()
    else if (event.inputType === 'insertParagraph' || event.inputType === 'insertLineBreak') {
      event.preventDefault()
      insertPlainText(event.target, '\n')
      saveText()
    }
  })
  body.addEventListener('paste', (event) => {
    event.preventDefault()
    if (!view.editable || !event.target.classList.contains('note-html-text')) return
    insertPlainText(event.target, event.clipboardData.getData('text/plain').replace(/\r\n?/g, '\n'))
    saveText()
  })
  body.addEventListener('input', (event) => {
    if (!event.isComposing) saveText()
  })
  body.addEventListener('compositionend', saveText)
  body.addEventListener('click', (event) => {
    if (event.target.closest('a, summary .note-html-text')) event.preventDefault()
  })
  markup.addEventListener('input', (event) => {
    if (!event.isComposing) save(markup.value)
  })
  markup.addEventListener('compositionend', () => save(markup.value))
  toggle.addEventListener('click', () => {
    if (view.editable) showMarkup(markup.hidden)
  })
  dom.addEventListener('focusin', syncEditable)
  render()
  toggle.setAttribute('aria-expanded', 'false')

  return {
    dom,
    update: (node) => {
      if (node.type !== initial.type) return false
      if (node.attrs.value !== value) {
        value = node.attrs.value
        markup.value = value
        render()
      } else {
        syncEditable()
      }
      return true
    },
    stopEvent: (event) => event.target !== dom,
    ignoreMutation: () => true,
    destroy: () => { renderVersion++ }
  }
}

export function editableNoteHtml(resolveImage) {
  const nodeView = () => (node, view, getPos) => renderHtmlNode(node, view, getPos, resolveImage)
  return [prepareNoteHtml, htmlBlock, $view(htmlBlock.node, nodeView), $view(htmlSchema.node, nodeView)]
}
