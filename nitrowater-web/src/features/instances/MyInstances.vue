<script setup lang="ts">
/**
 * Self-service VeloChatX credentials — a standalone page at `/my-instances`.
 *
 * <p>Every signed-in user can issue their own api-key, see the machines that bound with it, rename or
 * remove them, and send whitelisted RPC commands to their own instances. The server derives the owner
 * from the browser session; no owner uid is sent by this page. Command results arrive on the browser
 * SSE because V posts them back asynchronously rather than answering inside the dispatch request.</p>
 */
import { onBeforeUnmount, reactive, ref, watch } from 'vue'
import { dayjs } from 'element-plus'
import { useAuth } from '../../auth/useAuth'
import { confirm } from '../../shared/ui/confirm'
import { toast } from '../../shared/ui/toast'
import {
  INSTANCE_COMMANDS,
  INSTANCE_SCOPES,
  myInstanceCommand,
  myInstanceIssueCredential,
  myInstanceListCredentials,
  myInstanceListInstances,
  myInstanceRemove,
  myInstanceRename,
  myInstanceRevokeCredential,
  myInstanceStreamUrl,
  type InstanceCommandResult,
  type InstanceCredential,
  type InstanceCredentialStatus,
  type InstanceRegistryItem,
} from '../../api/instance'

const { session, loading: authLoading, login } = useAuth()

const rows = ref<InstanceCredential[]>([])
const loading = ref(false)
const saving = ref(false)
const total = ref(0)
const totalPages = ref(1)

const query = reactive({
  q: '',
  status: '' as '' | InstanceCredentialStatus,
  page: 0,
  size: 20,
})

/** Instances are loaded lazily when a credential row is expanded. */
const instancesByCredential = reactive<Record<number, InstanceRegistryItem[]>>({})

const issueOpen = ref(false)
const issueForm = reactive({
  remark: '',
  scopes: ['telemetry:write', 'rpc:execute'] as string[],
})
const issuedKey = ref('')

const renameOpen = ref(false)
const renamingCredential = ref<number | null>(null)
const renamingInstance = ref<InstanceRegistryItem | null>(null)
const renameForm = reactive({ displayName: '' })

interface CommandLogEntry {
  commandId: string
  method: string
  sentAt: string
  result?: string
  error?: string | null
  data?: unknown
}

const commandOpen = ref(false)
const commandTarget = ref<InstanceRegistryItem | null>(null)
const commandCredentialId = ref<number | null>(null)
const commandForm = reactive({ method: 'status', paramsText: '{}' })
const commandLog = ref<CommandLogEntry[]>([])
let commandStream: EventSource | null = null

function time(value: string | null): string {
  return value ? dayjs(value).format('YYYY-MM-DD HH:mm') : '—'
}

/** The browser stream needs no custom header: the device fingerprint is mirrored to a cookie. */
function openCommandStream(instanceId: string): void {
  closeCommandStream()
  const source = new EventSource(myInstanceStreamUrl(instanceId))
  commandStream = source
  source.addEventListener('command_result', (event) => {
    try {
      const payload = JSON.parse((event as MessageEvent<string>).data) as InstanceCommandResult
      const entry = commandLog.value.find((item) => item.commandId === payload.commandId)
      if (entry) {
        entry.result = payload.result
        entry.error = payload.error
        entry.data = payload.data
      }
    } catch {
      toast.warning('命令结果解析失败')
    }
  })
  source.onerror = () => {
    // EventSource reconnects on its own; a brief failure while the tab is idle is not user-facing.
  }
}

function closeCommandStream(): void {
  commandStream?.close()
  commandStream = null
}

async function load(): Promise<void> {
  loading.value = true
  try {
    const result = await myInstanceListCredentials({
      q: query.q || undefined,
      status: query.status || undefined,
      page: query.page,
      size: query.size,
    })
    rows.value = result.content
    total.value = result.page.totalElements
    totalPages.value = Math.max(1, result.page.totalPages)
    if (result.content.length === 0 && result.page.number > 0
      && result.page.number >= result.page.totalPages) {
      query.page = Math.max(result.page.totalPages - 1, 0)
      return load()
    }
  } catch (e) {
    toast.error(e instanceof Error ? e.message : String(e))
  } finally {
    loading.value = false
  }
}

function search(): void {
  query.page = 0
  void load()
}

function resetQuery(): void {
  query.q = ''
  query.status = ''
  query.page = 0
  void load()
}

function pageTo(oneBased: number): void {
  query.page = Math.max(0, oneBased - 1)
  void load()
}

async function loadInstances(credentialId: number): Promise<void> {
  try {
    const result = await myInstanceListInstances(credentialId, { page: 0, size: 100 })
    instancesByCredential[credentialId] = result.content
  } catch (e) {
    toast.error(e instanceof Error ? e.message : String(e))
  }
}

