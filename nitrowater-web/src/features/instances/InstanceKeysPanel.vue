<script setup lang="ts">
/**
 * API key panel — issue, inspect and revoke the caller's VeloChatX credentials.
 *
 * <p>A key is only a bearer identity: it owns no machine until a plugin binds with it, so this panel
 * shows the bound-instance count per key and hands the row off to the machine tab (`?key=<kid>`)
 * instead of rendering a nested table. The plaintext key is shown exactly once, in the issue dialog;
 * the server never returns it again.</p>
 */
import { computed, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import AppDialog from '../../shared/ui/AppDialog.vue'
import { confirm } from '../../shared/ui/confirm'
import { toast } from '../../shared/ui/toast'
import {
  INSTANCE_SCOPES,
  myInstanceIssueCredential,
  myInstanceRevokeCredential,
  type InstanceCredential,
} from '../../api/instance'
import {
  credentials,
  credentialsLoading,
  credentialsPages,
  credentialsTotal,
  instancesByKeyId,
  keyQuery,
  loadCredentialIndex,
  loadCredentials,
  loadError,
  resetKeyQuery,
} from './useInstances'

const router = useRouter()

const issueOpen = ref(false)
const issuing = ref(false)
const issueForm = reactive({
  remark: '',
  scopes: ['telemetry:write', 'rpc:execute'] as string[],
})
const issuedKey = ref('')

const activeCount = computed(
  () => credentials.value.filter((row) => row.status === 'ACTIVE').length,
)
const boundCount = computed(() => {
  let total = 0
  for (const row of credentials.value) total += instancesByKeyId.value.get(row.keyId)?.length ?? 0
  return total
})

/** @param value ISO timestamp @returns a local `YYYY-MM-DD HH:mm` label, or an em dash */
function formatTime(value: string | null): string {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '—'
  return date.toLocaleString('zh-CN', {
    year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit',
  })
}

/** @param value scope wire name @returns its Chinese label, falling back to the wire name */
function scopeLabel(value: string): string {
  return INSTANCE_SCOPES.find((scope) => scope.value === value)?.label ?? value
}

/** @param keyId credential kid @returns bound / online counts for the key row */
function boundFor(keyId: string): { bound: number; online: number } {
  const rows = instancesByKeyId.value.get(keyId) ?? []
  return { bound: rows.length, online: rows.filter((row) => row.online).length }
}

function search(): void {
  keyQuery.page = 0
  void loadCredentials(true)
}

function resetQuery(): void {
  resetKeyQuery()
  void loadCredentials(true)
}

function pageTo(oneBased: number): void {
  keyQuery.page = Math.max(0, oneBased - 1)
  void loadCredentials(true)
}

function setSize(size: number): void {
  keyQuery.size = size
  keyQuery.page = 0
  void loadCredentials(true)
}

/** Cross-tab jump: the machine panel reads `?key=` as its credential filter. */
function openInstances(row: InstanceCredential): void {
  void router.push({ path: '/my-instances/instances', query: { key: row.keyId } })
}

function openIssue(): void {
  issueForm.remark = ''
  issueForm.scopes = ['telemetry:write', 'rpc:execute']
  issueOpen.value = true
}

async function submitIssue(): Promise<void> {
  if (issuing.value) return
  if (issueForm.scopes.length === 0) {
    toast.warning('至少选择一个权限，否则插件无法上报或执行命令')
    return
  }
  issuing.value = true
  try {
    const result = await myInstanceIssueCredential({
      remark: issueForm.remark.trim() || null,
      scopes: issueForm.scopes,
    })
    issueOpen.value = false
    issuedKey.value = result.apiKey
    await Promise.all([loadCredentials(true), loadCredentialIndex(true)])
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

async function revoke(row: InstanceCredential): Promise<void> {
  if (!(await confirm({
    title: '吊销凭据',
    message: `吊销 ${row.keyPrefix}…${row.keyLast4}？该 key 下的实例会立即停止鉴权。`,
    confirmText: '吊销',
    danger: true,
  }))) return
  try {
    await myInstanceRevokeCredential(row.id)
    toast.success('凭据已吊销')
    await Promise.all([loadCredentials(true), loadCredentialIndex(true)])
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

    <!-- Filters stay in their own card so the table header only carries list-level actions. -->
    <section class="panel">
      <form
        class="flex flex-wrap items-center gap-3"
        @submit.prevent="search"
      >
        <label class="flex items-center gap-2 text-[13px] text-dim">
          关键词
          <input
            v-model.trim="keyQuery.q"
            class="input w-[220px]"
            placeholder="kid / 前缀 / 备注"
          >
        </label>
        <label class="flex items-center gap-2 text-[13px] text-dim">
          状态
          <select
            v-model="keyQuery.status"
            class="select w-[130px]"
          >
            <option value="">
              未吊销
            </option>
            <option value="ACTIVE">
              有效
            </option>
            <option value="ROTATED">
              已轮换
            </option>
            <option value="REVOKED">
              已吊销
            </option>
          </select>
        </label>
        <div class="ml-auto flex items-center gap-2">
          <button
            type="button"
            class="btn"
            @click="resetQuery"
          >
            重置
          </button>
          <button
            type="submit"
            class="btn btn-primary"
            :disabled="credentialsLoading"
          >
            {{ credentialsLoading ? '查询中…' : '查询' }}
          </button>
        </div>
      </form>
    </section>

    <section class="overflow-hidden rounded-[14px] border border-line bg-card">
      <div class="flex flex-wrap items-center justify-between gap-3 border-b border-line px-4 py-3">
        <div class="flex flex-wrap items-baseline gap-3">
          <h2 class="text-[13.5px] font-semibold text-ink">
            api-key
          </h2>
          <span class="text-[12px] text-faint">
            共 {{ credentialsTotal }} 把 · 有效 {{ activeCount }} · 本页绑定实例 {{ boundCount }} 台
          </span>
        </div>
        <button
          class="btn btn-primary btn-sm"
          @click="openIssue"
        >
          签发凭据
        </button>
      </div>

      <div class="overflow-x-auto">
        <table class="w-full min-w-[860px] text-left text-[13px]">
          <thead class="border-b border-line text-[12px] text-faint">
            <tr>
              <th class="px-4 py-2.5 font-medium">
                kid
              </th>
              <th class="px-4 py-2.5 font-medium">
                凭据
              </th>
              <th class="px-4 py-2.5 font-medium">
                权限
              </th>
              <th class="px-4 py-2.5 font-medium">
                实例
              </th>
              <th class="px-4 py-2.5 font-medium">
                状态
              </th>
              <th class="px-4 py-2.5 font-medium">
                签发时间
              </th>
              <th class="px-4 py-2.5 font-medium">
                最近使用
              </th>
              <th class="sticky right-0 z-10 bg-card px-4 py-2.5 text-right font-medium shadow-[inset_1px_0_0_var(--color-line)]">
                操作
              </th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="row in credentials"
              :key="row.id"
              class="group border-b border-line last:border-0 hover:bg-soft"
            >
              <td class="px-4 py-3 align-top">
                <p
                  class="max-w-[180px] truncate font-mono text-[12px] text-ink"
                  :title="row.keyId"
                >
                  {{ row.keyId }}
                </p>
                <p
                  class="mt-0.5 max-w-[180px] truncate text-[11.5px] text-faint"
                  :title="row.remark || undefined"
                >
                  {{ row.remark || '无备注' }}
                </p>
              </td>
              <td class="px-4 py-3 align-top font-mono text-[12px] text-dim">
                {{ row.keyPrefix }}…{{ row.keyLast4 }}
              </td>
              <td class="px-4 py-3 align-top">
                <span
                  v-for="scope in row.scopes"
                  :key="scope"
                  class="tag mr-1"
                >{{ scopeLabel(scope) }}</span>
                <span
                  v-if="row.scopes.length === 0"
                  class="text-[12px] text-faint"
                >未授权</span>
              </td>
              <td class="px-4 py-3 align-top">
                <button
                  type="button"
                  class="text-[12.5px] text-accent transition hover:underline disabled:text-faint"
                  :disabled="boundFor(row.keyId).bound === 0"
                  @click="openInstances(row)"
                >
                  {{ boundFor(row.keyId).bound }} 台
                  <span
                    v-if="boundFor(row.keyId).bound > 0"
                    class="text-faint"
                  >· {{ boundFor(row.keyId).online }} 在线</span>
                </button>
              </td>
              <td class="px-4 py-3 align-top">
                <span
                  class="tag"
                  :class="row.status === 'ACTIVE'
                    ? 'border-ok/40 bg-ok/10 text-ok'
                    : row.status === 'REVOKED' ? 'border-danger/40 bg-danger/10 text-danger' : 'border-warn/40 bg-warn/10 text-warn'"
                >{{ row.status }}</span>
              </td>
              <td class="px-4 py-3 align-top text-[12.5px] text-dim">
                {{ formatTime(row.createdAt) }}
              </td>
              <td class="px-4 py-3 align-top text-[12.5px] text-dim">
                {{ formatTime(row.lastUsedAt) }}
              </td>
              <td class="sticky right-0 z-10 whitespace-nowrap bg-card px-4 py-3 text-right align-top shadow-[inset_1px_0_0_var(--color-line)] group-hover:bg-soft">
                <button
                  type="button"
                  class="text-[12.5px] text-accent transition hover:underline"
                  @click="openInstances(row)"
                >
                  实例
                </button>
                <span class="mx-2 text-line-strong">|</span>
                <button
                  type="button"
                  class="text-[12.5px] text-danger transition hover:underline disabled:cursor-not-allowed disabled:text-faint"
                  :disabled="row.status === 'REVOKED'"
                  @click="revoke(row)"
                >
                  吊销
                </button>
              </td>
            </tr>

            <tr v-if="credentialsLoading && credentials.length === 0">
              <td
                colspan="8"
                class="px-4 py-10 text-center text-[13px] text-faint"
              >
                正在加载凭据…
              </td>
            </tr>
            <tr v-else-if="credentials.length === 0">
              <td
                colspan="8"
                class="px-4 py-10 text-center text-[13px] text-faint"
              >
                还没有凭据。签发一把 key，然后在插件里执行 <code class="font-mono">vcx remote set &lt;key&gt;</code>。
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <div class="flex flex-wrap items-center justify-end gap-3 border-t border-line px-4 py-3 text-[12.5px] text-dim">
        <span>第 {{ keyQuery.page + 1 }} / {{ credentialsPages }} 页</span>
        <select
          class="select w-auto py-1"
          :value="keyQuery.size"
          aria-label="每页条数"
          @change="setSize(Number(($event.target as HTMLSelectElement).value))"
        >
          <option :value="10">
            10 / 页
          </option>
          <option :value="20">
            20 / 页
          </option>
          <option :value="50">
            50 / 页
          </option>
        </select>
        <div class="flex items-center gap-1.5">
          <button
            class="btn btn-sm"
            :disabled="keyQuery.page === 0 || credentialsLoading"
            @click="pageTo(keyQuery.page)"
          >
            上一页
          </button>
          <button
            class="btn btn-sm"
            :disabled="keyQuery.page + 1 >= credentialsPages || credentialsLoading"
            @click="pageTo(keyQuery.page + 2)"
          >
            下一页
          </button>
        </div>
      </div>
    </section>

    <AppDialog
      v-model="issueOpen"
      title="签发实例凭据"
      description="明文 key 只显示一次；一把 key 最多绑定 3 台机器。"
      confirm-text="签发"
      :confirm-loading="issuing"
      width="480px"
      @confirm="submitIssue"
    >
      <label class="block text-sm text-dim">
        备注
        <input
          v-model="issueForm.remark"
          class="input mt-1.5 w-full"
          maxlength="255"
          placeholder="用途 / 机器提示"
        >
      </label>
      <div class="mt-4 text-sm text-dim">
        权限
        <div class="mt-2 space-y-2">
          <label
            v-for="scope in INSTANCE_SCOPES"
            :key="scope.value"
            class="flex items-center gap-2 text-[13px] text-ink"
          >
            <input
              v-model="issueForm.scopes"
              type="checkbox"
              :value="scope.value"
              class="size-3.5 accent-[var(--color-accent)]"
            >
            {{ scope.label }}
            <code class="text-[11.5px] text-faint">{{ scope.value }}</code>
          </label>
        </div>
      </div>
    </AppDialog>

    <AppDialog
      :model-value="issuedKey.length > 0"
      title="请保存 api-key（仅显示一次）"
      description="关闭后无法再次查看明文。"
      :show-cancel="false"
      :hide-close="true"
      width="560px"
      @update:model-value="issuedKey = ''"
      @confirm="issuedKey = ''"
    >
      <p class="mb-3 text-[13px] text-dim">
        将下面这把 key 贴到最多 3 台 VeloChatX：<code class="font-mono">vcx remote set &lt;key&gt;</code>。
      </p>
      <textarea
        class="input min-h-[84px] w-full resize-y font-mono text-[12px]"
        readonly
        :value="issuedKey"
      />
      <div class="mt-3">
        <button
          class="btn btn-sm"
          @click="copyKey"
        >
          复制
        </button>
      </div>
    </AppDialog>
  </div>
</template>
