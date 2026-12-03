<script setup lang="ts">
import { tr, trInline } from '../i18n/language'
import RecordIdColumn from './table/RecordIdColumn.vue'
import { computed, ref, watch } from 'vue'
import BusinessAttachmentUpload from './BusinessAttachmentUpload.vue'
import api from '../api'
import { piApi, type PiPayment, type PiReceiptAttachment } from '../pi-api'

const props = defineProps<{ modelValue: boolean; piId: number; payment: PiPayment; canUpload: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; saved: [attachment: PiReceiptAttachment] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const rows = ref<PiReceiptAttachment[]>([]), loading = ref(false), uploading = ref(false), downloading = ref('')
const error = ref('')
let version = 0
const busy = computed(() => uploading.value || Boolean(downloading.value))
function message(failure: unknown, fallback: string): string {
  return api.isAxiosError(failure) ? failure.response?.data?.message || fallback : failure instanceof Error ? failure.message : fallback
}
async function load() {
  const current = version, piId = props.piId, paymentId = props.payment.id
  loading.value = true; error.value = ''
  try { const result = await piApi.receiptAttachments(piId, paymentId); if (current === version) rows.value = result }
  catch (failure) { if (current === version) error.value = message(failure, '凭证列表加载失败，请重试') }
  finally { if (current === version) loading.value = false }
}
function saved(row: PiReceiptAttachment) {
  if (!rows.value.some(item => item.id === row.id)) rows.value.push(row)
  emit('saved', row)
}
async function download(row: PiReceiptAttachment) {
  if (busy.value) return
  const current = version, piId = props.piId, paymentId = props.payment.id
  downloading.value = row.id; error.value = ''
  try {
    const blob = await piApi.downloadReceipt(piId, paymentId, row.id)
    if (current !== version) return
    const url = URL.createObjectURL(blob), link = document.createElement('a')
    link.href = url; link.download = row.fileName; document.body.appendChild(link); link.click(); link.remove()
    window.setTimeout(() => URL.revokeObjectURL(url), 1000)
  } catch (failure) {
    if (current !== version) return
    if (api.isAxiosError(failure) && failure.response?.data instanceof Blob) {
      try { const data = JSON.parse(await failure.response.data.text()); if (current === version) error.value = data.message || '凭证下载失败' }
      catch { if (current === version) error.value = '凭证下载失败' }
    } else error.value = message(failure, '凭证下载失败')
  } finally { if (current === version) downloading.value = '' }
}
watch(() => [props.modelValue, props.piId, props.payment.id] as const, () => {
  version++; rows.value = []; error.value = ''; loading.value = false; uploading.value = false; downloading.value = ''
  if (props.modelValue) void load()
}, { immediate: true })
</script>

<template>
  <el-dialog v-model="visible" append-to-body :title='tr("收款凭证")' width="min(800px, 95vw)" :close-on-click-modal="false" :close-on-press-escape="!busy" :show-close="!busy">
    <p>{{ trInline("到账时间：") }}{{ payment.receivedAt }} {{ trInline("· 金额：") }}{{ payment.currencyCode }} {{ payment.amount }}</p>
    <p v-if="payment.voucherObjectKey" class="receipt-hint">{{ tr("这笔收款保留了早期凭证引用，请核对并补传原文件。可下载凭证以本列表为准。") }}</p>
    <BusinessAttachmentUpload v-if="modelValue && canUpload && payment.status === 'CONFIRMED'" :disabled="loading" :key="`${piId}/${payment.id}`" :endpoint="`/api/pis/${piId}/payments/${payment.id}/attachments`" @saved="saved" @busy="uploading = $event" />
    <el-alert v-if="error" :title="tr(error)" type="error" :closable="false" show-icon />
    <el-table v-loading="loading" :data="rows" :empty-text='tr("这笔到账尚无已上传凭证")'>
      <RecordIdColumn />
      <el-table-column prop="fileName" :label='tr("凭证文件")' min-width="210" />
      <el-table-column :label='tr("大小")' width="100"><template #default="scope">{{ Math.max(1, Math.ceil(scope.row.fileSize / 1024)) }} KB</template></el-table-column>
      <el-table-column prop="createdAt" :label='tr("上传时间")' min-width="180" />
      <el-table-column :label='tr("操作")' width="90"><template #default="scope"><el-button link type="primary" :loading="downloading === scope.row.id" :disabled="busy && downloading !== scope.row.id" @click="download(scope.row)">{{ tr("下载") }}</el-button></template></el-table-column>
    </el-table>
    <template #footer><el-button :disabled="busy || loading" @click="load">{{ tr("刷新列表") }}</el-button><el-button :disabled="busy" @click="visible = false">{{ tr("关闭") }}</el-button></template>
  </el-dialog>
</template>

<style scoped>
.receipt-hint{color:#65758a;font-size:13px;line-height:1.7}.receipt-upload{padding:16px;background:#f6f9fc;margin:16px 0}.receipt-upload label{display:block;font-size:13px}.receipt-upload input{display:block;margin:12px 0;max-width:100%}.receipt-upload p{font-size:13px;overflow-wrap:anywhere}.el-alert{margin:12px 0}
</style>
