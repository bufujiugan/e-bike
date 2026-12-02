<script setup lang="ts">
import { ref, watch } from 'vue'
import api from '../api'
import { tr } from '../i18n/language'
import { customerStatusError, type LockSku } from '../customer-status-api'

const props = defineProps<{ modelId?: number; disabled?: boolean }>()
const selected = defineModel<LockSku | null>({ required: true })
const options = ref<LockSku[]>([])
const loading = ref(false)
const failure = ref('')
const refresh = ref(0)
watch([() => props.modelId, refresh], async ([modelId], _, onCleanup) => {
  let current = true
  onCleanup(() => { current = false })
  selected.value = null
  options.value = []
  failure.value = ''
  loading.value = !!modelId
  if (!modelId) return
  try {
    const { data } = await api.get<{ data: LockSku[] }>('/api/customer/inventory-lock-skus', { params: { modelId } })
    if (!current) return
    options.value = data.data
    if (options.value.length === 1) selected.value = options.value[0]
  } catch (cause) {
    if (current) failure.value = customerStatusError(cause, '规格加载失败')
  } finally {
    if (current) loading.value = false
  }
}, { immediate: true })
</script>

<template>
  <el-form-item label="SKU" required>
    <el-select v-model="selected" value-key="skuId" filterable :loading="loading" :disabled="disabled || !modelId"
      :placeholder="tr('选择该车型的 SKU')">
      <el-option v-for="sku in options" :key="sku.skuId" :value="sku"
        :label="[sku.skuCode, sku.productName, sku.specification, tr('可锁定 {quantity} 台', { quantity: sku.availableQty })].filter(Boolean).join(' · ')" />
    </el-select>
    <div v-if="modelId && !loading && !options.length" role="status">
      {{ tr(failure || '该车型暂无有库存的 SKU，请核对该车型的入库规格。') }}
      <el-button link :disabled="disabled" @click="refresh++">{{ tr('重新查询') }}</el-button>
    </div>
  </el-form-item>
</template>
