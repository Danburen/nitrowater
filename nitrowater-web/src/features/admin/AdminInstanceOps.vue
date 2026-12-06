<script setup lang="ts">
/**
 * Admin — VeloChatX integration status and lightweight DB-only statistics.
 *
 * <p>The switch is deployment configuration ({@code INSTANCE_INTEGRATION_ENABLED}); this page only
 * reports it. Every counter comes from the three persisted instance tables, and "active" means a
 * heartbeat inside the selected UTC window — not a live player count.</p>
 */
import { onMounted, reactive, ref } from 'vue'
import { dayjs } from 'element-plus'
import { toast } from '../../shared/ui/toast'
import {
  fetchInstanceActiveUsers,
  fetchInstanceOpsSummary,
  type InstanceActiveUserRow,
  type InstanceOpsSummary,
} from '../../api/instance'
import AdminFilterCard from './components/AdminFilterCard.vue'
import AdminPage from './components/AdminPage.vue'

const summary = ref<InstanceOpsSummary | null>(null)
const rows = ref<InstanceActiveUserRow[]>([])
const loading = ref(false)
const total = ref(0)

const query = reactive({
  days: 7,
  q: '',
  page: 0,
  size: 20,
})

const dayOptions = [
  { value: 7, label: '近 7 天' },
  { value: 30, label: '近 30 天' },
  { value: 90, label: '近 90 天' },
]

function time(value: string | null): string {
  return value ? dayjs(value).format('YYYY-MM-DD HH:mm') : '—'
}

