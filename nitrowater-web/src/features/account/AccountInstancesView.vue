<script setup lang="ts">
/**
 * Personal-centre instance management.
 *
 * <p>Each card shows the registry identity plus the plugin's read-only {@code status} snapshot
 * (state, online players, plugin version, proxy version). Status is loaded on page entry and on
 * the header refresh action; offline instances stay visible with their registry metadata.</p>
 */
import { computed, nextTick, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuth } from '../../auth/useAuth'
import AppDialog from '../../shared/ui/AppDialog.vue'
import PathIcon from '../../shared/ui/PathIcon.vue'
import { confirm } from '../../shared/ui/confirm'
import { toast } from '../../shared/ui/toast'
import {
  myInstanceRemove,
  myInstanceRename,
  myInstanceStatus,
  type InstanceOverviewItem,
} from '../../api/instance'
import InstanceCard from '../instances/InstanceCard.vue'
import type { InstanceCardStatus } from '../instances/useInstances'
import {
  credentialIdOf,
  credentialIndex,
  instances,
  instancesLoading,
  loadCredentialIndex,
  loadInstances,
  loadError,
} from '../instances/useInstances'

const route = useRoute()
const router = useRouter()
const { session } = useAuth()

const keyword = ref('')
const keyFilter = ref('')
const refreshing = ref(false)
const statusMap = reactive<Record<string, InstanceCardStatus>>({})

const renameOpen = ref(false)
const renaming = ref(false)
const renameTarget = ref<InstanceOverviewItem | null>(null)
const renameForm = reactive({ displayName: '' })

const highlightedId = computed(() => (typeof route.query.instance === 'string' ? route.query.instance : ''))

const refreshingState = computed(() => refreshing.value || instancesLoading.value)

const visibleInstances = computed(() => {
  const q = keyword.value.trim().toLowerCase()
  return instances.value.filter((row) => {
    if (keyFilter.value && row.keyId !== keyFilter.value) return false
    if (!q) return true
    return row.displayName.toLowerCase().includes(q)
      || row.instanceId.toLowerCase().includes(q)
      || (row.bootId ?? '').toLowerCase().includes(q)
  })
})

const onlineVisibleCount = computed(() => visibleInstances.value.filter((row) => row.online).length)

watch(
  () => route.query.key,
  (value) => {
    const next = typeof value === 'string' ? value : ''
    if (next !== keyFilter.value) keyFilter.value = next
  },
  { immediate: true },
)

watch(
  () => session.value?.authenticated,
  (authenticated) => {
    if (authenticated) void loadPage()
  },
  { immediate: true },
)

watch(
  () => route.query.instance,
  (value) => {
    if (typeof value === 'string' && value) void scrollToHighlighted()
  },
)

function nowLabel(): string {
  return new Date().toLocaleTimeString('zh-CN', { hour12: false })
}

async function checkStatus(row: InstanceOverviewItem): Promise<void> {
  const current = statusMap[row.instanceId]
  if (current?.loading) return
  statusMap[row.instanceId] = {
    loading: true,
    data: current?.data ?? null,
    error: '',
    checkedAt: current?.checkedAt ?? '',
  }
  try {
    const data = await myInstanceStatus(row.instanceId)
    statusMap[row.instanceId] = {
      loading: false,
      data,
      error: '',
      checkedAt: nowLabel(),
    }
  } catch (cause) {
    statusMap[row.instanceId] = {
      loading: false,
      data: null,
      error: cause instanceof Error ? cause.message : String(cause),
      checkedAt: nowLabel(),
    }
  }
}

async function refreshStatuses(): Promise<void> {
  const rows = [...instances.value]
  const liveIds = new Set(rows.map((row) => row.instanceId))
  for (const id of Object.keys(statusMap)) {
    if (!liveIds.has(id)) delete statusMap[id]
  }
  await Promise.all(rows.map(async (row) => {
    if (!row.online) {
      delete statusMap[row.instanceId]
      return
    }
    await checkStatus(row)
  }))
}

async function loadPage(force = false): Promise<void> {
  refreshing.value = true
  try {
    await Promise.all([loadInstances(force), loadCredentialIndex(force)])
    await refreshStatuses()
    await scrollToHighlighted()
  } finally {
    refreshing.value = false
  }
}

async function scrollToHighlighted(): Promise<void> {
  const id = highlightedId.value
  if (!id) return
  await nextTick()
  document.getElementById(`instance-card-${id}`)?.scrollIntoView({
    behavior: 'smooth',
    block: 'center',
  })
}

function applyKeyFilter(value: string): void {
  keyFilter.value = value
  void router.replace({
    path: '/account/instances',
    query: value ? { key: value } : {},
  })
}

function clearFilters(): void {
  keyword.value = ''
  applyKeyFilter('')
}

/** Rename / remove are keyed by credential, so make sure the key index is loaded first. */
async function requireCredentialId(row: InstanceOverviewItem): Promise<number | null> {
  const known = credentialIdOf(row.keyId)
  if (known != null) return known
  await loadCredentialIndex(true)
  return credentialIdOf(row.keyId)
}

function openRename(row: InstanceOverviewItem): void {
  renameTarget.value = row
  renameForm.displayName = row.displayName
  renameOpen.value = true
}

async function submitRename(): Promise<void> {
  const row = renameTarget.value
  if (!row || renaming.value) return
  const name = renameForm.displayName.trim()
  if (!name) {
    toast.warning('显示名不能为空')
    return
  }
  renaming.value = true
  try {
    const credentialId = await requireCredentialId(row)
    if (credentialId == null) {
      toast.error('找不到该实例所属的 Key，请刷新后重试')
      return
    }
    const updated = await myInstanceRename(credentialId, row.instanceId, name)
    row.displayName = updated.displayName
    renameOpen.value = false
    toast.success('已改名')
  } catch (cause) {
    toast.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    renaming.value = false
  }
}

