<script setup lang="ts">
import { tr } from '../i18n/language'

defineProps<{ number: number; title: string; hint?: string }>()
</script>

<template>
  <div class="workflow-current">
    <div class="workflow-step-number">{{ number }}</div>
    <div class="workflow-current-copy">
      <span>{{ tr('当前任务') }}</span>
      <h3>{{ title }}</h3>
      <p v-if="hint">{{ hint }}</p>
    </div>
    <slot />
  </div>
</template>

<style scoped>
.workflow-current { display: grid; grid-template-columns: 36px minmax(0, 1fr) auto; align-items: center; gap: 14px; margin-top: 16px; padding: 16px; border-left: 3px solid #1677c8; background: #f4f8fc; }
.workflow-step-number { width: 32px; height: 32px; display: grid; place-items: center; border-radius: 50%; background: #1677c8; color: #fff; font-weight: 700; }
.workflow-current-copy span { font-size: 12px; color: #65758a; }
.workflow-current-copy h3 { margin: 3px 0 0; font-size: 17px; }
.workflow-current-copy p { margin: 5px 0 0; color: #a15c00; font-size: 12px; }
@media (max-width: 620px) {
  .workflow-current { grid-template-columns: 32px minmax(0, 1fr); }
  .workflow-current :deep(.el-button) { grid-column: 1 / -1; width: 100%; margin: 0; }
}
</style>