async function load(): Promise<void> {
  loading.value = true
  try {
    const [overview, active] = await Promise.all([
      fetchInstanceOpsSummary(query.days),
      fetchInstanceActiveUsers(query.days, query.q.trim(), query.page, query.size),
    ])
    summary.value = overview
    rows.value = active.content
    total.value = active.page.totalElements
    if (active.content.length === 0 && active.page.number > 0
      && active.page.number >= active.page.totalPages) {
      query.page = Math.max(active.page.totalPages - 1, 0)
      await load()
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
  query.days = 7
  query.q = ''
  query.page = 0
  void load()
}

function pageTo(oneBased: number): void {
  query.page = Math.max(0, oneBased - 1)
  void load()
}

onMounted(() => {
  void load()
})
</script>

<template>
  <AdminPage
    title="VeloChatX 实例运营"
    description="开关由部署环境变量控制；统计只读取现有凭据、实例与命令审计表。"
  >
    <el-alert
      v-if="summary"
      :type="summary.integrationEnabled ? 'success' : 'warning'"
      :closable="false"
      show-icon
    >
      <template #title>
        <span class="text-[13px]">
          集成状态：{{ summary.integrationEnabled ? '已开启' : '已关闭' }}
          <span class="text-dim">（INSTANCE_INTEGRATION_ENABLED，默认 false）</span>
        </span>
      </template>
    </el-alert>

    <div
      v-loading="loading"
      class="grid grid-cols-1 gap-4 lg:grid-cols-3"
    >
      <el-card shadow="never">
        <template #header>
          <span class="text-[13px] font-semibold">凭据</span>
        </template>
        <div class="grid grid-cols-3 gap-3 text-center">
          <div>
            <div class="text-xl font-semibold text-ink">
              {{ summary?.credentials ?? '—' }}
            </div>
            <div class="text-[12px] text-dim">
              总数
            </div>
          </div>
          <div>
            <div class="text-xl font-semibold text-ink">
              {{ summary?.activeCredentials ?? '—' }}
            </div>
            <div class="text-[12px] text-dim">
              有效
            </div>
          </div>
          <div>
            <div class="text-xl font-semibold text-ink">
              {{ summary?.revokedCredentials ?? '—' }}
            </div>
            <div class="text-[12px] text-dim">
              已吊销
            </div>
          </div>
        </div>
      </el-card>
      <el-card shadow="never">
        <template #header>
          <span class="text-[13px] font-semibold">实例 / 用户</span>
        </template>
        <div class="grid grid-cols-4 gap-3 text-center">
          <div>
            <div class="text-xl font-semibold text-ink">
              {{ summary?.instances ?? '—' }}
            </div>
            <div class="text-[12px] text-dim">
              累计
            </div>
          </div>
          <div>
            <div class="text-xl font-semibold text-ink">
              {{ summary?.liveInstances ?? '—' }}
            </div>
            <div class="text-[12px] text-dim">
              未移除
            </div>
          </div>
          <div>
            <div class="text-xl font-semibold text-ink">
              {{ summary?.activeInstances ?? '—' }}
            </div>
            <div class="text-[12px] text-dim">
              窗口活跃
            </div>
          </div>
          <div>
            <div class="text-xl font-semibold text-ink">
              {{ summary?.activeUsers ?? '—' }}
            </div>
            <div class="text-[12px] text-dim">
              活跃用户
            </div>
          </div>
        </div>
      </el-card>
      <el-card shadow="never">
        <template #header>
          <span class="text-[13px] font-semibold">命令（{{ summary?.days ?? 7 }} 天）</span>
        </template>
        <div class="grid grid-cols-4 gap-3 text-center">
          <div>
            <div class="text-xl font-semibold text-ink">
              {{ summary?.commands ?? '—' }}
            </div>
            <div class="text-[12px] text-dim">
              总数
            </div>
          </div>
          <div>
            <div class="text-xl font-semibold text-ink">
              {{ summary?.okCommands ?? '—' }}
            </div>
            <div class="text-[12px] text-dim">
              成功
            </div>
          </div>
          <div>
            <div class="text-xl font-semibold text-ink">
              {{ summary?.errorCommands ?? '—' }}
            </div>
            <div class="text-[12px] text-dim">
              失败
            </div>
          </div>
          <div>
            <div class="text-xl font-semibold text-ink">
              {{ summary?.timeoutCommands ?? '—' }}
            </div>
            <div class="text-[12px] text-dim">
              超时
            </div>
          </div>
        </div>
      </el-card>
    </div>

    <AdminFilterCard
      :loading="loading"
      @submit="search"
      @reset="resetQuery"
    >
      <el-form-item label="时间窗口">
        <el-select
          v-model="query.days"
          class="w-[140px]!"
        >
          <el-option
            v-for="option in dayOptions"
            :key="option.value"
            :value="option.value"
            :label="option.label"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="关键词">
        <el-input
          v-model.trim="query.q"
          placeholder="用户名 / 昵称 / uid"
          clearable
          class="w-[220px]!"
        />
      </el-form-item>
    </AdminFilterCard>

    <el-card shadow="never">
      <el-table
        v-loading="loading"
        :data="rows"
        row-key="uid"
      >
        <el-table-column
          label="用户"
          min-width="180"
        >
          <template #default="{ row }">
            <span class="font-medium">{{ row.username ?? row.nickname ?? '—' }}</span>
            <span
              v-if="row.username && row.nickname && row.nickname !== row.username"
              class="ml-2 text-[12px] text-dim"
            >{{ row.nickname }}</span>
          </template>
        </el-table-column>
        <el-table-column
          label="uid"
          width="110"
          prop="uid"
        />
        <el-table-column
          label="活跃实例"
          width="110"
          prop="instanceCount"
        />
        <el-table-column
          label="最近心跳"
          min-width="170"
        >
          <template #default="{ row }">
            {{ time(row.lastSeenAt) }}
          </template>
        </el-table-column>
        <template #empty>
          <span class="text-[13px] text-faint">所选窗口内没有活跃实例。</span>
        </template>
      </el-table>
      <div class="mt-4 flex justify-end">
        <el-pagination
          background
          layout="prev, pager, next, total"
          :current-page="query.page + 1"
          :page-size="query.size"
          :total="total"
          @current-change="pageTo"
        />
      </div>
    </el-card>
  </AdminPage>
</template>
