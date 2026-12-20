<script setup lang="ts">
/**
 * Command terminal — one browser SSE per target instance, plus a small command line on top of it.
 *
 * <p>Commands are fire-and-forget: `POST /api/ui/commands` answers 202 with a command id and the
 * plugin posts the result back to the server, which fans it out on this stream as a
 * `command_result` frame. So the console prints the dispatch immediately and fills in the output
 * when the matching frame arrives; a 12 s local timer marks unanswered commands instead of leaving
 * them "waiting" forever.</p>
 *
 * <p>Only the four whitelisted RPC methods are remote. Everything else (`help`, `clear`, `use`,
 * `ls`) stays local, which is also the escape hatch when the deployment turned the integration
 * off: the console still renders, it just cannot dispatch.</p>
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import PathIcon from '../../shared/ui/PathIcon.vue'
import UiTooltip from '../../shared/ui/UiTooltip.vue'
import {
  myInstanceCommand,
  myInstanceStreamUrl,
  type InstanceCommandResult,
  type InstanceLiveStatus,
  type InstanceOverviewItem,
} from '../../api/instance'
import { instances, loadError, loadInstances, onlineInstances } from './useInstances'

const route = useRoute()
const router = useRouter()

type LineKind = 'prompt' | 'info' | 'ok' | 'error' | 'out'

interface ConsoleLine {
  id: number
  kind: LineKind
  text: string
}

interface RemoteCommand {
  name: string
  usage: string
  summary: string
  /** Converts words to RPC params, or returns a usage error instead. */
  params?: (args: string[]) => Record<string, unknown> | string
}

const REMOTE_COMMANDS: RemoteCommand[] = [
  { name: 'status', usage: 'status', summary: '实例运行状态摘要' },
  { name: 'onlinePlayers', usage: 'onlinePlayers', summary: '在线玩家列表' },
  {
    name: 'broadcast',
    usage: 'broadcast <message>',
    summary: '向服务器广播一条消息',
    params: (args) => (args.length > 0 ? { message: args.join(' ') } : '用法：broadcast <message>'),
  },
  { name: 'reload', usage: 'reload', summary: '重载插件' },
]

const LOCAL_COMMANDS = [
  { name: 'help', usage: 'help', summary: '显示命令列表' },
  { name: 'ls', usage: 'ls', summary: '列出我的实例' },
  { name: 'use', usage: 'use <名称|UUID>', summary: '切换目标实例' },
  { name: 'clear', usage: 'clear', summary: '清屏' },
]

const ALL_NAMES = [...REMOTE_COMMANDS.map((command) => command.name), ...LOCAL_COMMANDS.map((command) => command.name)]

const targetId = ref('')
const target = computed<InstanceOverviewItem | null>(
  () => instances.value.find((row) => row.instanceId === targetId.value) ?? null,
)

const lines = ref<ConsoleLine[]>([])
const draft = ref('')
const scrollEl = ref<HTMLElement | null>(null)
const inputEl = ref<HTMLInputElement | null>(null)

/** Connection state of the browser stream (EventSource reconnects on its own). */
const streamState = ref<'idle' | 'connecting' | 'live' | 'error'>('idle')
const live = ref<{ status: InstanceLiveStatus; at: string } | null>(null)

let source: EventSource | null = null
let pollTimer: number | null = null
let sequence = 0
const history: string[] = []
let historyCursor = -1

/** Commands dispatched but not answered yet, keyed by command id. */
const pending = new Map<string, { method: string; startedAt: number; timer: number }>()
/** Results that beat their dispatch bookkeeping (a fast instance can answer first). */
const earlyResults = new Map<string, InstanceCommandResult>()

const MAX_LINES = 500
const LOCAL_TIMEOUT_MS = 12_000

const streamLabel = computed(() => {
  if (streamState.value === 'live') return '已连接'
  if (streamState.value === 'connecting') return '连接中…'
  if (streamState.value === 'error') return '连接中断'
  return '未连接'
})

function nowLabel(): string {
  return new Date().toLocaleTimeString('zh-CN', { hour12: false })
}

function scrollToEnd(): void {
  void nextTick(() => {
    const el = scrollEl.value
    if (el) el.scrollTop = el.scrollHeight
  })
}

