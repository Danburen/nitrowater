<script setup lang="ts">
/**
 * Epoch <-> wall-clock converter.
 *
 * <p>Both fields are editable and drive each other: typing a `YYYY-MM-DD HH:mm:ss` value updates
 * the unix timestamp, typing a timestamp rewrites the date-time. All parsing/formatting lives in
 * `lib/epoch.ts`; this component only owns the two inputs, the zone mode and the copy actions.</p>
 */
import { computed, ref } from 'vue'
import PageShell from '../../../shared/ui/PageShell.vue'
import TextField from '../../../shared/ui/TextField.vue'
import UiIcon from '../../../shared/ui/UiIcon.vue'
import UiTooltip from '../../../shared/ui/UiTooltip.vue'
import { toast } from '../../../shared/ui/toast'
import {
  formatDateTime,
  formatIso,
  formatRelative,
  formatRfc2822,
  localOffsetLabel,
  parseDateTime,
  parseEpoch,
  type ZoneMode,
} from '../lib/epoch'

interface ResultRow {
  label: string
  value: string
}

const zoneOptions = [
  { key: 'local', label: '本地时间' },
  { key: 'utc', label: 'UTC' },
] as const satisfies ReadonlyArray<{ key: ZoneMode, label: string }>

const zone = ref<ZoneMode>('local')
const initialMs = Date.now()
const datetimeText = ref(formatDateTime(initialMs, 'local'))
const epochText = ref(String(Math.floor(initialMs / 1000)))
/** Which field the user touched last; the zone switch recomputes from that side. */
const lastSource = ref<'datetime' | 'epoch'>('datetime')
const dateError = ref('')
const epochError = ref('')

const parsedDateTime = computed(() => parseDateTime(datetimeText.value, zone.value))
const parsedEpoch = computed(() => parseEpoch(epochText.value))

/** Canonical value both panels render; `null` while the edited side is invalid. */
const canonicalMs = computed<number | null>(() => {
  if (lastSource.value === 'datetime') return parsedDateTime.value?.epochMs ?? null
  return parsedEpoch.value?.epochMs ?? null
})

const zoneLabel = computed(() =>
  zone.value === 'utc' ? 'UTC' : `本地 · ${localOffsetLabel(canonicalMs.value ?? Date.now())}`,
)

const dateRows = computed<ResultRow[]>(() => {
  const ms = canonicalMs.value
  if (ms === null) return []
  return [
    { label: 'Unix 秒', value: String(Math.floor(ms / 1000)) },
    { label: 'Unix 毫秒', value: String(ms) },
  ]
})

const epochRows = computed<ResultRow[]>(() => {
  const ms = canonicalMs.value
  if (ms === null) return []
  return [
    { label: 'UTC', value: formatDateTime(ms, 'utc') },
    { label: `本地（${localOffsetLabel(ms)}）`, value: formatDateTime(ms, 'local') },
    { label: 'ISO 8601', value: formatIso(ms) },
    { label: '相对现在', value: formatRelative(ms) },
  ]
})

const referenceRows = computed<ResultRow[]>(() => {
  const ms = canonicalMs.value
  if (ms === null) return []
  const seconds = Math.floor(ms / 1000)
  return [
    { label: 'Unix 秒', value: String(seconds) },
    { label: 'Unix 毫秒', value: String(ms) },
    { label: 'ISO 8601', value: formatIso(ms) },
    { label: 'RFC 2822', value: formatRfc2822(ms) },
    { label: 'MySQL', value: `FROM_UNIXTIME(${seconds})` },
    { label: 'Java', value: `Instant.ofEpochSecond(${seconds}L)` },
    { label: 'Shell', value: `date -d @${seconds}` },
  ]
})

const parsedUnitLabel = computed(() => {
  if (lastSource.value !== 'epoch' || !parsedEpoch.value) return ''
  return parsedEpoch.value.unit === 'seconds' ? '按秒解析' : '按毫秒解析'
})

function onDatetimeInput(value: string): void {
  datetimeText.value = value
  lastSource.value = 'datetime'
  const parsed = parseDateTime(value, zone.value)
  dateError.value = parsed ? '' : '无法识别，示例：2026-12-06 14:30:00'
  epochText.value = parsed ? String(Math.floor(parsed.epochMs / 1000)) : ''
  epochError.value = ''
}

function onEpochInput(value: string): void {
  epochText.value = value
  lastSource.value = 'epoch'
  const parsed = parseEpoch(value)
  epochError.value = parsed ? '' : '请输入数字时间戳（秒或毫秒）'
  datetimeText.value = parsed ? formatDateTime(parsed.epochMs, zone.value) : ''
  dateError.value = ''
}

/** Re-derive the other field when the interpretation mode changes. */
function setZone(mode: ZoneMode): void {
  if (zone.value === mode) return
  zone.value = mode
  if (lastSource.value === 'datetime') {
    if (parsedDateTime.value) {
      epochText.value = String(Math.floor(parsedDateTime.value.epochMs / 1000))
    }
  } else if (parsedEpoch.value) {
    datetimeText.value = formatDateTime(parsedEpoch.value.epochMs, mode)
  }
}

function setNow(): void {
  const ms = Date.now()
  datetimeText.value = formatDateTime(ms, zone.value)
  epochText.value = String(Math.floor(ms / 1000))
  lastSource.value = 'datetime'
  dateError.value = ''
  epochError.value = ''
}

async function copy(value: string, label: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(value)
    toast.success(`已复制${label}`)
  } catch {
    toast.error('复制失败，请手动选择复制')
  }
}
</script>

