<script setup lang="ts">
/**
 * Shared renderer for author-authored plugin markdown.
 *
 * <p>The public plugin detail page and the editor preview both render through this component so
 * they use the same `marked` parser, DOMPurify configuration and `.md-body` styles. Raw HTML such
 * as `<div align="center">` is supported; scripts and event attributes are stripped by DOMPurify.</p>
 */
import { computed } from 'vue'
import DOMPurify from 'dompurify'
import { Marked } from 'marked'

const props = defineProps<{
  source: string
}>()

const markdown = new Marked({ gfm: true })

const html = computed(() => {
  const source = props.source.trim()
  if (!source) return ''
  const raw = markdown.parse(source) as string
  return DOMPurify.sanitize(raw, { USE_PROFILES: { html: true } })
})
</script>

<template>
  <!-- eslint-disable-next-line vue/no-v-html -- sanitized by DOMPurify above -->
  <div
    class="md-body"
    v-html="html"
  />
</template>

<style scoped>
.md-body {
  color: var(--ink);
  font-size: 14px;
  line-height: 1.75;
}

/* The `align` attribute is obsolete but readers/readmes still use it; keep it working explicitly. */
.md-body :deep([align='center']) {
  text-align: center;
}

.md-body :deep([align='right']) {
  text-align: right;
}

.md-body :deep([align='left']) {
  text-align: left;
}

/* Tailwind preflight makes every image block-level, which breaks inline badges and alignment. */
.md-body :deep(img) {
  display: inline-block;
  vertical-align: middle;
}

.md-body :deep(h1),
.md-body :deep(h2),
.md-body :deep(h3),
.md-body :deep(h4) {
  margin: 1.3em 0 0.6em;
  font-weight: 600;
  line-height: 1.3;
}

.md-body :deep(h1) {
  font-size: 1.5em;
}

.md-body :deep(h2) {
  font-size: 1.25em;
}

.md-body :deep(h3) {
  font-size: 1.1em;
}

.md-body :deep(h4) {
  font-size: 1em;
}

.md-body :deep(p) {
  margin: 0.7em 0;
}

.md-body :deep(ul),
.md-body :deep(ol) {
  margin: 0.7em 0;
  padding-left: 1.5em;
}

.md-body :deep(ul) {
  list-style: disc;
}

.md-body :deep(ol) {
  list-style: decimal;
}

.md-body :deep(li) {
  margin: 0.25em 0;
}

.md-body :deep(a) {
  color: var(--accent);
  text-decoration: none;
}

.md-body :deep(a:hover) {
  text-decoration: underline;
}

.md-body :deep(strong) {
  font-weight: 600;
}

.md-body :deep(blockquote) {
  margin: 0.8em 0;
  padding: 0.4em 0 0.4em 0.9em;
  border-left: 3px solid var(--accent);
  color: var(--dim);
}

.md-body :deep(code) {
  padding: 0.1em 0.35em;
  border-radius: 4px;
  background: var(--soft);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 0.92em;
}

.md-body :deep(pre) {
  margin: 0.8em 0;
  padding: 0.8em 1em;
  overflow-x: auto;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: var(--soft);
  font-size: 12.5px;
}

.md-body :deep(pre code) {
  padding: 0;
  background: none;
}

.md-body :deep(table) {
  width: 100%;
  margin: 0.9em 0;
  border-collapse: collapse;
  font-size: 13px;
}

.md-body :deep(th),
.md-body :deep(td) {
  padding: 0.5em 0.7em;
  border: 1px solid var(--line);
  text-align: left;
}

.md-body :deep(th) {
  background: var(--soft);
  font-weight: 600;
}

.md-body :deep(hr) {
  margin: 1.4em 0;
  border: 0;
  border-top: 1px solid var(--line);
}
</style>
