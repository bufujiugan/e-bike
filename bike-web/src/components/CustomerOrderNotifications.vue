<script setup lang="ts">
import { tr } from '../i18n/language'
import { onMounted, onUnmounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import api from '../api'
const props = defineProps<{ canProcessLocks: boolean; openLock: (lockNo: string) => Promise<boolean | undefined> }>()
const emit = defineEmits<{ order: [orderNo: string] }>()
type NoticeDetails = { id: number; customerName: string; modelName: string; createdAt: string }
type OrderNotice = NoticeDetails & { orderNo: string; orderQty: number; plannedShipDate: string | null; remark: string | null }
type LockLine = { id: number; modelName: string; skuCode?: string; remainingQty: number }
type LockNotice = NoticeDetails & { lockNo: string; remainingQty: number; expireTime: string; batchNo?: string; lines?: LockLine[] }
type Notice = (OrderNotice & { kind: 'order' }) | (LockNotice & { kind: 'lock' })

const notices = ref<Notice[]>([])
const visible = ref(false)
const error = ref('')
const savingKey = ref('')
const shown = new Set<string>()
const read = new Set<string>()
const endpoint = '/api/customer-order-notifications'
let timer: ReturnType<typeof setTimeout> | undefined
let disposed = false
let busy = false

function noticeKey(notice: Notice) {
  return `${notice.kind}:${notice.kind === 'lock' && notice.batchNo ? notice.batchNo : notice.id}`
}

async function load() {
  if (busy || disposed) return
  busy = true
  try {
    const [orders, locks] = await Promise.allSettled([
      api.get<{ data: OrderNotice[] }>(endpoint),
      props.canProcessLocks ? api.get<{ data: LockNotice[] }>(`${endpoint}/inventory-locks`) : null,
    ])
    if (disposed) return
    const orderNotices = orders.status === 'fulfilled'
      ? orders.value.data.data.map(order => ({ ...order, kind: 'order' as const }))
      : notices.value.filter(notice => notice.kind === 'order')
    const lockNotices = locks.status === 'fulfilled'
      ? (locks.value?.data.data ?? []).map(lock => ({ ...lock, kind: 'lock' as const }))
      : notices.value.filter(notice => notice.kind === 'lock')
    notices.value = [...orderNotices, ...lockNotices]
      .filter(notice => !read.has(noticeKey(notice)))
      .sort((first, second) => first.createdAt.localeCompare(second.createdAt))
    error.value = orders.status === 'rejected' || locks.status === 'rejected' ? '订单提醒暂不可用，请刷新重试' : ''
    if (notices.value.some(notice => !shown.has(noticeKey(notice)))) {
      notices.value.forEach(notice => shown.add(noticeKey(notice)))
      visible.value = true
    }
  } catch {
    if (!disposed) error.value = '订单提醒暂不可用，请刷新重试'
  } finally {
    busy = false
    if (!disposed) timer = setTimeout(load, 15000)
  }
}

async function acknowledge(notice: Notice, open: boolean) {
  if (savingKey.value) return
  const key = noticeKey(notice)
  savingKey.value = key
  try {
    if (open && notice.kind === 'lock') {
      if (!await props.openLock(notice.lockNo) || disposed) {
        refresh()
        return
      }
      visible.value = false
    }
    const resource = notice.kind === 'lock' ? `inventory-locks/${notice.id}` : notice.id
    await api.post(`${endpoint}/${resource}/read`)
    if (disposed) return
    read.add(key)
    notices.value = notices.value.filter(row => noticeKey(row) !== key)
    if (open || !notices.value.length) visible.value = false
    if (open && notice.kind === 'order') emit('order', notice.orderNo)
  } catch {
    if (!disposed && visible.value) error.value = '未能保存已读状态，请重试'
    else if (!disposed) ElMessage.warning(tr('未能保存已读状态，请重试'))
  } finally {
    savingKey.value = ''
  }
}

function refresh() {
  if (timer) clearTimeout(timer)
  void load()
}
onMounted(load)
onUnmounted(() => { disposed = true; if (timer) clearTimeout(timer) })
</script>
<template>
  <div class="customer-notice-trigger"><el-badge :value="notices.length" :hidden="!notices.length"><el-button @click="visible=true;refresh()">{{ tr("客户新订单") }}</el-button></el-badge></div>
  <el-dialog v-model="visible" :title='tr("客户订单提醒")' width="min(640px,94vw)" :close-on-click-modal="false">
    <el-alert v-if="error" :title="tr(error)" type="warning" :closable="false" />
    <p class="notice-hint">{{ tr(canProcessLocks ? '客户提交的订单和库存锁定可在此办理。' : '以下客户订单等待业务确认。查看后可在订单办理中继续处理。') }}</p>
    <el-empty v-if="!notices.length && !error" :description="tr(canProcessLocks ? '暂无未读客户提醒' : '暂无未读客户订单')" />
    <article v-for="notice in notices" :key="noticeKey(notice)" class="customer-notice">
      <h3>{{ notice.customerName }} <el-tag type="warning">{{ tr(notice.kind === 'lock' ? '待转单' : '待确认') }}</el-tag></h3>
      <p>{{ notice.kind === 'lock' ? (notice.lines && notice.lines.length > 1 ? notice.batchNo : notice.lockNo) : notice.orderNo }}</p>
      <dl>
        <dt>{{ tr('车型 / 数量') }}</dt>
        <dd v-if="notice.kind === 'lock' && notice.lines?.length">
          <div v-for="line in notice.lines" :key="line.id">{{ line.modelName }}<template v-if="line.skuCode"> · {{ line.skuCode }}</template> · {{ line.remainingQty }} {{ tr('台') }}</div>
        </dd>
        <dd v-else>{{ notice.modelName }} · {{ notice.kind === 'lock' ? notice.remainingQty : notice.orderQty }} {{ tr('台') }}</dd>
        <template v-if="notice.kind === 'lock'">
          <dt>{{ tr('锁定到期') }}</dt><dd>{{ notice.expireTime.replace('T', ' ') }}</dd>
        </template>
        <template v-else>
          <dt>{{ tr('期望发货') }}</dt><dd>{{ notice.plannedShipDate || tr('待协商') }}</dd>
          <dt>{{ tr('备注') }}</dt><dd>{{ notice.remark || tr('无') }}</dd>
        </template>
        <dt>{{ tr('提交时间') }}</dt><dd>{{ notice.createdAt.replace('T', ' ') }}</dd>
      </dl>
      <el-button :disabled="!!savingKey" @click="acknowledge(notice, false)">{{ tr('标记已读') }}</el-button>
      <el-button type="primary" :disabled="!!savingKey" @click="acknowledge(notice, true)">{{ tr(notice.kind === 'lock' ? '办理锁定单' : '查看订单') }}</el-button>
    </article>
    <template #footer><el-button @click="refresh">{{ tr("刷新") }}</el-button><el-button @click="visible=false">{{ tr("稍后处理") }}</el-button></template>
  </el-dialog>
</template>
<style scoped>
.customer-notice-trigger{display:flex;justify-content:flex-end;padding:0}.notice-hint{color:#71849c}.customer-notice{padding:18px;border:1px solid #e0eaf4;border-radius:12px;margin:12px 0}.customer-notice h3{margin:0;font-size:16px}.customer-notice p{color:#8191a2;overflow-wrap:anywhere}.customer-notice dl{display:grid;grid-template-columns:105px 1fr;gap:10px;font-size:13px}.customer-notice dt{color:#8292a2}.customer-notice dd{margin:0;overflow-wrap:anywhere}
</style>

