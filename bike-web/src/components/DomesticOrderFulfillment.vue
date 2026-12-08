<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import api from '../api'
import { tr } from '../i18n/language'
import { hasAnyPermission, hasPermission, type PermissionContext } from '../permissions'
import BusinessAttachmentUpload from './BusinessAttachmentUpload.vue'

type Step = { code: string; title: string; completed: boolean; canConfirm: boolean }
type Receipt = { id: string; fileName: string }
type Workflow = { steps: Step[]; receipts: Receipt[]; waybills: { carrier: string; trackingNo: string }[] }

const props = defineProps<{ order: { id: number; status: string; transportArrangement?: string | null }; context: PermissionContext | null }>()
const workflow = ref<Workflow>()
const loading = ref(false), saving = ref(false), error = ref('')
const carrier = ref(''), trackingNo = ref('')
const completed = computed(() => workflow.value?.steps.filter(step => step.completed).length ?? 0)
const current = computed(() => workflow.value?.steps.find(step => !step.completed))
const active = computed(() => !['CLOSED', 'CANCELLED'].includes(props.order.status))
const canWrite = computed(() => active.value && hasPermission(props.context, 'ORDER_WRITE'))
const canUpload = computed(() => active.value && hasAnyPermission(props.context, ['ORDER_WRITE','PI_PAYMENT_CONFIRM']))
const endpoint = computed(() => `/api/orders/${props.order.id}/fulfillment`)
let sequence = 0
async function refresh() {
  const request = ++sequence
  loading.value = true
  try {
    const response = await api.get<{ data: Workflow }>(endpoint.value)
    if (request === sequence) { workflow.value = response.data.data; error.value = '' }
  } catch (failure) {
    if (request === sequence) error.value = message(failure, '履约进度加载失败')
  } finally {
    if (request === sequence) loading.value = false
  }
}

function message(failure: unknown, fallback: string) {
  return tr(api.isAxiosError(failure) && failure.response?.data?.message || fallback)
}

async function saveWaybill() {
  if (saving.value || !carrier.value.trim() || !trackingNo.value.trim()) return
  saving.value = true
  try {
    await api.post(endpoint.value + '/waybills', { carrier: carrier.value.trim(), trackingNo: trackingNo.value.trim() })
    trackingNo.value = ''
    ElMessage.success(tr('快递单号已保存'))
    await refresh()
  } catch (failure) { ElMessage.error(message(failure, '快递单号保存失败')) }
  finally { saving.value = false }
}

async function confirmStep(step: Step) {
  if (saving.value) return
  try { await ElMessageBox.confirm(tr(step.title) + '？', tr('确认办理')) }
  catch { return }
  saving.value = true
  try {
    await api.put(endpoint.value + '/steps/' + step.code)
    await refresh()
  } catch (failure) { ElMessage.error(message(failure, '履约步骤保存失败')) }
  finally { saving.value = false }
}

async function download(receipt: Receipt) {
  try {
    const response = await api.get(endpoint.value + '/receipts/' + receipt.id, { responseType: 'blob' })
    const url = URL.createObjectURL(response.data)
    const link = document.createElement('a')
    link.href = url
    link.download = receipt.fileName
    link.click()
    window.setTimeout(() => URL.revokeObjectURL(url), 1000)
  } catch (failure) { ElMessage.error(message(failure, '凭证下载失败')) }
}

watch(() => [props.order.id, props.order.status, props.order.transportArrangement], refresh, { immediate: true })
</script>

<template>
  <section class="domestic-fulfillment" :aria-label="tr('内销履约')" v-loading="loading && !workflow">
    <el-alert v-if="error" :title="error" type="error" :closable="false"><el-button link @click="refresh">{{ tr('重试') }}</el-button></el-alert>
    <template v-if="workflow">
      <header><h3>{{ tr('履约进度') }}　{{ completed }}/{{ workflow.steps.length }}</h3>
        <el-progress :percentage="Math.round(completed / workflow.steps.length * 100)" />
      </header>
      <p v-if="current && active">{{ tr('当前任务') }} · <strong>{{ tr(current.title) }}</strong></p>
      <details>
        <summary>{{ tr('查看全部履约步骤') }}</summary>
        <ol><li v-for="step in workflow.steps" :key="step.code">
          <span>{{ tr(step.title) }}</span>
          <el-button v-if="active && step.canConfirm && hasPermission(context, step.code === 'SETTLED' ? 'PI_PAYMENT_CONFIRM' : 'ORDER_WRITE')"
            link type="primary" :disabled="saving" @click="confirmStep(step)">{{ tr('确认办理') }}</el-button>
          <small v-else>{{ tr(step.completed ? '已完成' : '待办理') }}</small>
        </li></ol>
      </details>
      <details><summary>{{ tr('收款水单') }}</summary>
        <BusinessAttachmentUpload v-if="canUpload" :endpoint="endpoint + '/receipts'" @saved="refresh" />
        <ul v-if="workflow.receipts.length"><li v-for="receipt in workflow.receipts" :key="receipt.id">
          <span>{{ receipt.fileName }}</span><el-button link type="primary" @click="download(receipt)">{{ tr('下载') }}</el-button>
        </li></ul>
        <p v-else>{{ tr('暂无可查看的水单') }}</p>
      </details>
      <details><summary>{{ tr('快递单号') }}（{{ workflow.waybills.length }}）</summary>
        <el-form v-if="canWrite" label-position="top" @submit.prevent="saveWaybill">
          <el-form-item :label="tr('快递公司')"><el-input v-model="carrier" maxlength="100" /></el-form-item>
          <el-form-item :label="tr('快递单号')"><el-input v-model="trackingNo" maxlength="100" /></el-form-item>
          <el-button type="primary" native-type="submit" :loading="saving" :disabled="!carrier.trim() || !trackingNo.trim()">{{ tr('添加快递单号') }}</el-button>
        </el-form>
        <ul v-if="workflow.waybills.length"><li v-for="waybill in workflow.waybills" :key="JSON.stringify([waybill.carrier, waybill.trackingNo])">
          <span>{{ waybill.carrier }}</span><strong>{{ waybill.trackingNo }}</strong>
        </li></ul>
      </details>
    </template>
  </section>
</template>

<style scoped>
.domestic-fulfillment { margin: 16px 0; padding: 16px; border: 1px solid var(--el-border-color); border-radius: 10px; }
header, li { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 8px; }
h3 { margin: 0; font-size: 16px; }
header .el-progress { width: min(220px, 100%); }
details { border-top: 1px solid var(--el-border-color-lighter); }
summary { padding: 12px 0; cursor: pointer; font-weight: 600; }
ul, ol { padding: 0; margin: 0 0 12px; }
ol { counter-reset: step; }
ol li { justify-content: flex-start; counter-increment: step; }
ol li::before { content: counter(step) "."; color: var(--el-text-color-secondary); }
ol li span { flex: 1; }
li { padding: 5px 0; overflow-wrap: anywhere; }
.el-form { display: flex; flex-wrap: wrap; align-items: flex-end; gap: 12px; margin-bottom: 12px; }
.el-form-item { flex: 1 1 150px; margin: 0; }
</style>
