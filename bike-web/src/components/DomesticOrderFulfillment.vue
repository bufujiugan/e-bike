<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import api from '../api'
import { tr } from '../i18n/language'
import { hasAnyPermission, hasPermission, type PermissionContext } from '../permissions'
import BusinessAttachmentUpload from './BusinessAttachmentUpload.vue'
import FulfillmentCurrentTask from './FulfillmentCurrentTask.vue'

type Step = { code: string; title: string; completed: boolean; canConfirm: boolean }
type Receipt = { id: string; fileName: string }
type Workflow = { steps: Step[]; receipts: Receipt[]; waybills: { carrier: string; trackingNo: string }[] }

const props = defineProps<{ order: { id: number; status: string; transportArrangement?: string | null }; context: PermissionContext | null }>()
const emit = defineEmits<{ transport: []; contract: [] }>()
const workflow = ref<Workflow>()
const loading = ref(false), saving = ref(false), error = ref('')
const carrier = ref(''), trackingNo = ref('')
const uploading = ref(false)
const receiptOpen = ref(false), waybillOpen = ref(false)
const completed = computed(() => workflow.value?.steps.filter(step => step.completed).length ?? 0)
const current = computed(() => workflow.value?.steps.find(step => !step.completed))
const active = computed(() => !['CLOSED', 'CANCELLED'].includes(props.order.status))
const canWrite = computed(() => active.value && hasPermission(props.context, 'ORDER_WRITE'))
const canUpload = computed(() => active.value && hasAnyPermission(props.context, ['ORDER_WRITE','PI_PAYMENT_CONFIRM']))
const endpoint = computed(() => `/api/orders/${props.order.id}/fulfillment`)
function canProcess(step: Step) {
  if (!active.value || step.completed) return false
  switch (step.code) {
    case 'RECEIPT': return canUpload.value
    case 'CONFIRMED':
    case 'TRANSPORT':
    case 'TRACKING': return canWrite.value
    case 'SETTLED': return step.canConfirm && hasPermission(props.context, 'PI_PAYMENT_CONFIRM')
    default: return step.canConfirm && canWrite.value
  }
}
const actionLabel = computed(() => {
  if (current.value?.code === 'CONFIRMED') return tr('办理合同与订单确认')
  if (current.value?.code === 'RECEIPT') return tr('上传收款水单')
  return tr(current.value?.title ?? '')
})
const actionHint = computed(() => {
  const step = current.value
  if (!step || canProcess(step)) return ''
  if (step.code === 'DISPATCHED') return tr('请由仓库人员在 PDA 扫码完成实际出库。')
  if (step.code === 'INVENTORY' && !step.canConfirm) return tr('请联系业务人员核对库存并处理占用。')
  if (step.code === 'SETTLED') return tr('请联系财务人员维护收款记录。')
  return tr('请联系有办理权限的经办人。')
})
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

function openStep(step: Step) {
  if (saving.value || !canProcess(step)) return
  switch (step.code) {
    case 'CONFIRMED': emit('contract'); break
    case 'RECEIPT': receiptOpen.value = true; break
    case 'TRACKING': waybillOpen.value = true; break
    case 'TRANSPORT': emit('transport'); break
    default: void confirmStep(step)
  }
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
        <el-progress :percentage="workflow.steps.length ? Math.round(completed / workflow.steps.length * 100) : 0" />
      </header>
      <FulfillmentCurrentTask v-if="current && active" :number="workflow.steps.indexOf(current) + 1" :title="tr(current.title)" :hint="actionHint">
        <el-button v-if="canProcess(current)" type="primary" :loading="saving" @click="openStep(current)">{{ actionLabel }}</el-button>
      </FulfillmentCurrentTask>
      <p v-else-if="!current">{{ tr('履约已完成') }}</p>
      <div class="support-actions">
        <el-button v-if="current?.code !== 'RECEIPT' || !canUpload" @click="receiptOpen = true">{{ tr('收款水单') }}</el-button>
        <el-button v-if="current?.code !== 'TRACKING' || !canWrite" @click="waybillOpen = true">{{ tr('快递单号') }}（{{ workflow.waybills.length }}）</el-button>
      </div>
      <details>
        <summary>{{ tr('查看全部履约步骤') }}</summary>
        <ol><li v-for="step in workflow.steps" :key="step.code">
          <span>{{ tr(step.title) }}</span>
          <el-button v-if="canProcess(step)"
            link type="primary" :disabled="saving" @click="openStep(step)">{{ tr(step.title) }}</el-button>
          <small v-else>{{ tr(step.completed ? '已完成' : '待办理') }}</small>
        </li></ol>
      </details>
      <el-dialog v-model="receiptOpen" :title="tr('收款水单')" append-to-body width="min(640px, 94vw)"
        :close-on-click-modal="false" :show-close="!uploading" :close-on-press-escape="!uploading">
        <BusinessAttachmentUpload v-if="canUpload" :endpoint="endpoint + '/receipts'" @busy="uploading = $event" @saved="refresh" />
        <ul v-if="workflow.receipts.length"><li v-for="receipt in workflow.receipts" :key="receipt.id">
          <span>{{ receipt.fileName }}</span><el-button link type="primary" @click="download(receipt)">{{ tr('下载') }}</el-button>
        </li></ul>
        <p v-else>{{ tr('暂无可查看的水单') }}</p>
        <template #footer><el-button :disabled="uploading" @click="receiptOpen = false">{{ tr('返回') }}</el-button></template>
      </el-dialog>
      <el-dialog v-model="waybillOpen" :title="tr('快递单号')" append-to-body width="min(640px, 94vw)" :close-on-click-modal="false">
        <el-form v-if="canWrite" label-position="top" @submit.prevent="saveWaybill">
          <el-form-item :label="tr('快递公司')"><el-input v-model="carrier" maxlength="100" /></el-form-item>
          <el-form-item :label="tr('快递单号')"><el-input v-model="trackingNo" maxlength="100" /></el-form-item>
          <el-button type="primary" native-type="submit" :loading="saving" :disabled="!carrier.trim() || !trackingNo.trim()">{{ tr('添加快递单号') }}</el-button>
        </el-form>
        <ul v-if="workflow.waybills.length"><li v-for="waybill in workflow.waybills" :key="JSON.stringify([waybill.carrier, waybill.trackingNo])">
          <span>{{ waybill.carrier }}</span><strong>{{ waybill.trackingNo }}</strong>
        </li></ul>
        <template #footer><el-button :disabled="saving" @click="waybillOpen = false">{{ tr('返回') }}</el-button></template>
      </el-dialog>
    </template>
  </section>
</template>

<style scoped>
.domestic-fulfillment { margin: 16px 0; padding: 16px; border: 1px solid var(--el-border-color); border-radius: 10px; }
header, li { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 8px; }
h3 { margin: 0; font-size: 16px; }
header .el-progress { width: min(220px, 100%); }
.support-actions { display: flex; gap: 8px; flex-wrap: wrap; margin: 12px 0; }
.support-actions .el-button { margin: 0; }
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
