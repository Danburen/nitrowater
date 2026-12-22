<script setup lang="ts">
/**
 * Personal-centre API Key management list.
 *
 * <p>A compact DeepSeek-style list: masked key identity, bound-instance dropdown (hover or click)
 * and lifecycle actions. The plaintext key is shown once right after creation.</p>
 */
import { computed, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useAuth } from '../../auth/useAuth'
import AppDialog from '../../shared/ui/AppDialog.vue'
import PathIcon from '../../shared/ui/PathIcon.vue'
import { confirm } from '../../shared/ui/confirm'
import { toast } from '../../shared/ui/toast'
import {
  myInstanceIssueCredential,
  myInstanceRenameCredential,
  myInstanceRevokeCredential,
  type InstanceCredential,
} from '../../api/instance'
import BoundInstancesMenu from '../instances/BoundInstancesMenu.vue'
import { credentialStatusLabel, formatTime } from '../instances/format'
import {
  credentials,
  credentialsLoading,
  credentialsPages,
  credentialsTotal,
  instancesByKeyId,
  instancesLoading,
  keyQuery,
  loadCredentialIndex,
  loadCredentials,
  loadInstances,
  loadError,
} from '../instances/useInstances'

const router = useRouter()
const { session } = useAuth()

const refreshing = ref(false)
const issueOpen = ref(false)
const issuing = ref(false)
const issueForm = reactive({ remark: '' })
const issuedKey = ref('')
const renameOpen = ref(false)
const renaming = ref(false)
const renameTarget = ref<InstanceCredential | null>(null)
const renameForm = reactive({ remark: '' })

const busy = computed(() => refreshing.value || credentialsLoading.value || instancesLoading.value)

watch(
  () => session.value?.authenticated,
  (authenticated) => {
    if (!authenticated) return
    void loadCredentials()
    void loadCredentialIndex()
    void loadInstances()
  },
  { immediate: true },
)

function boundInstancesFor(keyId: string) {
  return instancesByKeyId.value.get(keyId) ?? []
}

async function refreshAll(): Promise<void> {
  refreshing.value = true
  try {
    await Promise.all([
      loadCredentials(true),
      loadCredentialIndex(true),
      loadInstances(true),
    ])
  } finally {
    refreshing.value = false
  }
}

function openIssue(): void {
  issueForm.remark = ''
  issueOpen.value = true
}

async function submitIssue(): Promise<void> {
  if (issuing.value) return
  issuing.value = true
  try {
    const result = await myInstanceIssueCredential({
      remark: issueForm.remark.trim() || null,
    })
    issueOpen.value = false
    issuedKey.value = result.apiKey
    await Promise.all([loadCredentials(true), loadCredentialIndex(true), loadInstances(true)])
  } catch (cause) {
    toast.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    issuing.value = false
  }
}

async function copyKey(): Promise<void> {
  if (!issuedKey.value) return
  try {
    await navigator.clipboard.writeText(issuedKey.value)
    toast.success('已复制到剪贴板')
  } catch {
    toast.warning('复制失败，请手动选中并复制')
  }
}

function openRename(row: InstanceCredential): void {
  renameTarget.value = row
  renameForm.remark = row.remark ?? ''
  renameOpen.value = true
}

async function submitRename(): Promise<void> {
  const row = renameTarget.value
  if (!row || renaming.value) return
  renaming.value = true
  try {
    const remark = renameForm.remark.trim() || null
    await myInstanceRenameCredential(row.id, remark)
    renameOpen.value = false
    toast.success('API Key 已改名')
    await Promise.all([loadCredentials(true), loadCredentialIndex(true)])
  } catch (cause) {
    toast.error(cause instanceof Error ? cause.message : String(cause))
  } finally {
    renaming.value = false
  }
}

async function revoke(row: InstanceCredential): Promise<void> {
  if (!(await confirm({
    title: '销毁 API Key',
    message: `销毁 ${row.keyId}？该 Key 下的实例会立即停止鉴权并解除绑定。`,
    confirmText: '销毁',
    danger: true,
  }))) return
  try {
    await myInstanceRevokeCredential(row.id)
    toast.success('API Key 已销毁')
    await Promise.all([loadCredentials(true), loadCredentialIndex(true), loadInstances(true)])
  } catch (cause) {
    toast.error(cause instanceof Error ? cause.message : String(cause))
  }
}