/** @param kind rendering role @param text line content */
function print(kind: LineKind, text: string): void {
  lines.value.push({ id: ++sequence, kind, text })
  if (lines.value.length > MAX_LINES) lines.value.splice(0, lines.value.length - MAX_LINES)
  scrollToEnd()
}

/** @param data RPC payload @returns a readable multi-line rendering */
function pretty(data: unknown): string {
  if (data == null) return '(空)'
  if (typeof data === 'string') return data
  try {
    return JSON.stringify(data, null, 2)
  } catch {
    return String(data)
  }
}

function printHelp(): void {
  print('info', '远程命令（走实例 SSE，回执异步返回）')
  for (const command of REMOTE_COMMANDS) {
    print('out', `  ${command.usage.padEnd(24)}${command.summary}`)
  }
  print('info', '本地命令')
  for (const command of LOCAL_COMMANDS) {
    print('out', `  ${command.usage.padEnd(24)}${command.summary}`)
  }
  print('info', '提示：↑/↓ 翻历史，Tab 补全命令名或实例名。')
}

function printInstances(): void {
  if (instances.value.length === 0) {
    print('info', '还没有实例：在插件里执行 vcx remote set <key> 后，首次心跳会自动登记。')
    return
  }
  for (const row of instances.value) {
    const marker = row.instanceId === targetId.value ? '*' : ' '
    print(
      row.online ? 'ok' : 'out',
      `${marker} ${row.displayName.padEnd(22)} ${row.instanceId}  ${row.online ? '在线' : '离线'}`,
    )
  }
}

/**
 * Switches the console to one instance: closes the old stream, opens the new one and relinks the
 * URL so the view survives a reload.
 *
 * @param instanceId V-generated UUID
 * @param syncUrl   false for the initial pick (avoids a redundant history entry)
 */
function selectTarget(instanceId: string, syncUrl = true): void {
  if (instanceId === targetId.value && source) return
  closeStream()
  targetId.value = instanceId
  live.value = null
  if (syncUrl) {
    void router.replace({
      path: '/my-instances/terminal',
      query: instanceId ? { instance: instanceId } : {},
    })
  }
  if (!instanceId) return
  const row = instances.value.find((item) => item.instanceId === instanceId)
  print('info', `── ${row?.displayName ?? instanceId}${row && !row.online ? '（离线，命令可能没有回执）' : ''}`)
  openStream(instanceId)
}

function openStream(instanceId: string): void {
  const next = new EventSource(myInstanceStreamUrl(instanceId))
  source = next
  streamState.value = 'connecting'

  next.onopen = () => {
    if (source !== next) return
    streamState.value = 'live'
  }

  next.addEventListener('status', (event) => {
    if (source !== next) return
    try {
      const frame = JSON.parse((event as MessageEvent<string>).data) as {
        data?: InstanceLiveStatus
        receivedAt?: string
      }
      live.value = {
        status: frame.data ?? {},
        at: frame.receivedAt
          ? new Date(frame.receivedAt).toLocaleTimeString('zh-CN', { hour12: false })
          : nowLabel(),
      }
    } catch {
      // A malformed frame must not kill the stream; the next one replaces it.
    }
  })

  next.addEventListener('command_result', (event) => {
    if (source !== next) return
    try {
      settle(JSON.parse((event as MessageEvent<string>).data) as InstanceCommandResult)
    } catch {
      print('error', '命令回执解析失败，忽略该帧。')
    }
  })

  next.onerror = () => {
    if (source !== next) return
    const wasLive = streamState.value === 'live'
    streamState.value = 'error'
    if (wasLive) print('info', '… 实时通道断开，浏览器会自动重连（实例离线时不会恢复）。')
  }
}

function closeStream(): void {
  source?.close()
  source = null
  streamState.value = 'idle'
  for (const [commandId, entry] of pending) {
    window.clearTimeout(entry.timer)
    pending.delete(commandId)
  }
  earlyResults.clear()
}

