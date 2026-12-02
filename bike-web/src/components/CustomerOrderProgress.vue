<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import api from '../api'
import { customerStatusError, type CustomerOrder, type CustomerOrderProgress } from '../customer-status-api'
import { tr } from '../i18n/language'

const props = defineProps<{ order: CustomerOrder; statusLabel: (status: string) => string }>()
const progress = ref<CustomerOrderProgress | null>(null)
const error = ref('')
const attempt = ref(0)
const fulfillment = computed(() => progress.value?.fulfillment)
watch([() => props.order, attempt], async ([order], _, onCleanup) => {
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  progress.value = null
  error.value = ''
  try {
    const response = await api.get<{ data: CustomerOrderProgress }>('/api/customer/order-progress', {
      params: { kind: order.kind, id: order.id }, signal: controller.signal,
    })
    if (!controller.signal.aborted) progress.value = response.data.data
  } catch (cause) {
    if (!controller.signal.aborted) error.value = customerStatusError(cause, '订单进度加载失败')
  }
}, { immediate: true })
</script>

<template>
  <section class="order-progress" :aria-label="tr('订单进度')" :aria-busy="!progress && !error">
    <p v-if="error" role="alert">{{ tr(error) }} <el-button link type="primary" @click="attempt++">{{ tr('重试') }}</el-button></p>
    <p v-else-if="!progress" role="status">{{ tr('正在读取订单进度…') }}</p>
    <template v-else-if="fulfillment">
      <strong>{{ tr('履约进度') }} · {{ tr('已完成 {done}/{total} 步', { done: fulfillment.completedSteps.length, total: fulfillment.totalCount }) }}</strong>
      <el-progress :percentage="Math.round(fulfillment.completedSteps.length * 100 / fulfillment.totalCount)" />
      <p>{{ fulfillment.currentStep ? tr('当前步骤') + ' · ' + tr(fulfillment.currentStep) : tr('履约已完成') }}</p>
      <details v-if="fulfillment.completedSteps.length">
        <summary>{{ tr('查看已完成步骤') }}</summary>
        <ul><li v-for="step in fulfillment.completedSteps" :key="step">{{ tr(step) }}</li></ul>
      </details>
    </template>
    <template v-else>
      <strong>{{ tr('当前状态') }} · {{ tr(statusLabel(progress.order.status)) }}</strong>
      <p v-if="progress.order.kind === 'ORDER'">{{ tr('已发 {shipped}/{total} 台', { shipped: progress.order.shippedQty, total: progress.order.orderQty }) }}</p>
    </template>
  </section>
</template>

<style scoped>
.order-progress { box-sizing: border-box; width: min(100%, 34rem, 86vw); padding: 12px 18px; color: var(--el-text-color-primary); }
.order-progress p { margin: 6px 0; }
.order-progress .el-progress { margin-top: 8px; }
.order-progress summary { width: fit-content; cursor: pointer; color: var(--el-color-primary); padding: 8px 0; }
.order-progress ul { margin: 0; padding-inline-start: 20px; line-height: 1.7; }
</style>
