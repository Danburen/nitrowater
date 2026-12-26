<script setup lang="ts">
import { toasts } from './toast'

const styles: Record<string, string> = {
  success: 'border-ok/50 text-ok',
  warning: 'border-warn/50 text-warn',
  error: 'border-danger/50 text-danger',
  info: 'border-accent/50 text-accent',
}
</script>

<template>
  <Teleport to="body">
    <div
      class="pointer-events-none fixed bottom-4 right-4 z-[9000] flex w-72 flex-col gap-2"
      aria-live="polite"
    >
      <div
        v-for="item in toasts"
        :key="item.id"
        class="pointer-events-auto rounded-lg border bg-card px-3 py-2 text-sm shadow-xl"
        :class="styles[item.type]"
      >
        {{ item.text }}
      </div>
    </div>
  </Teleport>
</template>
