<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import api from '../api'
import { tr } from '../i18n/language'
import { piApi, type PiPayment, type PiView } from '../pi-api'
import PiPaymentRegistration from './PiPaymentRegistration.vue'
import PiReceiptAttachments from './PiReceiptAttachments.vue'

const props = defineProps<{ orderId: number; canUpload: boolean }>()
const linkedPis = ref<PiView[]>([])
const selectedId = ref<number>()
const selectedPi = ref<PiView>()
const payment = ref<PiPayment>()
const registrationOpen = ref(false)
const receiptsOpen = ref(false)
const loading = ref(false)
const error = ref('')
let version = 0

async function loadPayments(piId?: number) {
  const current = ++version
  selectedPi.value = undefined
  selectedId.value = piId
  loading.value = true
  error.value = ''
  try {
    if (!piId) {
      const choices: PiView[] = []
      for (let page = 1; ; page++) {
        const result = await piApi.list({ linkedOrderId: props.orderId, statuses: 'CONFIRMED,RELEASED', page, pageSize: 20 })
        if (current !== version) return
        choices.push(...result.records)
        if (!result.records.length || choices.length >= result.total) break
      }
      linkedPis.value = choices
      if (choices.length !== 1) return
      selectedId.value = choices[0].id
    }
    const detail = await piApi.get(selectedId.value!)
    if (current === version) selectedPi.value = detail
  } catch (cause) {
    if (current === version) error.value = (api.isAxiosError(cause) && cause.response?.data?.message) || '到账记录加载失败'
  } finally {
    if (current === version) loading.value = false
  }
}

function openReceipts(row: PiPayment) {
  payment.value = row
  receiptsOpen.value = true
}

function paymentSaved(updated: PiView, requestId: string) {
  registrationOpen.value = false
  selectedPi.value = updated
  // 系列修订共用到账台账，用本次请求标识和所属 PI 定位尾款，避免把文件挂到定金。
  const saved = updated.payments.find(row => row.piId === updated.id && row.requestId === requestId)
  if (saved) openReceipts(saved)
}

onMounted(() => loadPayments())
onBeforeUnmount(() => { version++ })
</script>

<template>
  <section :aria-label="tr('付款附件')" v-loading="loading">
    <header>
      <h3>{{ tr('付款附件') }}</h3>
      <el-button v-if="canUpload && selectedPi && ['CONFIRMED', 'RELEASED'].includes(selectedPi.status)"
        type="primary" plain @click="registrationOpen = true">{{ tr('追加到账') }}</el-button>
    </header>
    <el-select v-if="linkedPis.length > 1" :model-value="selectedId" :aria-label="tr('选择关联 PI')"
      :placeholder="tr('选择关联 PI')" @change="loadPayments">
      <el-option v-for="pi in linkedPis" :key="pi.id" :label="pi.piNo" :value="pi.id" />
    </el-select>
    <el-alert v-if="error" :title="tr(error)" type="error" :closable="false">
      <el-button link @click="loadPayments(selectedId)">{{ tr('重试') }}</el-button>
    </el-alert>
    <template v-else-if="selectedPi">
      <p>{{ selectedPi.piNo }} · {{ tr('累计到账') }} {{ selectedPi.currencyCode }} {{ selectedPi.paidAmount }}</p>
      <el-table :data="selectedPi.payments" row-key="id" :empty-text="tr('尚无到账记录')">
        <el-table-column :label="tr('到账金额')" min-width="120">
          <template #default="{ row }">{{ row.currencyCode }} {{ row.amount }}</template>
        </el-table-column>
        <el-table-column prop="remark" :label="tr('到账说明')" min-width="120" />
        <el-table-column :label="tr('到账时间')" min-width="160">
          <template #default="{ row }">{{ row.receivedAt?.replace('T', ' ').slice(0, 19) }}</template>
        </el-table-column>
        <el-table-column :label="tr('状态')" width="120">
          <template #default="{ row }">{{ tr(row.status === 'REVERSED' ? '已撤回登记' : '已确认') }}</template>
        </el-table-column>
        <el-table-column :label="tr('收款凭证')" fixed="right" width="115">
          <template #default="{ row }">
            <el-button link type="primary" @click="openReceipts(row)">
              {{ tr(canUpload && row.status === 'CONFIRMED' ? '查看 / 补传' : '查看') }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </template>
    <p v-else-if="!loading && !linkedPis.length">{{ tr('暂无已确认的关联 PI') }}</p>
    <PiPaymentRegistration v-if="registrationOpen && selectedPi && canUpload" :pi="selectedPi"
      @close="registrationOpen = false" @saved="paymentSaved" />
    <PiReceiptAttachments v-if="receiptsOpen && payment" v-model="receiptsOpen"
      :pi-id="payment.piId" :payment="payment" :can-upload="canUpload" />
  </section>
</template>

<style scoped>
header { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-bottom: 12px; }
h3 { margin: 0; font-size: 15px; }
p { color: var(--el-text-color-regular); }
</style>
