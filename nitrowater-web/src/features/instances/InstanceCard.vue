<script setup lang="ts">
/**
 * One bound VeloChatX instance card.
 *
 * <p>Full-width stacked card: identity header with an online dot plus compact `label: value` status
 * rows (including the remote state) rendered as rounded value tags.</p>
 */
import { computed } from 'vue'
import type { InstanceOverviewItem } from '../../api/instance'
import PathIcon from '../../shared/ui/PathIcon.vue'
import { toast } from '../../shared/ui/toast'
import { formatTime } from './format'
import type { InstanceCardStatus } from './useInstances'

const props = defineProps<{
  item: InstanceOverviewItem
  status?: InstanceCardStatus
  highlighted?: boolean
}>()

const emit = defineEmits<{
  (event: 'rename', item: InstanceOverviewItem): void
  (event: 'remove', item: InstanceOverviewItem): void
  (event: 'check-status', item: InstanceOverviewItem): void
  (event: 'filter-key', keyId: string): void
}>()

const statusData = computed(() => props.status?.data ?? null)

const stateText = computed(() => {
  if (statusData.value?.state) return statusData.value.state
  if (props.status?.loading) return '查询中…'
  return props.item.online ? '—' : 'OFFLINE'
})

const stateTagClass = computed(() => {
  if (statusData.value?.state === 'RUNNING') return 'border-ok/40 bg-ok/10 text-ok'
  if (statusData.value?.state) return 'border-warn/40 bg-warn/10 text-warn'
  return 'border-line bg-soft text-faint'
})

const playersText = computed(() => {
  const value = statusData.value?.onlinePlayers
  if (value !== undefined && value !== null) return `${value} online`
  if (props.status?.loading) return '查询中…'
  return '—'
})

const pluginVersion = computed(() => statusData.value?.pluginVersion ?? null)
const proxyVersion = computed(() => statusData.value?.proxyVersion ?? null)

async function copyInstanceId(): Promise<void> {
  try {
    await navigator.clipboard.writeText(props.item.instanceId)
    toast.success('已复制实例 UUID')
  } catch {
    toast.warning('复制失败，请手动选中并复制')
  }
}
</script>

<template>
  <article
    :id="`instance-card-${item.instanceId}`"
    class="rounded-[14px] border bg-card px-4 py-3.5 transition"
    :class="highlighted ? 'border-accent/60 ring-2 ring-accent/15' : 'border-line hover:border-line-strong'"
  >
    <header class="flex flex-wrap items-start gap-3">
      <div class="min-w-0 flex-1">
        <div class="flex flex-wrap items-center gap-2">
          <span
            class="size-2 shrink-0 rounded-full"
            :class="item.online ? 'bg-ok' : 'bg-line-strong'"
            :title="item.online ? '在线' : '离线'"
            role="img"
            :aria-label="item.online ? '在线' : '离线'"
          />
          <h3
            class="max-w-full truncate text-[14.5px] font-semibold text-ink"
            :title="item.displayName"
          >
            {{ item.displayName }}
          </h3>
          <button
            type="button"
            class="max-w-[220px] truncate rounded-full border border-line bg-soft px-2 py-0.5 font-mono text-[11.5px] text-faint transition hover:border-line-strong hover:text-accent"
            :title="item.keyId"
            @click="emit('filter-key', item.keyId)"
          >
            {{ item.keyId }}
          </button>
        </div>
        <div class="mt-1 flex flex-wrap items-center gap-x-2 gap-y-0.5 text-[11.5px] text-faint">
          <code
            class="max-w-full truncate font-mono"
            :title="item.instanceId"
          >{{ item.instanceId }}</code>
          <button
            type="button"
            class="shrink-0 text-faint transition hover:text-accent"
            title="复制实例 UUID"
            aria-label="复制实例 UUID"
            @click="copyInstanceId"
          >
            <PathIcon
              path="M8 8h11v11H8zM5 16H3V3h13v2"
              :size="13"
            />
          </button>
          <span class="shrink-0">最近心跳 {{ formatTime(item.lastSeenAt, true) }}</span>
        </div>
      </div>

      <div class="flex shrink-0 items-center gap-1.5 text-[12.5px]">
        <button
          type="button"
          class="text-accent transition hover:underline"
          @click="emit('rename', item)"
        >
          改名
        </button>
        <span class="text-line-strong">·</span>
        <button
          type="button"
          class="text-danger transition hover:underline"
          @click="emit('remove', item)"
        >
          移除
        </button>
      </div>
    </header>

    <dl class="mt-3 grid grid-cols-[64px_minmax(0,1fr)] items-center gap-x-3 gap-y-1.5 text-[12.5px]">
      <dt class="text-faint">
        状态
      </dt>
      <dd>
        <span
          class="inline-flex items-center gap-1.5 rounded-[7px] border px-2 py-0.5 font-mono text-[11.5px]"
          :class="stateTagClass"
          :title="status?.checkedAt ? `${status.checkedAt} 查询` : undefined"
        >
          <span
            class="size-1.5 rounded-full bg-current"
            aria-hidden="true"
          />
          {{ stateText }}
        </span>
      </dd>

      <dt class="text-faint">
        在线玩家
      </dt>
      <dd>
        <span
          class="inline-flex items-center rounded-[7px] border px-2 py-0.5 text-[11.5px]"
          :class="statusData
            ? 'border-accent/30 bg-accent/10 text-accent'
            : 'border-line bg-soft text-faint'"
        >
          {{ playersText }}
        </span>
      </dd>

      <dt class="text-faint">
        插件版本
      </dt>
      <dd class="min-w-0">
        <span
          class="inline-block max-w-full truncate rounded-[7px] border px-2 py-0.5 font-mono text-[11.5px] align-middle"
          :class="pluginVersion
            ? 'border-line bg-soft text-dim'
            : 'border-line bg-soft text-faint'"
          :title="pluginVersion ?? undefined"
        >
          {{ pluginVersion ?? '—' }}
        </span>
      </dd>

      <dt class="text-faint">
        代理版本
      </dt>
      <dd class="min-w-0">
        <span
          class="inline-block max-w-full truncate rounded-[7px] border px-2 py-0.5 font-mono text-[11.5px] align-middle"
          :class="proxyVersion
            ? 'border-line bg-soft text-dim'
            : 'border-line bg-soft text-faint'"
          :title="proxyVersion ?? undefined"
        >
          {{ proxyVersion ?? '—' }}
        </span>
      </dd>
    </dl>

    <p
      v-if="status?.error"
      class="mt-2 flex flex-wrap items-center gap-1.5 text-[11.5px] text-danger"
    >
      <span>{{ status.error }}</span>
      <button
        v-if="item.online"
        type="button"
        class="text-accent transition hover:underline disabled:opacity-50"
        :disabled="status.loading"
        @click="emit('check-status', item)"
      >
        重试
      </button>
    </p>
  </article>
</template>
