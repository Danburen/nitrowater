<script setup lang="ts">
/**
 * Machine panel — every instance the caller may see, with its live state.
 *
 * <p>Rows link straight into the terminal (`?instance=<uuid>`); the keys tab links here with
 * `?key=<kid>` when a credential row is clicked. Rename / removal still go through the
 * credential-scoped endpoints, so the panel resolves `keyId → credential id` from the shared key
 * list instead of asking the server for a second lookup.</p>
 */
import { computed, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppDialog from '../../shared/ui/AppDialog.vue'
import { confirm } from '../../shared/ui/confirm'
import { toast } from '../../shared/ui/toast'
import {
  myInstanceRemove,
  myInstanceRename,
  type InstanceOverviewItem,
} from '../../api/instance'
import {
  credentialIdOf,
  credentialIndex,
  instances,
  instancesLoading,
  loadCredentialIndex,
  loadError,
  loadInstances,
} from './useInstances'

const route = useRoute()
const router = useRouter()

const keyword = ref('')
const keyFilter = ref('')

const renameOpen = ref(false)
const renaming = ref(false)
const renameTarget = ref<InstanceOverviewItem | null>(null)
const renameForm = reactive({ displayName: '' })

/** @param value ISO timestamp @returns a local `YYYY-MM-DD HH:mm:ss` label, or an em dash */
function formatTime(value: string | null): string {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '—'
  return date.toLocaleString('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  })
}

/** Credential rows are labelled by their remark only; the masked key is a fallback for unnamed keys. */
const keyLabel = computed<Map<string, string>>(() => {
  const map = new Map<string, string>()
  for (const row of credentialIndex.value) {
    map.set(row.keyId, row.remark?.trim() || `${row.keyPrefix}…${row.keyLast4}`)
  }
  return map
})

const visible = computed(() => {
  const q = keyword.value.trim().toLowerCase()
  return instances.value.filter((row) => {
    if (keyFilter.value && row.keyId !== keyFilter.value) return false
    if (!q) return true
    return row.displayName.toLowerCase().includes(q)
      || row.instanceId.toLowerCase().includes(q)
      || (row.bootId ?? '').toLowerCase().includes(q)
  })
})

const onlineCount = computed(() => visible.value.filter((row) => row.online).length)

/** Keeps `?key=` and the dropdown in sync in both directions (tab jump / manual pick). */
watch(
  () => route.query.key,
  (value) => {
    const next = typeof value === 'string' ? value : ''
    if (next !== keyFilter.value) keyFilter.value = next
  },
  { immediate: true },
)

function applyKeyFilter(value: string): void {
  keyFilter.value = value
  void router.replace({
    path: '/my-instances/instances',
    query: value ? { key: value } : {},
  })
}

function refresh(): void {
  void loadInstances(true)
}

function openTerminal(row: InstanceOverviewItem): void {
  void router.push({ path: '/my-instances/terminal', query: { instance: row.instanceId } })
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
      toast.error('找不到该实例所属的凭据，请刷新后重试')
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
      toast.error('找不到该实例所属的凭据，请刷新后重试')
      return
    }
    await myInstanceRemove(credentialId, row.instanceId)
    toast.success('实例已移除')
    await loadInstances(true)
  } catch (cause) {
    toast.error(cause instanceof Error ? cause.message : String(cause))
  }
}
</script>