/** Prints one result frame and retires its pending entry. */
function settle(payload: InstanceCommandResult): void {
  const entry = pending.get(payload.commandId)
  if (!entry) {
    earlyResults.set(payload.commandId, payload)
    return
  }
  window.clearTimeout(entry.timer)
  pending.delete(payload.commandId)
  const elapsed = Date.now() - entry.startedAt

  if (payload.result === 'OK') {
    print('ok', `✔ OK · ${elapsed}ms`)
    if (payload.data !== null && payload.data !== undefined) print('out', pretty(payload.data))
  } else if (payload.result === 'ERROR') {
    print('error', `✖ ERROR · ${elapsed}ms`)
    if (payload.error) print('error', payload.error)
    if (payload.data !== null && payload.data !== undefined) print('out', pretty(payload.data))
  } else {
    print('error', `◷ ${payload.result} · ${elapsed}ms`)
    if (payload.error) print('error', payload.error)
  }
}

async function dispatch(command: RemoteCommand, params: Record<string, unknown>): Promise<void> {
  const row = target.value
  if (!row) {
    print('error', '还没有选中实例，先执行 use <名称|UUID>。')
    return
  }
  try {
    const commandId = await myInstanceCommand(row.instanceId, command.name, params)
    const entry = {
      method: command.name,
      startedAt: Date.now(),
      timer: window.setTimeout(() => {
        if (!pending.delete(commandId)) return
        print('error', `◷ ${command.name} 在 ${LOCAL_TIMEOUT_MS / 1000}s 内没有回执（实例可能离线或插件未更新）。`)
      }, LOCAL_TIMEOUT_MS),
    }
    pending.set(commandId, entry)
    print('info', `→ ${command.name} ${Object.keys(params).length > 0 ? JSON.stringify(params) : ''}  [${commandId.slice(0, 8)}]`)

    // A very fast instance can post the result before the 202 above reaches us.
    const early = earlyResults.get(commandId)
    if (early) {
      earlyResults.delete(commandId)
      settle(early)
    }
  } catch (cause) {
    print('error', cause instanceof Error ? cause.message : String(cause))
  }
}

/** @param raw one command line @returns nothing; output is printed */
async function run(raw: string): Promise<void> {
  const text = raw.trim()
  if (!text) return
  if (history[history.length - 1] !== text) history.push(text)
  if (history.length > 100) history.shift()
  historyCursor = -1
  print('prompt', text)

  const [name, ...args] = text.split(/\s+/)

  if (name === 'help') {
    printHelp()
    return
  }
  if (name === 'clear') {
    lines.value = []
    return
  }
  if (name === 'ls') {
    printInstances()
    return
  }
  if (name === 'use') {
    const wanted = args.join(' ').trim()
    if (!wanted) {
      print('error', '用法：use <名称|UUID>')
      return
    }
    const needle = wanted.toLowerCase()
    const byName = instances.value.filter((row) => row.displayName.toLowerCase() === needle)
    if (byName.length > 1) {
      print('error', `「${wanted}」对应多台机器，请改用 UUID：`)
      for (const row of byName) print('out', `  ${row.instanceId}`)
      return
    }
    const match = byName[0]
      ?? instances.value.find((row) => row.instanceId.toLowerCase() === needle)
      ?? instances.value.find((row) => row.instanceId.toLowerCase().startsWith(needle))
    if (!match) {
      print('error', `找不到实例「${wanted}」，先执行 ls 看看有哪些。`)
      return
    }
    selectTarget(match.instanceId)
    return
  }

  const command = REMOTE_COMMANDS.find((item) => item.name === name)
  if (!command) {
    print('error', `未知命令「${name}」。输入 help 查看可用命令。`)
    return
  }
  const params = command.params ? command.params(args) : {}
  if (typeof params === 'string') {
    print('error', params)
    return
  }
  await dispatch(command, params)
}

function submit(): void {
  const text = draft.value
  draft.value = ''
  void run(text)
}

function historyPrev(): void {
  if (history.length === 0) return
  historyCursor = historyCursor < 0 ? history.length - 1 : Math.max(0, historyCursor - 1)
  draft.value = history[historyCursor] ?? ''
}

function historyNext(): void {
  if (historyCursor < 0) return
  historyCursor += 1
  if (historyCursor >= history.length) {
    historyCursor = -1
    draft.value = ''
    return
  }
  draft.value = history[historyCursor] ?? ''
}

