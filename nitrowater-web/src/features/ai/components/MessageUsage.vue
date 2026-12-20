<script setup lang="ts">
/**
 * Per-answer token usage chip with an expandable breakdown.
 *
 * <p>The chip stays visible under an assistant message so each request's cost can be compared at
 * a glance: a small composition bar splits prompt (input) from completion (output), and the
 * inline panel spells out the exact counts. Estimated values are marked because a provider that
 * omits usage metadata falls back to a character-based estimate on the server.</p>
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import type { AgentUsage } from '../../../api/ai'
import SvgIcon from '../../../shared/ui/SvgIcon.vue'

const props = defineProps<{
  usage: AgentUsage
}>()

const open = ref(false)
const root = ref<HTMLElement | null>(null)

const inputPercent = computed(() => {
  const total = props.usage.totalTokens
  if (total <= 0) return 0
  return Math.round((props.usage.inputTokens / total) * 100)
})
const outputPercent = computed(() => Math.max(0, 100 - inputPercent.value))

function formatTokens(value: number): string {
  return value.toLocaleString('zh-CN')
}

function onDocumentPointerDown(event: PointerEvent): void {
  if (!open.value) return
  if (root.value && event.target instanceof Node && root.value.contains(event.target)) return
  open.value = false
}

function onDocumentKeydown(event: KeyboardEvent): void {
  if (open.value && event.key === 'Escape') open.value = false
}

onMounted(() => {
  document.addEventListener('pointerdown', onDocumentPointerDown)
  document.addEventListener('keydown', onDocumentKeydown)
})

onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', onDocumentPointerDown)
  document.removeEventListener('keydown', onDocumentKeydown)
})
</script>

<template>
  <div
    ref="root"
    class="usage"
  >
    <button
      type="button"
      class="usage-chip"
      :aria-expanded="open"
      aria-haspopup="dialog"
      :title="`输入 ${formatTokens(usage.inputTokens)} · 输出 ${formatTokens(usage.outputTokens)} tokens`"
      @click="open = !open"
    >
      <span
        class="usage-bar"
        aria-hidden="true"
      >
        <span
          class="usage-bar-input"
          :style="{ width: `${inputPercent}%` }"
        />
        <span
          class="usage-bar-output"
          :style="{ width: `${outputPercent}%` }"
        />
      </span>
      <span class="usage-total">{{ formatTokens(usage.totalTokens) }} tokens</span>
      <span
        v-if="usage.estimated"
        class="usage-tag"
      >估算</span>
      <SvgIcon
        name="chevron-down"
        :size="12"
        class="usage-caret"
        :class="{ 'is-open': open }"
      />
    </button>

    <div
      v-if="open"
      class="usage-panel"
      role="dialog"
      aria-label="本轮 token 用量"
    >
      <div class="usage-panel-head">
        <span>本轮用量</span>
        <span class="usage-panel-total">{{ formatTokens(usage.totalTokens) }} tokens</span>
      </div>
      <div
        class="usage-stack"
        aria-hidden="true"
      >
        <span
          class="usage-bar-input"
          :style="{ width: `${inputPercent}%` }"
        />
        <span
          class="usage-bar-output"
          :style="{ width: `${outputPercent}%` }"
        />
      </div>
      <dl class="usage-rows">
        <div class="usage-row">
          <dt>
            <span class="usage-dot is-input" />输入
          </dt>
          <dd>
            {{ formatTokens(usage.inputTokens) }}
            <span class="usage-share">{{ inputPercent }}%</span>
          </dd>
        </div>
        <div class="usage-row">
          <dt>
            <span class="usage-dot is-output" />输出
          </dt>
          <dd>
            {{ formatTokens(usage.outputTokens) }}
            <span class="usage-share">{{ outputPercent }}%</span>
          </dd>
        </div>
      </dl>
      <p class="usage-note">
        {{ usage.estimated
          ? '服务商未返回用量，以上为按文本长度估算的数值'
          : '服务商返回的实际用量（含本轮全部模型调用）' }}
      </p>
    </div>
  </div>
</template>

<style scoped>
.usage {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
}

.usage-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 2px 6px;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: var(--color-faint);
  font-size: 11px;
  line-height: 1.5;
  cursor: pointer;
  transition: background-color 0.15s ease, color 0.15s ease;
}

.usage-chip:hover,
.usage-chip[aria-expanded='true'] {
  background: var(--color-soft);
  color: var(--color-dim);
}

.usage-bar {
  display: inline-flex;
  width: 26px;
  height: 6px;
  overflow: hidden;
  border-radius: 999px;
  background: var(--color-soft);
}

.usage-bar-input,
.usage-bar-output {
  display: block;
  height: 100%;
}

.usage-bar-input,
.usage-dot.is-input {
  background: var(--color-accent);
}

.usage-bar-output,
.usage-dot.is-output {
  background: var(--color-accent-2);
}

.usage-total {
  font-variant-numeric: tabular-nums;
}

.usage-tag {
  padding: 0 4px;
  border-radius: 4px;
  background: var(--color-soft);
  color: var(--color-warn);
  font-size: 10px;
}

.usage-caret {
  transition: transform 0.15s ease;
}

.usage-caret.is-open {
  transform: rotate(180deg);
}

.usage-panel {
  width: min(240px, 68vw);
  margin-top: 6px;
  padding: 10px 12px;
  border: 1px solid var(--color-line);
  border-radius: 12px;
  background: var(--color-card);
  text-align: left;
}

.usage-panel-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  color: var(--color-dim);
  font-size: 11.5px;
}

.usage-panel-total {
  color: var(--color-ink);
  font-family: var(--font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 12px;
}

.usage-stack {
  display: flex;
  height: 6px;
  margin-top: 8px;
  overflow: hidden;
  border-radius: 999px;
  background: var(--color-soft);
}

.usage-rows {
  margin: 8px 0 0;
}

.usage-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 2px 0;
  font-size: 11.5px;
}

.usage-row dt {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--color-dim);
}

.usage-row dd {
  margin: 0;
  color: var(--color-ink);
  font-family: var(--font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-variant-numeric: tabular-nums;
}

.usage-dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
}

.usage-share {
  margin-left: 6px;
  color: var(--color-faint);
  font-family: var(--font-sans, inherit);
}

.usage-note {
  margin: 8px 0 0;
  color: var(--color-faint);
  font-size: 10.5px;
  line-height: 1.5;
}
</style>