<template>
  <div class="space-y-4">
    <p
      v-if="loadError"
      class="rounded-lg border border-danger/30 bg-danger/5 px-4 py-3 text-sm text-danger"
    >
      {{ loadError }}
    </p>

    <section class="panel">
      <div class="flex flex-wrap items-center gap-3">
        <label class="flex items-center gap-2 text-[13px] text-dim">
          关键词
          <input
            v-model.trim="keyword"
            class="input w-[220px]"
            placeholder="显示名 / UUID / bootId"
          >
        </label>
        <label class="flex items-center gap-2 text-[13px] text-dim">
          凭据
          <select
            class="select w-[240px]"
            :value="keyFilter"
            @change="applyKeyFilter(($event.target as HTMLSelectElement).value)"
          >
            <option value="">
              全部凭据
            </option>
            <option
              v-for="row in credentialIndex"
              :key="row.keyId"
              :value="row.keyId"
            >
              {{ keyLabel.get(row.keyId) }}
            </option>
          </select>
        </label>
        <button
          class="btn ml-auto"
          :disabled="instancesLoading"
          @click="refresh"
        >
          {{ instancesLoading ? '刷新中…' : '刷新' }}
        </button>
      </div>
    </section>

    <section class="overflow-hidden rounded-[14px] border border-line bg-card">
      <div class="flex flex-wrap items-baseline justify-between gap-3 border-b border-line px-4 py-3">
        <div class="flex flex-wrap items-baseline gap-3">
          <h2 class="text-[13.5px] font-semibold text-ink">
            实例
          </h2>
          <span class="text-[12px] text-faint">
            共 {{ visible.length }} 台 · 在线 {{ onlineCount }}
          </span>
        </div>
        <span class="text-[11.5px] text-faint">
          在线 = 插件命令流仍连着；心跳只说明最近上报时间。
        </span>
      </div>

      <div class="overflow-x-auto">
        <table class="w-full min-w-[880px] text-left text-[13px]">
          <thead class="border-b border-line text-[12px] text-faint">
            <tr>
              <th class="px-4 py-2.5 font-medium">
                显示名
              </th>
              <th class="px-4 py-2.5 font-medium">
                状态
              </th>
              <th class="px-4 py-2.5 font-medium">
                实时
              </th>
              <th class="px-4 py-2.5 font-medium">
                最近心跳
              </th>
              <th class="px-4 py-2.5 font-medium">
                凭据
              </th>
              <th class="sticky right-0 z-10 bg-card px-4 py-2.5 text-right font-medium shadow-[inset_1px_0_0_var(--color-line)]">
                操作
              </th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="row in visible"
              :key="row.instanceId"
              class="group border-b border-line last:border-0 hover:bg-soft"
            >
              <td class="px-4 py-3 align-top">
                <p class="font-medium text-ink">
                  {{ row.displayName }}
                </p>
                <p class="mt-0.5 font-mono text-[11.5px] text-faint">
                  {{ row.instanceId }}
                </p>
              </td>
              <td class="px-4 py-3 align-top">
                <span class="inline-flex items-center gap-1.5 text-[12.5px]">
                  <span
                    class="size-1.5 rounded-full"
                    :class="row.online ? 'bg-ok' : 'bg-line-strong'"
                  />
                  <span :class="row.online ? 'text-ink' : 'text-faint'">
                    {{ row.online ? '在线' : '离线' }}
                  </span>
                </span>
                <p
                  v-if="row.viewers > 0"
                  class="mt-0.5 text-[11.5px] text-faint"
                >
                  {{ row.viewers }} 个页面在看
                </p>
              </td>
              <td class="px-4 py-3 align-top font-mono text-[12px] text-dim">
                <template v-if="row.status">
                  <p>玩家 {{ row.status.onlinePlayers ?? '—' }}</p>
                  <p class="text-[11.5px] text-faint">
                    服务器 {{ row.status.servers ?? '—' }}/{{ row.status.declaredServers ?? '—' }}
                  </p>
                </template>
                <span
                  v-else
                  class="text-[11.5px] text-faint"
                >无状态帧</span>
              </td>
              <td class="px-4 py-3 align-top text-[12.5px] text-dim">
                {{ formatTime(row.lastSeenAt) }}
              </td>
              <td class="px-4 py-3 align-top text-[12px] text-dim">
                <span
                  class="block max-w-[200px] truncate"
                  :title="keyLabel.get(row.keyId) ?? row.keyId"
                >{{ keyLabel.get(row.keyId) ?? row.keyId }}</span>
              </td>
              <td class="sticky right-0 z-10 whitespace-nowrap bg-card px-4 py-3 text-right align-top shadow-[inset_1px_0_0_var(--color-line)] group-hover:bg-soft">
                <button
                  type="button"
                  class="text-[12.5px] text-accent transition hover:underline"
                  @click="openTerminal(row)"
                >
                  终端
                </button>
                <span class="mx-2 text-line-strong">|</span>
                <button
                  type="button"
                  class="text-[12.5px] text-accent transition hover:underline"
                  @click="openRename(row)"
                >
                  改名
                </button>
                <span class="mx-2 text-line-strong">|</span>
                <button
                  type="button"
                  class="text-[12.5px] text-danger transition hover:underline"
                  @click="removeInstance(row)"
                >
                  移除
                </button>
              </td>
            </tr>

            <tr v-if="instancesLoading && instances.length === 0">
              <td
                colspan="6"
                class="px-4 py-10 text-center text-[13px] text-faint"
              >
                正在加载实例…
              </td>
            </tr>
            <tr v-else-if="visible.length === 0">
              <td
                colspan="6"
                class="px-4 py-10 text-center text-[13px] text-faint"
              >
                <template v-if="instances.length === 0">
                  尚无实例：在插件里执行 <code class="font-mono">vcx remote set &lt;key&gt;</code> 后，首次心跳会自动登记。
                </template>
                <template v-else>
                  没有匹配的实例，试试清空关键词或切换凭据。
                </template>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <AppDialog
      v-model="renameOpen"
      title="重命名实例"
      description="显示名在同一用户下唯一，终端里可以直接用它寻址。"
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
  </div>
</template>