function openInstances(instanceId: string): void {
  void router.push({ path: '/account/instances', query: { instance: instanceId } })
}

function pageTo(oneBased: number): void {
  keyQuery.page = Math.max(0, oneBased - 1)
  void loadCredentials(true)
}
</script>

<template>
  <section class="space-y-4">
    <header class="flex flex-wrap items-end justify-between gap-4">
      <div>
        <h2 class="text-base font-semibold text-ink">
          API Key 管理
        </h2>
        <p class="mt-1 max-w-[640px] text-xs leading-5 text-faint">
          签发用于连接 VeloChatX 的 API Key。明文只在创建时显示一次，一把 Key 最多绑定 3 台实例。
        </p>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <button
          type="button"
          class="btn btn-sm"
          :disabled="busy"
          @click="refreshAll"
        >
          <PathIcon
            path="M23 4v6h-6M1 20v-6h6M3.51 9a9 9 0 0 1 14.85-3.36L23 10M1 14l4.64 4.36A9 9 0 0 0 20.49 15"
            :size="13"
          />
          {{ refreshing ? '刷新中…' : '刷新' }}
        </button>
        <button
          type="button"
          class="btn btn-primary btn-sm"
          @click="openIssue"
        >
          <PathIcon
            path="M12 5v14M5 12h14"
            :size="14"
          />
          创建 API Key
        </button>
      </div>
    </header>

    <p
      v-if="loadError"
      class="rounded-lg border border-danger/30 bg-danger/5 px-4 py-3 text-sm text-danger"
    >
      {{ loadError }}
    </p>

    <section class="rounded-[14px] border border-line bg-card">
      <div class="hidden grid-cols-[minmax(0,1.45fr)_minmax(180px,1fr)_minmax(130px,0.8fr)_minmax(140px,0.9fr)_minmax(140px,0.9fr)_112px] gap-x-4 border-b border-line px-4 py-3 text-[12.5px] text-faint md:grid">
        <span>名称</span>
        <span>kid</span>
        <span>绑定实例</span>
        <span>创建时间</span>
        <span>最近使用</span>
        <span class="text-right">操作</span>
      </div>

      <div
        v-if="credentialsLoading && credentials.length === 0"
        class="px-4 py-10 text-center text-[13px] text-faint"
      >
        正在加载 API Key…
      </div>

      <div
        v-else-if="credentials.length === 0"
        class="px-6 py-10 text-center"
      >
        <div class="mx-auto grid size-11 place-items-center rounded-full border border-line bg-soft text-dim">
          <PathIcon
            path="M21 2l-2 2m-7.6 7.6a5.5 5.5 0 1 1-7.8 7.8 5.5 5.5 0 0 1 7.8-7.8zm0 0L15.5 7.5m0 0l3 3L22 7l-3-3"
            :size="20"
          />
        </div>
        <h3 class="mt-3 text-[14px] font-semibold text-ink">
          还没有 API Key
        </h3>
        <p class="mx-auto mt-1.5 max-w-[440px] text-xs leading-5 text-faint">
          创建一把 Key 后，在 VeloChatX 中执行
          <code class="rounded bg-soft px-1.5 py-0.5 font-mono text-[11px] text-ink">/velochatx remote set &lt;key&gt;</code>
          即可绑定实例。
        </p>
        <button
          type="button"
          class="btn btn-primary btn-sm mt-4"
          @click="openIssue"
        >
          创建 API Key
        </button>
      </div>

      <template v-else>
        <div
          v-for="row in credentials"
          :key="row.id"
          class="flex flex-col gap-2.5 border-b border-line px-4 py-4 last:border-0 md:grid md:grid-cols-[minmax(0,1.45fr)_minmax(180px,1fr)_minmax(130px,0.8fr)_minmax(140px,0.9fr)_minmax(140px,0.9fr)_112px] md:items-center md:gap-x-4"
        >
          <div class="flex min-w-0 items-center gap-2">
            <p
              class="truncate text-[14.5px] font-semibold text-ink"
              :title="row.remark || undefined"
            >
              {{ row.remark || '未命名 Key' }}
            </p>
            <span
              v-if="row.status !== 'ACTIVE'"
              class="tag shrink-0"
            >{{ credentialStatusLabel(row.status) }}</span>
          </div>

          <code
            class="w-fit max-w-full truncate rounded-[7px] border border-line bg-soft px-2.5 py-1 font-mono text-[12px] text-dim"
            :title="row.keyId"
          >
            {{ row.keyId }}
          </code>

          <div>
            <BoundInstancesMenu
              :instances="boundInstancesFor(row.keyId)"
              @select="openInstances"
            />
          </div>

          <div class="text-[13px] text-dim">
            <span class="mr-1 text-[11.5px] text-faint md:hidden">创建：</span>
            {{ formatTime(row.createdAt) }}
          </div>
          <div class="text-[13px] text-dim">
            <span class="mr-1 text-[11.5px] text-faint md:hidden">最近使用：</span>
            {{ formatTime(row.lastUsedAt) }}
          </div>
          <div class="flex items-center gap-3 md:justify-end">
            <button
              type="button"
              class="text-[12.5px] text-accent transition hover:underline"
              @click="openRename(row)"
            >
              改名
            </button>
            <button
              type="button"
              class="text-[12.5px] text-danger transition hover:underline disabled:cursor-not-allowed disabled:text-faint"
              :disabled="row.status === 'REVOKED'"
              @click="revoke(row)"
            >
              销毁
            </button>
          </div>
        </div>

        <div
          v-if="credentialsPages > 1"
          class="flex flex-wrap items-center justify-between gap-3 border-t border-line px-4 py-3 text-[12px] text-dim"
        >
          <span>第 {{ keyQuery.page + 1 }} / {{ credentialsPages }} 页 · 共 {{ credentialsTotal }} 个 Key</span>
          <div class="flex items-center gap-1.5">
            <button
              type="button"
              class="btn btn-sm"
              :disabled="keyQuery.page === 0 || credentialsLoading"
              @click="pageTo(keyQuery.page)"
            >
              上一页
            </button>
            <button
              type="button"
              class="btn btn-sm"
              :disabled="keyQuery.page + 1 >= credentialsPages || credentialsLoading"
              @click="pageTo(keyQuery.page + 2)"
            >
              下一页
            </button>
          </div>
        </div>
      </template>
    </section>

    <AppDialog
      v-model="issueOpen"
      title="创建 API Key"
      description="明文 Key 只显示一次；一把 Key 最多绑定 3 台 VeloChatX 实例。"
      confirm-text="创建"
      :confirm-loading="issuing"
      width="440px"
      @confirm="submitIssue"
    >
      <label class="block text-sm text-dim">
        名称
        <input
          v-model="issueForm.remark"
          class="input mt-1.5 w-full"
          maxlength="255"
          placeholder="例如：主服 Velocity"
          @keyup.enter="submitIssue"
        >
      </label>
      <p class="mt-3 text-xs leading-5 text-faint">
        创建后在 VeloChatX 执行
        <code class="rounded bg-soft px-1 py-0.5 font-mono text-[11px] text-ink">/velochatx remote set &lt;key&gt;</code>
        即可完成绑定。
      </p>
    </AppDialog>

    <AppDialog
      v-model="renameOpen"
      title="重命名 API Key"
      description="名称只用于区分不同 Key，不会改变 Key 本身。"
      confirm-text="保存"
      :confirm-loading="renaming"
      width="440px"
      @confirm="submitRename"
    >
      <label class="block text-sm text-dim">
        名称
        <input
          v-model="renameForm.remark"
          class="input mt-1.5 w-full"
          maxlength="255"
          placeholder="未命名 Key"
          @keyup.enter="submitRename"
        >
      </label>
    </AppDialog>

    <AppDialog
      :model-value="issuedKey.length > 0"
      title="请保存 API Key（仅显示一次）"
      description="关闭后无法再次查看明文。"
      confirm-text="我已保存"
      :show-cancel="false"
      :hide-close="true"
      width="560px"
      @update:model-value="issuedKey = ''"
      @confirm="issuedKey = ''"
    >
      <p class="mb-3 text-[13px] text-dim">
        将下面这把 Key 贴到最多 3 台 VeloChatX，并执行
        <code class="font-mono">/velochatx remote set &lt;key&gt;</code>。
      </p>
      <textarea
        class="input min-h-[84px] w-full resize-y font-mono text-[12px]"
        readonly
        :value="issuedKey"
      />
      <div class="mt-3">
        <button
          type="button"
          class="btn btn-sm"
          @click="copyKey"
        >
          复制
        </button>
      </div>
    </AppDialog>
  </section>
</template>
