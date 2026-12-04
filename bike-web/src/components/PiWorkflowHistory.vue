<script setup lang="ts">
import { computed } from 'vue'
import { tr } from '../i18n/language'
import type { PiWorkflow, PiWorkflowDetails } from '../pi-api'

const props = defineProps<{ workflow: PiWorkflow; currencyCode: string; expanded: boolean }>()
const labels = {
  contractNo: '销售合同号', contractReady: 'PI、销售合同及付款信息已确认',
  paymentTableReady: '收付款表已建立', productionTableReady: '生产表已建立',
  purchaseContractParty: '购销合同方', purchaseContractNo: '购销合同号',
  productionStatus: '生产进度', expectedCompletionDate: '预计完成日期', materialStatus: '材料情况',
  forwarderResponsibility: '由谁联系货代', forwarderName: '货代名称', forwarderAddress: '货代仓库地址',
  forwarderContact: '收货人及联系方式', quotedAmount: '报价金额', quoteCurrency: '报价币种',
  domesticCarrier: '送仓承运商', domesticTrackingNo: '送仓运单号', domesticPrice: '运费',
  warehouseArrivalDate: '实际到仓日期', internationalTrackingNo: '货代发货号',
  internationalPrice: '实际运输费用', internationalCurrency: '费用币种',
  receivedDate: '实际日期', arrivalProof: '凭证',
} satisfies Record<keyof PiWorkflowDetails, string>

function savedFields(details: PiWorkflowDetails | null | undefined, note?: string | null, stepCode?: string) {
  const fields: { label: string; value: string }[] = []
  for (const key of Object.keys(labels) as (keyof PiWorkflowDetails)[]) {
    const value = details?.[key]
    if (value == null || value === '') continue
    let label = labels[key]
    let display = String(value)
    if (typeof value === 'boolean') display = tr(value ? '是' : '否')
    if (key === 'domesticPrice' && props.currencyCode) display += ' ' + props.currencyCode
    if (key === 'purchaseContractParty' && value === 'YINSANHUAN') display = tr('银三环')
    if (key === 'forwarderResponsibility' && value === 'CUSTOMER') display = tr('客户联系')
    if (key === 'forwarderResponsibility' && value === 'SELLER') display = tr('我方联系')
    if (key === 'receivedDate') label = stepCode === 'CUSTOMER_RECEIVED' ? '全部货物签收日期' : '实际发送 / 回收日期'
    fields.push({ label, value: display })
  }
  if (note) fields.push({ label: '补充说明', value: note })
  return fields
}

const entries = computed(() => {
  const steps = props.workflow.steps.map(step => ({
    id: step.code, name: step.name, time: step.completedAt, status: step.status,
    fields: savedFields(step.details, step.note, step.code),
  })).filter(step => step.status === 'COMPLETED' || step.fields.length)
  const updates = props.workflow.updates.map(update => ({
    id: 'update-' + update.id, name: '生产跟进记录', time: update.createdAt,
    fields: savedFields(update.details, update.note, update.stepCode),
  }))
  return [...steps, ...updates]
})
</script>

<template>
  <details v-if="entries.length" class="workflow-history" :open="expanded">
    <summary>{{ tr('已填写的办理信息') }}</summary>
    <div v-for="entry in entries" :key="entry.id" class="history-entry">
      <strong>{{ tr(entry.name) }}</strong>
      <time v-if="entry.time">{{ entry.time.replace('T', ' ').slice(0, 19) }}</time>
      <dl v-if="entry.fields.length">
        <div v-for="field in entry.fields" :key="field.label">
          <dt>{{ tr(field.label) }}</dt><dd>{{ field.value }}</dd>
        </div>
      </dl>
    </div>
  </details>
</template>

<style scoped>
.workflow-history { margin: 16px 0; }
summary { cursor: pointer; font-weight: 600; padding: 8px 0; }
.history-entry { padding: 10px 0; border-top: 1px solid var(--el-border-color-lighter); }
time, dt { color: var(--el-text-color-regular); font-size: 13px; }
time { display: inline-block; margin-inline-start: 12px; }
dl { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 220px), 1fr)); gap: 8px 16px; margin: 8px 0 0; }
dd { margin: 2px 0 0; white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