<template>
  <PageShell
    title="EPOCH 时间戳转换"
    desc="YYYY-MM-DD HH:mm:ss 与 Unix 时间戳双向转换，同时给出 UTC / 本地时间与常用编程格式。全部本地计算。"
  >
    <div class="grid gap-4 lg:grid-cols-2">
      <!-- Date-time -> epoch -->
      <section class="panel flex flex-col gap-3">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h2 class="text-sm font-semibold text-ink">
              日期时间 → 时间戳
            </h2>
            <p class="mt-0.5 text-[12.5px] text-dim">
              按所选时区解读输入，输入框也可直接带 <code>Z</code> / <code>+08:00</code>
            </p>
          </div>
          <button
            type="button"
            class="btn"
            @click="setNow"
          >
            现在
          </button>
        </div>

        <TextField
          :model-value="datetimeText"
          mono
          placeholder="2026-12-06 14:30:00"
          aria-label="日期时间"
          @update:model-value="onDatetimeInput"
        />

        <div class="flex flex-wrap items-center gap-2">
          <div class="flex flex-wrap items-center gap-1.5">
            <button
              v-for="item in zoneOptions"
              :key="item.key"
              type="button"
              class="rounded-[8px] border px-3 py-1.5 text-[12.5px] transition"
              :class="zone === item.key ? 'border-accent bg-accent/10 text-accent' : 'border-line bg-soft text-dim hover:text-ink'"
              @click="setZone(item.key)"
            >
              {{ item.label }}
            </button>
          </div>
          <span class="text-[12px] text-faint">{{ zoneLabel }}</span>
        </div>

        <p
          v-if="dateError"
          class="rounded-[9px] border border-danger/40 bg-danger/10 px-3 py-2 text-[12.5px] text-danger"
        >
          {{ dateError }}
        </p>
        <p
          v-else-if="parsedDateTime?.explicitZone"
          class="rounded-[9px] border border-line bg-soft px-3 py-2 text-[12.5px] text-dim"
        >
          输入自带时区后缀，已忽略上面的时区选择。
        </p>

        <div
          v-if="dateRows.length"
          class="divide-y divide-line border-t border-line"
        >
          <div
            v-for="row in dateRows"
            :key="row.label"
            class="flex items-center gap-3 py-2.5"
          >
            <span class="w-24 shrink-0 text-[12.5px] text-dim">{{ row.label }}</span>
            <code class="min-w-0 flex-1 truncate font-mono text-[13.5px] text-ink">{{ row.value }}</code>
            <UiTooltip :text="`复制${row.label}`">
              <button
                type="button"
                class="icon-btn"
                :aria-label="`复制${row.label}`"
                @click="copy(row.value, row.label)"
              >
                <UiIcon
                  name="copy"
                  :size="15"
                />
              </button>
            </UiTooltip>
          </div>
        </div>
      </section>

      <!-- Epoch -> date-time -->
      <section class="panel flex flex-col gap-3">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h2 class="text-sm font-semibold text-ink">
              时间戳 → 日期时间
            </h2>
            <p class="mt-0.5 text-[12.5px] text-dim">
              10 位按秒、13 位按毫秒自动识别，也支持小数与负数
            </p>
          </div>
          <span
            v-if="parsedUnitLabel"
            class="tag"
          >{{ parsedUnitLabel }}</span>
        </div>

        <TextField
          :model-value="epochText"
          mono
          placeholder="1796519400"
          aria-label="Unix 时间戳"
          @update:model-value="onEpochInput"
        />

        <p
          v-if="epochError"
          class="rounded-[9px] border border-danger/40 bg-danger/10 px-3 py-2 text-[12.5px] text-danger"
        >
          {{ epochError }}
        </p>

        <div
          v-if="epochRows.length"
          class="divide-y divide-line border-t border-line"
        >
          <div
            v-for="row in epochRows"
            :key="row.label"
            class="flex items-center gap-3 py-2.5"
          >
            <span class="w-32 shrink-0 truncate text-[12.5px] text-dim">{{ row.label }}</span>
            <code class="min-w-0 flex-1 truncate font-mono text-[13.5px] text-ink">{{ row.value }}</code>
            <UiTooltip :text="`复制${row.label}`">
              <button
                type="button"
                class="icon-btn"
                :aria-label="`复制${row.label}`"
                @click="copy(row.value, row.label)"
              >
                <UiIcon
                  name="copy"
                  :size="15"
                />
              </button>
            </UiTooltip>
          </div>
        </div>
      </section>
    </div>

    <!-- Reference formats -->
    <section class="panel mt-4 flex flex-col gap-3">
      <div class="flex flex-wrap items-baseline justify-between gap-2">
        <h2 class="text-sm font-semibold text-ink">
          常用格式
        </h2>
        <span class="text-[12px] text-faint">
          基于当前结果，点击右侧按钮复制
        </span>
      </div>

      <div
        v-if="referenceRows.length"
        class="grid gap-x-6 md:grid-cols-2"
      >
        <div
          v-for="row in referenceRows"
          :key="row.label"
          class="flex items-center gap-3 border-b border-line py-2.5"
        >
          <span class="w-24 shrink-0 text-[12.5px] text-dim">{{ row.label }}</span>
          <code class="min-w-0 flex-1 truncate font-mono text-[13px] text-ink">{{ row.value }}</code>
          <UiTooltip :text="`复制${row.label}`">
            <button
              type="button"
              class="icon-btn"
              :aria-label="`复制${row.label}`"
              @click="copy(row.value, row.label)"
            >
              <UiIcon
                name="copy"
                :size="15"
              />
            </button>
          </UiTooltip>
        </div>
      </div>
      <p
        v-else
        class="text-[12.5px] text-faint"
      >
        输入合法的日期时间或时间戳后，这里会列出对应的常用格式。
      </p>
    </section>
  </PageShell>
</template>
