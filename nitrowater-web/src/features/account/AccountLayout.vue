<script setup lang="ts">
/**
 * Personal-centre shell: profile / API key / bound instance routes share one left sidebar.
 *
 * <p>The portal header stays visible; the sidebar gives the account area its own local
 * navigation so instance and key management are no longer mixed into one page or duplicated in
 * the global nav bar.</p>
 */
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { useAuth } from '../../auth/useAuth'
import PathIcon from '../../shared/ui/PathIcon.vue'

interface AccountNavItem {
  to: string
  label: string
  icon: string
}

const NAV: AccountNavItem[] = [
  {
    to: '/account',
    label: '账号设置',
    icon: 'M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21a8 8 0 0 1 16 0',
  },
  {
    to: '/account/keys',
    label: 'API Key 管理',
    icon: 'M21 2l-2 2m-7.6 7.6a5.5 5.5 0 1 1-7.8 7.8 5.5 5.5 0 0 1 7.8-7.8zm0 0L15.5 7.5m0 0l3 3L22 7l-3-3',
  },
  {
    to: '/account/instances',
    label: '实例管理',
    icon: 'M4 4h16v6H4zM4 14h16v6H4zM8 7h.01M8 17h.01',
  },
]

const route = useRoute()
const { session, loading: authLoading, login } = useAuth()

const displayName = computed(() => session.value?.name || session.value?.username || '用户')
const username = computed(() => session.value?.username || '')
const initial = computed(() => displayName.value.slice(0, 1).toUpperCase())

function isActive(to: string): boolean {
  if (to === '/account') return route.path === '/account'
  return route.path === to || route.path.startsWith(`${to}/`)
}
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
      登录后进入个人中心
    </h1>
    <p class="text-sm text-dim">
      管理账号信息、API Key 和 VeloChatX 实例绑定都需要登录。
    </p>
    <button
      type="button"
      class="btn btn-primary"
      @click="login(route.fullPath)"
    >
      去登录
    </button>
  </main>

  <main
    v-else
    class="mx-auto max-w-[1120px] px-4 py-6 sm:px-6 xl:max-w-[1240px]"
  >
    <div class="mb-5">
      <h1 class="text-xl font-semibold tracking-tight text-ink">
        个人中心
      </h1>
      <p class="mt-1 text-sm text-dim">
        管理账号信息、API Key 与已绑定的 VeloChatX 实例。
      </p>
    </div>

    <div class="grid gap-5 md:grid-cols-[230px_minmax(0,1fr)]">
      <aside class="h-fit rounded-[14px] border border-line bg-card p-4 md:sticky md:top-4">
        <div class="flex items-center gap-3 px-1 pb-4">
          <img
            v-if="session.picture"
            :src="session.picture"
            alt=""
            class="size-10 shrink-0 rounded-full object-cover"
          >
          <span
            v-else
            class="grid size-10 shrink-0 place-items-center rounded-full bg-soft text-sm font-semibold text-dim"
          >
            {{ initial }}
          </span>
          <div class="min-w-0">
            <p class="truncate text-sm font-semibold text-ink">
              {{ displayName }}
            </p>
            <p class="truncate text-xs text-faint">
              {{ username }}
            </p>
          </div>
        </div>
        <div class="mb-3 h-px bg-line" />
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
          </router-link>
        </nav>
      </aside>

      <div class="min-w-0">
        <router-view />
      </div>
    </div>
  </main>
</template>