function onExpand(row: InstanceCredential, expanded: InstanceCredential[] | boolean): void {
  const isExpanded = Array.isArray(expanded)
    ? expanded.some((item) => item.id === row.id)
    : expanded
  if (isExpanded) {
    void loadInstances(row.id)
  }
}

function openIssue(): void {
  issueForm.remark = ''
  issueForm.scopes = ['telemetry:write', 'rpc:execute']
  issueOpen.value = true
}

async function submitIssue(): Promise<void> {
  if (saving.value) return
  saving.value = true
  try {
    const result = await myInstanceIssueCredential({
      remark: issueForm.remark.trim() || null,
      scopes: issueForm.scopes,
    })
    issueOpen.value = false
    issuedKey.value = result.apiKey
    await load()
  } catch (e) {
    toast.error(e instanceof Error ? e.message : String(e))
  } finally {
    saving.value = false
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
    await load()
  } catch (e) {
    toast.error(e instanceof Error ? e.message : String(e))
  }
}

function openRename(credentialId: number, item: InstanceRegistryItem): void {
  renamingCredential.value = credentialId
  renamingInstance.value = item
  renameForm.displayName = item.displayName
  renameOpen.value = true
}

async function submitRename(): Promise<void> {
  const credentialId = renamingCredential.value
  const item = renamingInstance.value
  if (credentialId == null || item == null) return
  const name = renameForm.displayName.trim()
  if (!name) {
    toast.warning('显示名不能为空')
    return
  }
  try {
    const updated = await myInstanceRename(credentialId, item.instanceId, name)
    const list = instancesByCredential[credentialId] ?? []
    const index = list.findIndex((entry) => entry.instanceId === updated.instanceId)
    if (index >= 0) list[index] = updated
    renameOpen.value = false
    toast.success('已改名')
  } catch (e) {
    toast.error(e instanceof Error ? e.message : String(e))
  }
}

async function removeInstance(credentialId: number, item: InstanceRegistryItem): Promise<void> {
  if (!(await confirm({
    title: '移除实例',
    message: `移除「${item.displayName}」并释放槽位？该机器下次心跳会重新登记。`,
    confirmText: '移除',
    danger: true,
  }))) return
  try {
    await myInstanceRemove(credentialId, item.instanceId)
    instancesByCredential[credentialId] =
      (instancesByCredential[credentialId] ?? []).filter((entry) => entry.instanceId !== item.instanceId)
    toast.success('实例已移除')
  } catch (e) {
    toast.error(e instanceof Error ? e.message : String(e))
  }
}

function openCommand(credentialId: number, item: InstanceRegistryItem): void {
  commandCredentialId.value = credentialId
  commandTarget.value = item
  commandForm.method = 'status'
  commandForm.paramsText = '{}'
  commandLog.value = []
  commandOpen.value = true
  openCommandStream(item.instanceId)
}

function onCommandDialogClosed(): void {
  closeCommandStream()
  commandTarget.value = null
}

async function sendCommand(): Promise<void> {
  const target = commandTarget.value
  if (!target || commandCredentialId.value == null) return
  let params: Record<string, unknown>
  try {
    const parsed: unknown = JSON.parse(commandForm.paramsText || '{}')
    if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) {
      toast.warning('参数必须是 JSON 对象')
      return
    }
    params = parsed as Record<string, unknown>
  } catch {
    toast.warning('参数不是合法 JSON')
    return
  }
  try {
    const commandId = await myInstanceCommand(target.instanceId, commandForm.method, params)
    commandLog.value.unshift({
      commandId,
      method: commandForm.method,
      sentAt: dayjs().format('HH:mm:ss'),
    })
  } catch (e) {
    toast.error(e instanceof Error ? e.message : String(e))
  }
}

function needsParams(): boolean {
  const entry = INSTANCE_COMMANDS.find((item) => item.value === commandForm.method)
  return entry?.requiresParams ?? false
}

// Login guard: the page is useless without a session, so leave the SPA for the SSO flow.
watch(
  [authLoading, () => session.value?.authenticated],
  ([busy, authenticated]) => {
    if (busy) return
    if (!authenticated) {
      login('/my-instances')
      return
    }
    void load()
  },
  { immediate: true },
)

onBeforeUnmount(closeCommandStream)
</script>