/** Completes the command name, or an instance display name after `use`. */
function complete(): void {
  const parts = draft.value.split(/\s+/)
  if (parts.length <= 1) {
    const prefix = parts[0] ?? ''
    const matches = ALL_NAMES.filter((name) => name.startsWith(prefix))
    if (matches.length === 1) draft.value = `${matches[0]} `
    else if (matches.length > 1) print('info', matches.join('  '))
    return
  }
  if (parts[0] === 'use') {
    const prefix = (parts[1] ?? '').toLowerCase()
    const matches = instances.value
      .map((row) => row.displayName)
      .filter((name) => name.toLowerCase().startsWith(prefix))
    if (matches.length === 1) draft.value = `use ${matches[0]}`
    else if (matches.length > 1) print('info', matches.join('  '))
  }
}

function reconnect(): void {
  if (!target.value) return
  print('info', '重新打开实时通道…')
  closeStream()
  openStream(target.value.instanceId)
}

watch(
  () => route.query.instance,
  (value) => {
    const next = typeof value === 'string' ? value : ''
    if (next && next !== targetId.value) selectTarget(next, false)
  },
)

onMounted(async () => {
  await loadInstances()
  const wanted = typeof route.query.instance === 'string' ? route.query.instance : ''
  const exact = instances.value.find((row) => row.instanceId === wanted)
  const candidate = exact
    ?? onlineInstances.value[0]
    ?? instances.value[0]
  if (candidate) {
    selectTarget(candidate.instanceId, !exact)
    print('info', '输入 help 查看命令；命令通过 SSE 下发，回执异步返回。')
  } else {
    print('info', '还没有可用的实例：先签发 key，并在插件里执行 vcx remote set <key>。')
  }
  inputEl.value?.focus()
  // The registry row (online / last heartbeat) is a snapshot; refresh it so the target list does
  // not keep advertising a machine that went away while this tab stayed open.
  pollTimer = window.setInterval(() => void loadInstances(true), 30_000)
})

onBeforeUnmount(() => {
  if (pollTimer != null) window.clearInterval(pollTimer)
  pollTimer = null
  closeStream()
})
</script>

