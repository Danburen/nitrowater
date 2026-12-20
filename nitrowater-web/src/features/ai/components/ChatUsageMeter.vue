<script setup lang="ts">
/**
 * Daily token meter shown in the chat header.
 *
 * <p>A compact ring shows the share of today's UTC-day budget already used, and clicking it opens
 * the full breakdown (input / output / requests / estimates). The page keeps the snapshot live
 * after every completed turn by folding the per-turn usage carried on the SSE {@code done} frame
 * into it, so the meter moves with the conversation instead of waiting for the next page load.</p>
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import type { AiDailyUsage } from '../../../api/ai'

const props = defineProps<{
  usage: AiDailyUsage
}>()

const open = ref(false)
const root = ref<HTMLElement | null>(null)

const RING_RADIUS = 7
const RING_CIRCUMFERENCE = 2 * Math.PI * RING_RADIUS

const limit = computed(() => props.usage.dailyTokenLimit)
const percent = computed(() => {
  if (limit.value <= 0) return 0
  return Math.min(100, Math.round((props.usage.totalTokens / limit.value) * 100))
})
const ringDash = computed(() => {
  const filled = (percent.value / 100) * RING_CIRCUMFERENCE
  return `${filled} ${RING_CIRCUMFERENCE}`
})
const toneClass = computed(() => {
  if (percent.value >= 100) return 'is-danger'
  if (percent.value >= 90) return 'is-warn'
  return 'is-normal'
})
const remaining = computed(() => {
  if (limit.value <= 0) return null
  return Math.max(0, limit.value - props.usage.totalTokens)
})

function formatTokens(value: number): string {
  return value.toLocaleString('zh-CN')
}

function compactTokens(value: number): string {
  if (value >= 1_000_000) return `${trimZero(value / 1_000_000)}M`
  if (value >= 10_000) return `${trimZero(value / 1000)}K`
  return formatTokens(value)
}

function trimZero(value: number): string {
  return value.toFixed(1).replace(/\.0$/, '')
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
    class="meter"
  >
    <button
      type="button"
      class="meter-chip"
      :class="toneClass"
      :aria-expanded="open"
      aria-haspopup="dialog"
      :title="limit > 0
        ? `今日已用 ${formatTokens(usage.totalTokens)} / ${formatTokens(limit)} tokens（${percent}%）`
        : `今日已用 ${formatTokens(usage.totalTokens)} tokens`"
      @click="open = !open"
    >
      <svg
        class="meter-ring"
        viewBox="0 0 18 18"
        aria-hidden="true"
      >
        <circle
          class="meter-ring-track"
          cx="9"
          cy="9"
          :r="RING_RADIUS"
        />
        <circle
          class="meter-ring-fill"
          cx="9"
          cy="9"
          :r="RING_RADIUS"
          :stroke-dasharray="ringDash"
          transform="rotate(-90 9 9)"
        />
      </svg>
      <span class="meter-text">
        <span class="meter-caption">今日</span>
        <span class="meter-value">{{ compactTokens(usage.totalTokens) }}</span>
        <span
          v-if="limit > 0"
          class="meter-limit"
        >/ {{ compactTokens(limit) }}</span>
      </span>
    </button>

    <div
      v-if="open"
      class="meter-panel"
      role="dialog"
      aria-label="今日 token 用量"
    >
      <div class="meter-panel-head">
        <span>今日 token 用量</span>
        <span class="meter-panel-date">UTC {{ usage.date }}</span>
      </div>

      <div class="meter-panel-total">
        <span class="meter-panel-used">{{ formatTokens(usage.totalTokens) }}</span>
        <span class="meter-panel-cap">/ {{ limit > 0 ? formatTokens(limit) : '不限制' }}</span>
        <span
          v-if="limit > 0"
          class="meter-panel-percent"
          :class="toneClass"
        >{{ percent }}%</span>
      </div>

      <div
        v-if="limit > 0"
        class="meter-progress"
        role="progressbar"
        :aria-valuenow="percent"
        aria-valuemin="0"
        aria-valuemax="100"
        aria-label="今日 token 使用率"
      >
        <div
          class="meter-progress-fill"
          :class="toneClass"
          :style="{ width: `${percent}%` }"
        />
      </div>

      <dl class="meter-rows">
        <div class="meter-row">
          <dt><span class="meter-dot is-input" />输入</dt>
          <dd>{{ formatTokens(usage.inputTokens) }}</dd>
        </div>
        <div class="meter-row">
          <dt><span class="meter-dot is-output" />输出</dt>
          <dd>{{ formatTokens(usage.outputTokens) }}</dd>
        </div>
        <div class="meter-row">
          <dt>请求次数</dt>
          <dd>{{ formatTokens(usage.requestCount) }}</dd>
        </div>
        <div
          v-if="usage.estimatedRequests > 0"
          class="meter-row"
        >
          <dt>估算次数</dt>
          <dd>{{ formatTokens(usage.estimatedRequests) }}</dd>
        </div>
        <div
          v-if="usage.reservedTokens > 0"
          class="meter-row"
        >
          <dt>进行中预留</dt>
          <dd>+{{ formatTokens(usage.reservedTokens) }}</dd>
        </div>
        <div
          v-if="remaining !== null"
          class="meter-row"
        >
          <dt>今日剩余</dt>
          <dd>{{ formatTokens(remaining) }}</dd>
        </div>
      </dl>

      <p class="meter-note">
        每天 UTC 0 点（北京时间 08:00）重置；每条回答下方可查看本轮明细。
      </p>
    </div>
  </div>
</template>

<style scoped>
.meter {
  position: relative;
  display: inline-flex;
}

.meter-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 9px;
  border: 1px solid var(--color-line);
  border-radius: 999px;
  background: transparent;
  color: var(--color-dim);
  font-size: 11.5px;
  line-height: 1;
  cursor: pointer;
  transition: background-color 0.15s ease, border-color 0.15s ease, color 0.15s ease;
}

.meter-chip:hover,
.meter-chip[aria-expanded='true'] {
  background: var(--color-soft);
  border-color: var(--color-line-strong);
  color: var(--color-ink);
}

.meter-ring {
  width: 16px;
  height: 16px;
  flex-shrink: 0;
}

.meter-ring-track {
  fill: none;
  stroke: var(--color-soft);
  stroke-width: 2.5;
}

.meter-ring-fill {
  fill: none;
  stroke: var(--color-accent);
  stroke-width: 2.5;
  stroke-linecap: round;
  transition: stroke-dasharray 0.3s ease, stroke 0.2s ease;
}

.is-warn .meter-ring-fill {
  stroke: var(--color-warn);
}

.is-danger .meter-ring-fill {
  stroke: var(--color-danger);
}

.meter-text {
  display: inline-flex;
  align-items: baseline;
  gap: 3px;
  font-variant-numeric: tabular-nums;
}

.meter-caption,
.meter-limit {
  color: var(--color-faint);
}

.meter-value {
  color: var(--color-ink);
  font-weight: 600;
}

.meter-panel {
  position: absolute;
  top: calc(100% + 8px);
  right: 0;
  z-index: 40;
  width: min(264px, calc(100vw - 24px));
  padding: 12px 14px;
  border: 1px solid var(--color-line);
  border-radius: 14px;
  background: var(--color-card);
  box-shadow: 0 14px 32px rgba(0, 0, 0, 0.2);
  text-align: left;
}

.meter-panel-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  color: var(--color-ink);
  font-size: 12px;
  font-weight: 600;
}

.meter-panel-date {
  color: var(--color-faint);
  font-family: var(--font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 10.5px;
  font-weight: 400;
}

.meter-panel-total {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 4px 6px;
  margin-top: 8px;
  font-family: var(--font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-variant-numeric: tabular-nums;
}

.meter-panel-used {
  color: var(--color-ink);
  font-size: 18px;
  font-weight: 600;
  line-height: 1.2;
}

.meter-panel-cap {
  color: var(--color-faint);
  font-size: 11.5px;
}

.meter-panel-percent {
  margin-left: auto;
  font-size: 11.5px;
}

.meter-panel-percent.is-normal {
  color: var(--color-accent);
}

.meter-panel-percent.is-warn {
  color: var(--color-warn);
}

.meter-panel-percent.is-danger {
  color: var(--color-danger);
}

.meter-progress {
  height: 6px;
  margin-top: 8px;
  overflow: hidden;
  border-radius: 999px;
  background: var(--color-soft);
}

.meter-progress-fill {
  height: 100%;
  border-radius: 999px;
  background: var(--color-accent);
  transition: width 0.3s ease;
}

.meter-progress-fill.is-warn {
  background: var(--color-warn);
}

.meter-progress-fill.is-danger {
  background: var(--color-danger);
}

.meter-rows {
  margin: 10px 0 0;
  padding-top: 8px;
  border-top: 1px solid var(--color-line);
}

.meter-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 2px 0;
  font-size: 11.5px;
}

.meter-row dt {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--color-dim);
}

.meter-row dd {
  margin: 0;
  color: var(--color-ink);
  font-family: var(--font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-variant-numeric: tabular-nums;
}

.meter-dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
}

.meter-dot.is-input {
  background: var(--color-accent);
}

.meter-dot.is-output {
  background: var(--color-accent-2);
}

.meter-note {
  margin: 8px 0 0;
  color: var(--color-faint);
  font-size: 10.5px;
  line-height: 1.5;
}

@media (max-width: 640px) {
  .meter-caption,
  .meter-limit {
    display: none;
  }
}
</style>