<template>
  <div class="mx-auto max-w-[1120px] px-4 py-8 sm:px-6">
    <div class="mb-5 flex flex-wrap items-start justify-between gap-3">
      <div>
        <h1 class="text-xl font-semibold text-ink">
          我的 VeloChatX 实例
        </h1>
        <p class="mt-1 text-[13px] text-dim">
          签发自己的 api-key，在插件里执行 vcx remote set &lt;key&gt;；每台机器首次心跳自动登记，一把 key 最多绑定 3 台。
        </p>
      </div>
      <el-button
        type="primary"
        @click="openIssue"
      >
        签发凭据
      </el-button>
    </div>

    <el-card
      shadow="never"
      class="mb-3"
    >
      <el-form :inline="true">
        <el-form-item label="关键词">
          <el-input
            v-model.trim="query.q"
            placeholder="kid / 前缀 / 备注"
            clearable
            class="w-[220px]!"
            @keyup.enter="search"
          />
        </el-form-item>
        <el-form-item label="状态">
          <el-select
            v-model="query.status"
            class="w-[140px]!"
          >
            <el-option
              value=""
              label="全部"
            />
            <el-option
              value="ACTIVE"
              label="有效"
            />
            <el-option
              value="ROTATED"
              label="已轮换"
            />
            <el-option
              value="REVOKED"
              label="已吊销"
            />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button
            type="primary"
            :loading="loading"
            @click="search"
          >
            查询
          </el-button>
          <el-button @click="resetQuery">
            重置
          </el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-card shadow="never">
      <el-table
        v-loading="loading"
        :data="rows"
        row-key="id"
        @expand-change="onExpand"
      >
        <el-table-column type="expand">
          <template #default="{ row }">
            <div class="px-6 py-3">
              <div class="mb-2 flex items-center gap-3 text-[13px] text-dim">
                <span>已登记实例</span>
                <span>{{ (instancesByCredential[row.id] ?? []).length }} / 3</span>
              </div>
              <el-table
                :data="instancesByCredential[row.id] ?? []"
                size="small"
              >
                <el-table-column
                  label="显示名"
                  min-width="140"
                >
                  <template #default="{ row: item }">
                    <span class="font-medium">{{ item.displayName }}</span>
                  </template>
                </el-table-column>
                <el-table-column
                  prop="instanceId"
                  label="实例 UUID"
                  min-width="230"
                  show-overflow-tooltip
                />
                <el-table-column
                  label="最近心跳"
                  min-width="150"
                >
                  <template #default="{ row: item }">
                    {{ time(item.lastSeenAt) }}
                  </template>
                </el-table-column>
                <el-table-column
                  label="操作"
                  width="220"
                  fixed="right"
                >
                  <template #default="{ row: item }">
                    <el-button
                      link
                      type="primary"
                      @click="openCommand(row.id, item as InstanceRegistryItem)"
                    >
                      命令
                    </el-button>
                    <el-button
                      link
                      type="primary"
                      @click="openRename(row.id, item as InstanceRegistryItem)"
                    >
                      改名
                    </el-button>
                    <el-button
                      link
                      type="danger"
                      @click="removeInstance(row.id, item as InstanceRegistryItem)"
                    >
                      移除
                    </el-button>
                  </template>
                </el-table-column>
                <template #empty>
                  <span class="text-[13px] text-faint">尚无实例，插件首次心跳后自动登记。</span>
                </template>
              </el-table>
            </div>
          </template>
        </el-table-column>
        <el-table-column
          prop="keyId"
          label="kid"
          min-width="150"
        />
        <el-table-column
          label="凭据"
          min-width="150"
        >
          <template #default="{ row }">
            <code>{{ row.keyPrefix }}…{{ row.keyLast4 }}</code>
          </template>
        </el-table-column>
        <el-table-column
          label="权限"
          min-width="180"
        >
          <template #default="{ row }">
            <el-tag
              v-for="scope in row.scopes"
              :key="scope"
              size="small"
              class="mr-1"
            >
              {{ scope }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column
          label="备注"
          min-width="140"
        >
          <template #default="{ row }">
            {{ row.remark ?? '—' }}
          </template>
        </el-table-column>
        <el-table-column
          label="状态"
          width="100"
        >
          <template #default="{ row }">
            <el-tag
              :type="row.status === 'ACTIVE' ? 'success' : row.status === 'REVOKED' ? 'danger' : 'warning'"
              size="small"
            >
              {{ row.status }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column
          label="签发时间"
          width="150"
        >
          <template #default="{ row }">
            {{ time(row.createdAt) }}
          </template>
        </el-table-column>
        <el-table-column
          label="最近使用"
          width="150"
        >
          <template #default="{ row }">
            {{ time(row.lastUsedAt) }}
          </template>
        </el-table-column>
        <el-table-column
          label="操作"
          width="90"
          fixed="right"
        >
          <template #default="{ row }">
            <el-button
              link
              type="danger"
              :disabled="row.status === 'REVOKED'"
              @click="revoke(row as InstanceCredential)"
            >
              吊销
            </el-button>
          </template>
        </el-table-column>
        <template #empty>
          <span class="text-[13px] text-faint">还没有凭据，点右上角「签发凭据」开始绑定。</span>
        </template>
      </el-table>
      <div class="flex justify-end pt-3">
        <el-pagination
          background
          layout="prev, pager, next, sizes"
          :total="total"
          :page-size="query.size"
          :current-page="query.page + 1"
          :page-count="totalPages"
          @current-change="pageTo"
          @size-change="(size: number) => { query.size = size; query.page = 0; void load() }"
        />
      </div>
    </el-card>

    <el-dialog
      v-model="issueOpen"
      title="签发实例凭据"
      width="480px"
    >
      <el-form label-width="90px">
        <el-form-item label="备注">
          <el-input
            v-model="issueForm.remark"
            maxlength="255"
            placeholder="用途 / 机器提示"
          />
        </el-form-item>
        <el-form-item label="权限">
          <el-checkbox-group v-model="issueForm.scopes">
            <el-checkbox
              v-for="scope in INSTANCE_SCOPES"
              :key="scope.value"
              :value="scope.value"
            >
              {{ scope.label }}（{{ scope.value }}）
            </el-checkbox>
          </el-checkbox-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="issueOpen = false">
          取消
        </el-button>
        <el-button
          type="primary"
          :loading="saving"
          @click="submitIssue"
        >
          签发
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      :model-value="issuedKey.length > 0"
      title="请保存 api-key（仅显示一次）"
      width="560px"
      :show-close="false"
      @update:model-value="issuedKey = ''"
    >
      <p class="mb-3 text-[13px] text-dim">
        将下面这把 key 贴到最多 3 台 VeloChatX：vcx remote set &lt;key&gt;。关闭后无法再次查看明文。
      </p>
      <el-input
        :model-value="issuedKey"
        readonly
        type="textarea"
        :rows="3"
      />
      <template #footer>
        <el-button @click="copyKey">
          复制
        </el-button>
        <el-button
          type="primary"
          @click="issuedKey = ''"
        >
          我已保存
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="renameOpen"
      title="重命名实例"
      width="420px"
    >
      <el-input
        v-model="renameForm.displayName"
        maxlength="64"
        placeholder="显示名（同一用户下唯一）"
      />
      <template #footer>
        <el-button @click="renameOpen = false">
          取消
        </el-button>
        <el-button
          type="primary"
          @click="submitRename"
        >
          保存
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="commandOpen"
      :title="`远程命令 · ${commandTarget?.displayName ?? ''}`"
      width="620px"
      @closed="onCommandDialogClosed"
    >
      <el-form label-width="80px">
        <el-form-item label="方法">
          <el-select
            v-model="commandForm.method"
            class="w-[220px]!"
          >
            <el-option
              v-for="item in INSTANCE_COMMANDS"
              :key="item.value"
              :value="item.value"
              :label="`${item.label}（${item.value}）`"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="参数">
          <el-input
            v-model="commandForm.paramsText"
            type="textarea"
            :rows="3"
            :disabled="!needsParams()"
            placeholder="JSON 对象，如 { message: 'hello' }"
          />
        </el-form-item>
      </el-form>
      <div class="mb-2 flex items-center justify-between">
        <span class="text-[13px] text-dim">下发记录（结果异步返回）</span>
        <el-button
          type="primary"
          size="small"
          @click="sendCommand"
        >
          发送
        </el-button>
      </div>
      <div class="max-h-[240px] overflow-auto rounded-lg border border-line">
        <div
          v-for="entry in commandLog"
          :key="entry.commandId"
          class="border-b border-line px-3 py-2 text-[12px] last:border-0"
        >
          <div class="flex items-center gap-2">
            <span class="text-faint">{{ entry.sentAt }}</span>
            <span class="font-medium text-ink">{{ entry.method }}</span>
            <el-tag
              v-if="entry.result"
              :type="entry.result === 'OK' ? 'success' : 'danger'"
              size="small"
            >
              {{ entry.result }}
            </el-tag>
            <span
              v-else
              class="text-dim"
            >等待中…</span>
          </div>
          <pre
            v-if="entry.data !== undefined || entry.error"
            class="mt-1 whitespace-pre-wrap break-all text-[11px] text-dim"
          >{{ entry.error ?? JSON.stringify(entry.data) }}</pre>
        </div>
        <p
          v-if="commandLog.length === 0"
          class="px-3 py-4 text-center text-[12px] text-faint"
        >
          还没有下发命令。
        </p>
      </div>
    </el-dialog>
  </div>
</template>
