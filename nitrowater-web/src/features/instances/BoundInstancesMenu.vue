<script setup lang="ts">
/**
 * Hover / click dropdown listing the instances bound to one API key.
 *
 * <p>Each row shows the instance name, UUID and online state; selecting a row navigates to the
 * instance management page and focuses that instance.</p>
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import type { InstanceOverviewItem } from '../../api/instance'
import PathIcon from '../../shared/ui/PathIcon.vue'

const props = defineProps<{
  instances: InstanceOverviewItem[]
}>()

const emit = defineEmits<{
  (event: 'select', instanceId: string): void
}>()

const root = ref<HTMLElement | null>(null)
const open = ref(false)
const hovered = ref(false)

const visible = computed(() => props.instances.length > 0 && (hovered.value || open.value))

function close(): void {
  open.value = false
  hovered.value = false
}

function toggle(): void {
  open.value = !open.value
}

function select(item: InstanceOverviewItem): void {
  close()
  emit('select', item.instanceId)
}

function onDocumentPointerDown(event: PointerEvent): void {
  if (!visible.value || !root.value) return
  if (event.target instanceof Node && !root.value.contains(event.target)) close()
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key !== 'Escape' || !visible.value) return
  event.preventDefault()
  close()
}

onMounted(() => document.addEventListener('pointerdown', onDocumentPointerDown))
onBeforeUnmount(() => document.removeEventListener('pointerdown', onDocumentPointerDown))
</script>

<template>
  <span
    v-if="instances.length === 0"
    class="text-[12px] text-faint"
  >未绑定</span>
  <span
    v-else
    ref="root"
    class="relative inline-flex"
    @mouseenter="hovered = true"
    @mouseleave="hovered = false"
    @keydown="onKeydown"
  >
    <button
      type="button"
      class="inline-flex items-center gap-1.5 rounded-[8px] border border-line bg-soft/60 px-3 py-1.5 text-[13px] text-dim transition hover:border-line-strong hover:text-ink"
      aria-haspopup="true"
      :aria-expanded="visible"
      @click="toggle"
    >
      <span>{{ instances.length }} 个实例</span>
      <PathIcon
        path="M6 9l6 6 6-6"
        :size="13"
        class="transition-transform"
        :class="visible ? 'rotate-180' : ''"
      />
    </button>

    <div
      v-if="visible"
      class="absolute left-0 top-full z-30 mt-1.5 w-[340px] max-w-[calc(100vw-2rem)] rounded-[12px] border border-line bg-card p-1.5 shadow-xl"
      role="menu"
    >
      <button
        v-for="item in instances"
        :key="item.instanceId"
        type="button"
        role="menuitem"
        class="flex w-full items-center gap-2 rounded-[8px] px-2.5 py-2 text-left transition hover:bg-soft"
        @click="select(item)"
      >
        <span
          class="size-1.5 shrink-0 rounded-full"
          :class="item.online ? 'bg-ok' : 'bg-line-strong'"
          aria-hidden="true"
        />
        <span class="min-w-0 flex-1">
          <span class="block truncate text-[13px] text-ink">{{ item.displayName }}</span>
          <span
            class="mt-0.5 block truncate font-mono text-[11px] text-faint"
            :title="item.instanceId"
          >{{ item.instanceId }}</span>
        </span>
        <span
          class="shrink-0 text-[11px]"
          :class="item.online ? 'text-ok' : 'text-faint'"
        >{{ item.online ? '在线' : '离线' }}</span>
        <PathIcon
          path="M9 5l7 7-7 7"
          :size="13"
          class="shrink-0 text-faint"
        />
      </button>
    </div>
  </span>
</template>
