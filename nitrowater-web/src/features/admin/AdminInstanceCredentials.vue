<script setup lang="ts">
/**
 * Admin — VeloChatX instance credentials.
 *
 * <p>One key fixes the owning user and can serve up to three VeloChatX machines; each machine binds
 * itself on first heartbeat and appears in the expandable instance table. The plaintext key is shown
 * exactly once, immediately after issuance, and is cleared when the dialog closes.</p>
 */
import { onMounted, reactive, ref } from 'vue'
import { dayjs } from 'element-plus'
import { confirm } from '../../shared/ui/confirm'
import { toast } from '../../shared/ui/toast'
import AdminPage from './components/AdminPage.vue'
import AdminFilterCard from './components/AdminFilterCard.vue'
import {
  INSTANCE_SCOPES,
  instanceIssueCredential,
  instanceListCredentials,
  instanceListInstances,
  instanceRemove,
  instanceRename,
  instanceRevokeCredential,
  type InstanceCredential,
  type InstanceCredentialStatus,
  type InstanceRegistryItem,
} from '../../api/instance'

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
  ownerUid: '' as string,
  scopes: ['telemetry:write', 'rpc:execute'] as string[],
})
const issuedKey = ref('')

const renameOpen = ref(false)
const renamingCredential = ref<number | null>(null)
const renamingInstance = ref<InstanceRegistryItem | null>(null)
const renameForm = reactive({ displayName: '' })

function time(value: string | null): string {
  return value ? dayjs(value).format('YYYY-MM-DD HH:mm') : '—'
}

async function load(): Promise<void> {
  loading.value = true
  try {
    const result = await instanceListCredentials({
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
    const result = await instanceListInstances(credentialId, { page: 0, size: 100 })
    instancesByCredential[credentialId] = result.content
  } catch (e) {
    toast.error(e instanceof Error ? e.message : String(e))
  }
}

/**
 * Element Plus emits either the array of expanded rows or a boolean, depending on the table's
 * accordion mode. Accept both so the handler stays valid for either configuration.
 */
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
  issueForm.ownerUid = ''
  issueForm.scopes = ['telemetry:write', 'rpc:execute']
  issueOpen.value = true
}

async function submitIssue(): Promise<void> {
  if (saving.value) return
  saving.value = true
  try {
    const ownerUid = issueForm.ownerUid.trim()
    const result = await instanceIssueCredential({
      remark: issueForm.remark.trim() || null,
      ownerUid: ownerUid ? Number(ownerUid) : null,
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
    message: `吊销 ${row.keyPrefix}…${row.keyLast4}？已绑定的实例会立即停止鉴权。`,
    confirmText: '吊销',
    danger: true,
  }))) return
  try {
    await instanceRevokeCredential(row.id)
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
    const updated = await instanceRename(credentialId, item.instanceId, name)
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
    await instanceRemove(credentialId, item.instanceId)
    instancesByCredential[credentialId] =
      (instancesByCredential[credentialId] ?? []).filter((entry) => entry.instanceId !== item.instanceId)
    toast.success('实例已移除')
  } catch (e) {
    toast.error(e instanceof Error ? e.message : String(e))
  }
}

onMounted(() => {
  void load()
})
</script>

<template>
  <AdminPage
    title="VeloChatX 实例凭据"
    description="一把 key 确定所属用户，最多绑定 3 台机器；机器 UUID 由插件首次心跳自行登记。"
  >
    <template #actions>
      <el-button
        type="primary"
        @click="openIssue"
      >
        签发凭据
      </el-button>
    </template>

    <AdminFilterCard
      :loading="loading"
      @submit="search"
      @reset="resetQuery"
    >
      <el-form-item label="关键词">
        <el-input
          v-model.trim="query.q"
          placeholder="kid / 前缀 / 备注"
          clearable
          class="w-[220px]!"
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
    </AdminFilterCard>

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
                  prop="bootId"
                  label="bootId"
                  min-width="180"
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
                  width="130"
                  fixed="right"
                >
                  <template #default="{ row: item }">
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
          show-overflow-tooltip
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
          label="所属用户"
          width="110"
        >
          <template #default="{ row }">
            {{ row.ownerUid ?? '—' }}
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
            placeholder="用途 / 机器提示（仅管理员可见）"
          />
        </el-form-item>
        <el-form-item label="所属用户 uid">
          <el-input
            v-model="issueForm.ownerUid"
            placeholder="可选；留空则不绑定用户"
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
  </AdminPage>
</template>