<template>
  <div class="space-y-3">
    <p
      v-if="loadError"
      class="rounded-[9px] border border-danger/30 bg-danger/5 px-3 py-2 text-[12.5px] text-danger"
    >
      {{ loadError }}
    </p>

    <section class="overflow-hidden rounded-[14px] border border-line bg-card">
      <header class="flex flex-wrap items-center gap-x-3 gap-y-2 border-b border-line px-3 py-2">
        <label class="flex min-w-0 items-center gap-2 text-[12px] text-faint">
          实例
          <select
            class="select w-auto max-w-[260px] py-1 text-[12.5px]"
            :value="targetId"
            aria-label="目标实例"
            @change="selectTarget(($event.target as HTMLSelectElement).value)"
          >
            <option
              v-if="instances.length === 0"
              value=""
            >
              暂无实例
            </option>
            <option
              v-for="row in instances"
              :key="row.instanceId"
              :value="row.instanceId"
            >
              {{ row.online ? '●' : '○' }} {{ row.displayName }}
            </option>
          </select>
        </label>

        <span
          class="inline-flex items-center gap-1.5 rounded-md border px-2 py-0.5 text-[11.5px]"
          :class="{
            'border-ok/40 bg-ok/10 text-ok': streamState === 'live',
            'border-warn/40 bg-warn/10 text-warn': streamState === 'connecting',
            'border-danger/40 bg-danger/10 text-danger': streamState === 'error',
            'border-line bg-soft text-faint': streamState === 'idle',
          }"
        >
          <span
            class="size-1.5 rounded-full bg-current"
            aria-hidden="true"
          />
          {{ streamLabel }}
        </span>

        <div class="ml-auto flex items-center gap-1">
          <UiTooltip text="重连实时通道">
            <button
              type="button"
              class="icon-btn"
              :disabled="!target"
              aria-label="重连实时通道"
              @click="reconnect"
            >
              <PathIcon
                path="M23 4v6h-6M1 20v-6h6M3.51 9a9 9 0 0 1 14.85-3.36L23 10M1 14l4.64 4.36A9 9 0 0 0 20.49 15"
                :size="15"
              />
            </button>
          </UiTooltip>
          <UiTooltip text="清屏">
            <button
              type="button"
              class="icon-btn"
              :disabled="lines.length === 0"
              aria-label="清屏"
              @click="lines = []"
            >
              <PathIcon
                path="M3 6h18M8 6V4h8v2M19 6l-1 14H6L5 6M10 11v6M14 11v6"
                :size="15"
              />
            </button>
          </UiTooltip>
        </div>
      </header>

      <div
        v-if="target"
        class="flex flex-wrap items-center gap-x-4 gap-y-1 border-b border-line bg-soft/40 px-3 py-1.5 font-mono text-[11.5px] text-dim"
      >
        <span
          class="inline-flex items-center gap-1.5"
          :class="target.online ? 'text-ok' : 'text-faint'"
        >
          <span
            class="size-1.5 rounded-full bg-current"
            aria-hidden="true"
          />
          {{ target.online ? '在线' : '离线' }}
        </span>
        <template v-if="live">
          <span>玩家 {{ live.status.onlinePlayers ?? '—' }}</span>
          <span>服务器 {{ live.status.servers ?? '—' }}/{{ live.status.declaredServers ?? '—' }}</span>
          <span>频道 {{ live.status.channels ?? '—' }}</span>
          <span>广播 {{ live.status.broadcasts ?? '—' }}</span>
          <span
            class="ml-auto text-faint"
            title="最近状态帧时间"
          >
            {{ live.at }}
          </span>
        </template>
        <span
          v-else
          class="text-faint"
        >
          等待状态…
        </span>
      </div>

      <div
        ref="scrollEl"
        class="h-[380px] cursor-text overflow-y-auto overscroll-contain bg-bg/40 px-3 py-2 font-mono text-[12.5px] leading-relaxed selection:bg-accent/25 md:h-[440px]"
        role="log"
        aria-live="polite"
        aria-relevant="additions"
        aria-label="命令输出"
        @click="inputEl?.focus()"
      >
        <div
          v-for="line in lines"
          :key="line.id"
          class="whitespace-pre-wrap break-words"
          :class="{
            'text-dim': line.kind === 'info',
            'text-ok': line.kind === 'ok',
            'text-danger': line.kind === 'error',
            'text-ink': line.kind === 'out' || line.kind === 'prompt',
          }"
        >
          <template v-if="line.kind === 'prompt'">
            <span
              class="select-none text-accent"
              aria-hidden="true"
            >❯ </span>{{ line.text }}
          </template>
          <template v-else>
            {{ line.text }}
          </template>
        </div>
        <p
          v-if="lines.length === 0"
          class="text-[12.5px] text-faint"
        >
          输入 help 查看可用命令。
        </p>
      </div>

      <form
        class="flex items-center gap-2 border-t border-line px-3 py-2 font-mono text-[13px] transition focus-within:bg-soft/30 focus-within:shadow-[inset_0_0_0_1px_var(--color-accent)]"
        @submit.prevent="submit"
      >
        <span
          class="select-none text-accent"
          aria-hidden="true"
        >❯</span>
        <label
          class="sr-only"
          for="instance-command-input"
        >命令输入</label>
        <input
          id="instance-command-input"
          ref="inputEl"
          v-model="draft"
          name="command"
          class="min-w-0 flex-1 bg-transparent text-ink outline-none placeholder:text-faint"
          placeholder="输入命令，help 查看列表"
          autocomplete="off"
          autocapitalize="off"
          spellcheck="false"
          @keydown.up.prevent="historyPrev"
          @keydown.down.prevent="historyNext"
          @keydown.tab.prevent="complete"
        >
        <button
          type="submit"
          class="btn btn-primary btn-sm"
          :disabled="!draft.trim()"
        >
          发送
        </button>
      </form>

      <footer class="flex flex-wrap items-center gap-x-3 gap-y-1 border-t border-line bg-soft/30 px-3 py-1.5 text-[11.5px] text-faint">
        <span class="inline-flex items-center gap-1">
          <kbd class="rounded border border-line bg-card px-1 font-mono text-[10.5px] text-dim">↑</kbd>
          <kbd class="rounded border border-line bg-card px-1 font-mono text-[10.5px] text-dim">↓</kbd>
          历史
        </span>
        <span class="inline-flex items-center gap-1">
          <kbd class="rounded border border-line bg-card px-1 font-mono text-[10.5px] text-dim">Tab</kbd>
          补全
        </span>
        <span>Enter 发送</span>
        <span class="ml-auto">回执异步返回，12 秒未回执记为超时</span>
      </footer>
    </section>
  </div>
</template>
