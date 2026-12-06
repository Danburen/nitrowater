<script setup lang="ts">
/**
 * Instance console shell — a GitHub-style two-column page at `/my-instances`.
 *
 * <p>Left: the console nav (keys / machines / terminal). Right: the routed panel. The three panels
 * are routes rather than tabs so a machine's terminal is linkable
 * (`/my-instances/terminal?instance=<uuid>`) and the browser back button keeps working when a key
 * row jumps to the machine list.</p>
 *
 * <p>The shell owns the session guard and the initial data load; panels reuse the module-scope
 * state from {@link useInstances} so switching views never refetches.</p>
 */
import { watch } from 'vue'
import { useRoute } from 'vue-router'
import { useAuth } from '../../auth/useAuth'
import PathIcon from '../../shared/ui/PathIcon.vue'
import {
  credentialsTotal,
  instances,
  loadCredentialIndex,
  loadCredentials,
  loadInstances,
  onlineInstances,
} from './useInstances'

const { session, loading: authLoading, login } = useAuth()
const route = useRoute()

interface ConsoleNavItem {
  to: string
  label: string
  icon: string
  count: () => number | null
}

const NAV: ConsoleNavItem[] = [
  {
    to: '/my-instances/keys',
    label: 'API Key',
    icon: 'M21 2l-2 2m-7.6 7.6a5.5 5.5 0 1 1-7.8 7.8 5.5 5.5 0 0 1 7.8-7.8zm0 0L15.5 7.5m0 0l3 3L22 7l-3-3',
    count: () => (authLoading.value ? null : credentialsTotal.value),
  },
  {
    to: '/my-instances/instances',
    label: '实例',
    icon: 'M4 4h16v6H4zM4 14h16v6H4zM8 7h.01M8 17h.01',
    count: () => (authLoading.value ? null : instances.value.length),
  },
  {
    to: '/my-instances/terminal',
    label: '命令终端',
    icon: 'M4 5h16v14H4zM8 9l3 3-3 3M13 15h4',
    count: () => (authLoading.value ? null : onlineInstances.value.length),
  },
]

/** /my-instances/keys must not light up /my-instances/instances-style prefixes. */
function isActive(to: string): boolean {
  return route.path === to || route.path.startsWith(`${to}/`)
}

watch(
  [authLoading, () => session.value?.authenticated],
  ([busy, authenticated]) => {
    if (busy) return
    if (!authenticated) {
      login(route.fullPath)
      return
    }
    void loadCredentials()
    void loadCredentialIndex()
    void loadInstances()
  },
  { immediate: true },
)
</script>

<template>
  <main
    v-if="authLoading"
    class="mx-auto flex min-h-[50vh] max-w-[1120px] items-center justify-center px-4 text-sm text-faint"
  >
    正在检查登录状态…
  </main>

  <main
    v-else-if="!session?.authenticated"
    class="mx-auto flex min-h-[50vh] max-w-[1120px] flex-col items-center justify-center gap-4 px-4 text-center"
  >
    <h1 class="text-xl font-semibold text-ink">
      登录后管理你的实例
    </h1>
    <p class="text-sm text-dim">
      签发 api-key、查看机器状态、在终端里下发命令都需要登录。
    </p>
    <button
      class="btn btn-primary"
      @click="login(route.fullPath)"
    >
      去登录
    </button>
  </main>

  <!-- Wide screens get a wider shell so the 860px+ tables never fold; the centered frame keeps the
       sidebar from drifting toward the middle of the viewport on 4K displays. -->
  <main
    v-else
    class="mx-auto max-w-[1120px] px-4 py-6 sm:px-6 xl:max-w-[1360px] 2xl:max-w-[1560px]"
  >
    <div class="mb-5">
      <h1 class="text-xl font-semibold tracking-tight text-ink">
        我的实例
      </h1>
    </div>

    <div class="grid gap-5 md:grid-cols-[230px_minmax(0,1fr)]">
      <aside class="h-fit rounded-[14px] border border-line bg-card p-4 md:sticky md:top-4">
        <nav class="flex gap-1 overflow-x-auto pb-1 md:flex-col md:overflow-visible md:pb-0">
          <router-link
            v-for="item in NAV"
            :key="item.to"
            :to="item.to"
            class="flex min-w-fit items-center gap-2 rounded-lg px-2.5 py-2 text-sm transition"
            :class="isActive(item.to)
              ? 'bg-accent/10 font-medium text-accent'
              : 'text-dim hover:bg-soft hover:text-ink'"
          >
            <PathIcon
              :path="item.icon"
              :size="16"
            />
            <span class="truncate">{{ item.label }}</span>
            <span
              v-if="item.count() !== null"
              class="ml-auto hidden rounded-md border border-line px-1.5 py-px font-mono text-[11px] text-faint md:inline-block"
            >
              {{ item.count() }}
            </span>
          </router-link>
        </nav>
      </aside>

      <div class="min-w-0">
        <router-view />
      </div>
    </div>
  </main>
</template>
