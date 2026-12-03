<script setup lang="ts">
import { reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import api from '../api'
import { tr } from '../i18n/language'
import { piApi, type PiView } from '../pi-api'
import { createUuid } from '../utils/uuid'

const props = defineProps<{ pi: PiView }>()
const emit = defineEmits<{ close: []; saved: [updated: PiView, requestId: string] }>()
const paymentMethods = { BANK_TRANSFER: '银行转账', CASH: '现金', OTHER: '其他' }
const payment = reactive({
  requestId: createUuid(), currencyCode: props.pi.currencyCode, amount: '', receivedAt: '',
  paymentMethod: '', paymentMethodNote: '', remark: '',
})
const saving = ref(false)
const paymentError = ref('')

async function savePayment() {
  if (saving.value) return
  if (!payment.paymentMethod || (payment.paymentMethod === 'OTHER' && !payment.paymentMethodNote.trim())) {
    paymentError.value = '请选择收款方式，其他方式须填写说明'
    return
  }
  const amount = payment.amount.trim()
  if (!/^\d{1,16}(?:\.\d{1,2})?$/.test(amount) || !/[1-9]/.test(amount)) {
    paymentError.value = '请输入大于 0 且最多两位小数的到账金额'
    return
  }
  saving.value = true
  paymentError.value = ''
  try {
    const updated = await piApi.payment(props.pi.id, {
      ...payment, amount, receivedAt: payment.receivedAt || null,
      paymentMethodNote: payment.paymentMethod === 'OTHER' ? payment.paymentMethodNote.trim() : '',
    })
    ElMessage.success(tr('到账记录已保存'))
    emit('saved', updated, payment.requestId)
  } catch (error) {
    paymentError.value = (api.isAxiosError(error) && error.response?.data?.message) || '收款登记失败，保留当前表单可安全重试'
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <el-dialog :model-value="true" append-to-body :title="tr('登记到账')" width="min(520px, 95vw)"
    :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving" @close="emit('close')">
    <el-form label-position="top" :disabled="saving">
      <el-form-item :label="tr('到账金额')" required>
        <el-input v-model="payment.amount" inputmode="decimal">
          <template #append>{{ payment.currencyCode }}</template>
        </el-input>
      </el-form-item>
      <el-form-item :label="tr('到账时间')">
        <el-date-picker v-model="payment.receivedAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" :placeholder="tr('留空使用当前时间')" />
      </el-form-item>
      <el-form-item :label="tr('收款方式')" required>
        <el-select v-model="payment.paymentMethod">
          <el-option v-for="(label, key) in paymentMethods" :key="key" :value="key" :label="tr(label)" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="payment.paymentMethod === 'OTHER'" :label="tr('其他方式说明')" required>
        <el-input v-model="payment.paymentMethodNote" maxlength="200" />
      </el-form-item>
      <el-form-item :label="tr('到账说明')">
        <el-input v-model="payment.remark" type="textarea" maxlength="500" :placeholder="tr('到账来源、银行流水说明等')" />
      </el-form-item>
    </el-form>
    <el-alert v-if="paymentError" :title="tr(paymentError)" type="error" :closable="false" />
    <template #footer>
      <el-button :disabled="saving" @click="emit('close')">{{ tr('取消') }}</el-button>
      <el-button type="primary" :loading="saving" @click="savePayment">{{ tr('确认到账') }}</el-button>
    </template>
  </el-dialog>
</template>