async function removeInstance(row: InstanceOverviewItem): Promise<void> {
  if (!(await confirm({
    title: '移除实例',
    message: `移除「${row.displayName}」并释放槽位？该机器下次心跳会重新登记。`,
    confirmText: '移除',
    danger: true,
  }))) return
  try {
    const credentialId = await requireCredentialId(row)
    if (credentialId == null) {
      toast.error('找不到该实例所属的 Key，请刷新后重试')
      return
    }
    await myInstanceRemove(credentialId, row.instanceId)
    delete statusMap[row.instanceId]
    toast.success('实例已移除')
    await loadInstances(true)
    await refreshStatuses()
  } catch (cause) {
    toast.error(cause instanceof Error ? cause.message : String(cause))
  }
}
</script>

<template>
  <section class="space-y-4">
    <header class="flex flex-wrap items-end justify-between gap-4">
      <div>
        <h2 class="text-base font-semibold text-ink">
          实例管理
        </h2>
        <p class="mt-1 max-w-[640px] text-xs leading-5 text-faint">
          查看已绑定的 VeloChatX 实例与只读运行状态。状态来自插件暴露的 status RPC，页面打开或点击刷新时获取。
        </p>
      </div>
      <button
        type="button"
        class="btn btn-sm"
        :disabled="refreshingState"
        @click="loadPage(true)"
      >
        <PathIcon
          path="M23 4v6h-6M1 20v-6h6M3.51 9a9 9 0 0 1 14.85-3.36L23 10M1 14l4.64 4.36A9 9 0 0 0 20.49 15"
          :size="13"
        />
        {{ refreshingState ? '刷新中…' : '刷新状态' }}
      </button>
    </header>

    <p
      v-if="loadError"
      class="rounded-lg border border-danger/30 bg-danger/5 px-4 py-3 text-sm text-danger"
    >
      {{ loadError }}
    </p>

    <div
      v-if="instances.length > 0 || keyword || keyFilter"
      class="flex flex-wrap items-center gap-3 rounded-[14px] border border-line bg-card p-4"
    >
      <label class="flex items-center gap-2 text-[13px] text-dim">
        关键词
        <input
          v-model.trim="keyword"
          class="input w-[220px]"
          placeholder="显示名 / UUID / bootId"
        >
      </label>
      <label class="flex items-center gap-2 text-[13px] text-dim">
        API Key
        <select
          class="select w-[220px]"
          :value="keyFilter"
          @change="applyKeyFilter(($event.target as HTMLSelectElement).value)"
        >
          <option value="">
            全部 Key
          </option>
          <option
            v-for="row in credentialIndex"
            :key="row.keyId"
            :value="row.keyId"
          >
            {{ row.keyId }}
          </option>
        </select>
      </label>
      <span class="ml-auto text-[12px] text-faint">
        共 {{ visibleInstances.length }} 台 · 在线 {{ onlineVisibleCount }}
      </span>
    </div>

    <div
      v-if="instancesLoading && instances.length === 0"
      class="panel py-10 text-center text-[13px] text-faint"
    >
      正在加载实例…
    </div>

    <div
      v-else-if="instances.length === 0"
      class="rounded-[14px] border border-dashed border-line bg-card/60 px-6 py-10 text-center"
    >
      <div class="mx-auto grid size-11 place-items-center rounded-full border border-line bg-soft text-dim">
        <PathIcon
          path="M4 4h16v6H4zM4 14h16v6H4zM8 7h.01M8 17h.01"
          :size="20"
        />
      </div>
      <h3 class="mt-3 text-[14px] font-semibold text-ink">
        还没有绑定的实例
      </h3>
      <p class="mx-auto mt-1.5 max-w-[520px] text-xs leading-5 text-faint">
        先在 API Key 管理创建一把 Key，然后在 VeloChatX 中执行
        <code class="rounded bg-soft px-1.5 py-0.5 font-mono text-[11px] text-ink">/velochatx remote set &lt;key&gt;</code>。
        插件首次心跳后会自动登记到这里，每把 Key 最多绑定 3 台实例。
      </p>
      <router-link
        to="/account/keys"
        class="btn btn-primary btn-sm mt-4"
      >
        前往 API Key 管理
      </router-link>
    </div>

    <div
      v-else-if="visibleInstances.length === 0"
      class="panel flex flex-col items-center gap-3 py-10 text-center text-[13px] text-faint"
    >
      <span>没有匹配的实例，试试清空关键词或切换 API Key。</span>
      <button
        type="button"
        class="btn btn-sm"
        @click="clearFilters"
      >
        清空筛选
      </button>
    </div>

    <div
      v-else
      class="flex flex-col gap-3"
    >
      <InstanceCard
        v-for="row in visibleInstances"
        :key="row.instanceId"
        :item="row"
        :status="statusMap[row.instanceId]"
        :highlighted="highlightedId === row.instanceId"
        @rename="openRename"
        @remove="removeInstance"
        @check-status="checkStatus"
        @filter-key="applyKeyFilter"
      />
    </div>

    <AppDialog
      v-model="renameOpen"
      title="重命名实例"
      description="显示名在同一用户下唯一，便于在实例列表中辨认。"
      confirm-text="保存"
      :confirm-loading="renaming"
      width="420px"
      @confirm="submitRename"
    >
      <input
        v-model="renameForm.displayName"
        class="input w-full"
        maxlength="64"
        placeholder="显示名（同一用户下唯一）"
      >
    </AppDialog>
  </section>
</template>
