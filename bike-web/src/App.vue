<script setup lang="ts">
import RecordIdColumn from './components/table/RecordIdColumn.vue'
import { createUuid } from './utils/uuid'
import { computed, defineAsyncComponent, nextTick, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import axios from './api'
import { ElMessage, ElMessageBox } from 'element-plus'
import PermissionGate from './components/PermissionGate.vue'
import AppIcon from './components/AppIcon.vue'
import AppLayout from './components/layout/AppLayout.vue'
import LanguageMenu from './components/layout/LanguageMenu.vue'
import { componentLocale, tr, trInline } from './i18n/language'
import AccountSettingsDialog from './components/layout/AccountSettingsDialog.vue'
import BusinessModulePage from './views/BusinessModulePage.vue'
import LockSkuPicker from './components/LockSkuPicker.vue'
import type { LockSku } from './customer-status-api'
import { orderStatusLabels, salesTypeOptions, salesTypeNavKey, setSalesIntent, type SalesIntent, type SalesType } from './sales-routing'
import { transportOptions, type TransportArrangement } from './order-transport'
import OrderTransportFields from './components/OrderTransportFields.vue'
import DashboardPage from './views/DashboardPage.vue'
import RecordDetails from './components/RecordDetails.vue'
import PartPhotoEditor from './components/PartPhotoEditor.vue'
import ProductionManager from './components/ProductionManager.vue'
import TraceQuery from './components/TraceQuery.vue'
import { hasAnyPermission, hasPermission, hasRole, isSuperAdmin } from './permissions'
import type { CustomerStatusView } from './customer-status-api'
import { piApi, reservationLabel, type PiLockOption, type ReservationStatus } from './pi-api'
import type { NavGroup, NavItem } from './config/page-presentation'

const SkuInventoryPanel = defineAsyncComponent(() => import('./components/SkuInventoryPanel.vue'))
const BusinessWorkspace = defineAsyncComponent(() => import('./components/BusinessWorkspace.vue'))
const OrderJourney = defineAsyncComponent(() => import('./components/OrderJourney.vue'))
const ProductionFulfillmentGuide = defineAsyncComponent(() => import('./components/ProductionFulfillmentGuide.vue'))
const journeyOrderNo = ref('')
const workflowRefreshKey = ref(0)
const operationGuideVisible = ref(false)
function continueProduction(stage: string, sku: { id: number; skuCode: string; modelId: number }) {
  navigate('workflow')
  const url = new URL(location.href)
  url.searchParams.set('stage', stage); url.searchParams.set('skuId', String(sku.id)); url.searchParams.set('skuCode', sku.skuCode); url.searchParams.set('modelId', String(sku.modelId))
  history.replaceState(null, '', url)
}
function refreshOrderJourney() { workflowRefreshKey.value++; void loadModule(activeView.value) }
const PiWorkspace = defineAsyncComponent(() => import('./components/PiWorkspace.vue'))
const CompletedOrdersPage = defineAsyncComponent(() => import('./views/CompletedOrdersPage.vue'))
const EuropeSalesWorkspace = defineAsyncComponent(() => import('./components/EuropeSalesWorkspace.vue'))
const AfterSalesWorkspace = defineAsyncComponent(() => import('./components/AfterSalesWorkspace.vue'))
const CustomerScopeEditor = defineAsyncComponent(() => import('./components/CustomerScopeEditor.vue'))
const CustomerScopeManager = defineAsyncComponent(() => import('./components/CustomerScopeManager.vue'))
const FileReviewManager = defineAsyncComponent(() => import('./components/FileReviewManager.vue'))
const CustomerProfiles = defineAsyncComponent(() => import('./components/CustomerProfiles.vue'))
const FreightForwardersPage = defineAsyncComponent(() => import('./views/FreightForwardersPage.vue'))
const customerProfiles = ref<InstanceType<typeof CustomerProfiles> | null>(null)
const PartPricingWorkspace = defineAsyncComponent(() => import('./components/PartPricingWorkspace.vue'))
const CustomerWorkspace = defineAsyncComponent(() => import('./components/CustomerWorkspace.vue'))
const CustomerAccountCreate = defineAsyncComponent(() => import('./components/CustomerAccountCreate.vue'))
const UserPasswordDialog = defineAsyncComponent(() => import('./components/UserPasswordDialog.vue'))
const CustomerOrderNotifications = defineAsyncComponent(() => import('./components/CustomerOrderNotifications.vue'))
const DispatchNotifications = defineAsyncComponent(() => import('./components/DispatchNotifications.vue'))
const dispatchPiId = ref<number | null>(null)


function flattenNavItems(items: NavItem[]): NavItem[] {
  return items.flatMap(item => [item, ...flattenNavItems(item.children ?? [])])
}

const username = ref('admin')
const password = ref('')
const loading = ref(false)
const loggedIn = ref(Boolean(localStorage.getItem('bike_access_token')))
type AuthContext = { username: string; userType: string; agentId: number | null; roles: string[]; permissions: string[]; workstations: string[]; mustChangePassword: boolean }
const authContext = ref<AuthContext | null>(null)
const isAgentAccount = computed(() => hasRole(authContext.value, 'WEB_AGENT'))
const isCustomerAccount = computed(() => authContext.value?.userType === 'CUSTOMER')
const canReceiveCustomerOrders = computed(() => !!authContext.value && !authContext.value.mustChangePassword && !isCustomerAccount.value && !isAgentAccount.value && !hasRole(authContext.value, 'PDA_OPERATOR') && hasPermission(authContext.value, 'ORDER_READ') && hasPermission(authContext.value, 'ORDER_WRITE'))
const canReceiveDispatchNotifications = computed(() => !!authContext.value && !authContext.value.mustChangePassword && !isCustomerAccount.value && !isAgentAccount.value && !hasRole(authContext.value, 'PDA_OPERATOR') && hasAnyPermission(authContext.value, ['ORDER_READ', 'PI_READ']))
const passwordChangeVisible = ref(false)
const accountSettingsVisible = ref(false)
const currentPassword = ref('')
const newPassword = ref('')
const confirmPassword = ref('')
const passwordChanging = ref(false)
const activeView = ref('workflow')
const dataLoading = ref(false)
const dataError = ref('')
const importInput = ref<HTMLInputElement | null>(null)
const importTarget = ref('')
const importDetails = ref<{ totalRows: number; successRows: number; failureRows: number; failures: {rowNumber: number; reason: string}[] } | null>(null)
const importDetailsVisible = ref(false)
const lastLoadedAt = ref('尚未加载')
const importableModules = new Set(['parts', 'customers', 'agents', 'orders'])

type ModulePage = { subtitle: string; stats: { label: string; value: string; tone: string }[]; columns: string[]; rows: string[][]; action: string; total?: number }
const modulePageData = ref<Record<string, ModulePage>>({})

const navGroups: NavGroup[] = [
  { label: '工作台', items: [
    { key: 'workflow', label: '我的工作台', shortLabel: '工作台', path: '/workflow', icon: 'home' },
    { key: 'dashboard', label: '运营概览', shortLabel: '总览', path: '/dashboard' },
    { key: 'customer-orders', label: '我的订单', shortLabel: '订单', path: '/customer/orders', icon: 'orders' },
    { key: 'customer-inventory', label: '当前库存', shortLabel: '库存', path: '/customer/inventory', icon: 'inventory' },
    { key: 'customer-part-prices', label: '可购零件', shortLabel: '零件', path: '/customer/part-prices', icon: 'parts' },
  ] },
  {
    label: '生产作业',
    items: [
      { key: 'production-tasks', label: '生产单', shortLabel: '生产单', path: '/production/tasks', icon: 'tasks' },
      { key: 'production-skus', label: '商品与标签资料', shortLabel: '商品', path: '/production/skus', icon: 'inventory' },
      {
        key: 'production', label: '生产总览与辅助工具', shortLabel: '总览', path: '/production', icon: 'production',
        children: [
          { key: 'production-templates', label: '标签模板', shortLabel: '模板', path: '/production/templates', icon: 'tag' },
          { key: 'production-issues', label: '异常隔离', shortLabel: '异常', path: '/production/issues', icon: 'warning' },
          { key: 'production-quarantine', label: '旧件复检', shortLabel: '复检', path: '/production/quarantine', icon: 'inspect' },
          { key: 'production-prints', label: '打印队列', shortLabel: '打印', path: '/production/prints', icon: 'printer' },
          { key: 'production-scan-failures', label: '失败扫码', shortLabel: '失败', path: '/production/scan-failures', icon: 'trace' },
        ],
      },
      { key: 'assembly', label: '组装进度', shortLabel: '组装', path: '/assembly' },
    ],
  },
  {
    label: '仓储管理',
    items: [
      {
        key: 'inventory-menu', label: '库存管理', shortLabel: '库存', icon: 'inventory',
        children: [
          { key: 'inventory', label: '库存总览', shortLabel: '总览', path: '/inventory', icon: 'inventory' },
          { key: 'sku-inventory', label: 'SKU 库存锁定', shortLabel: 'SKU', path: '/sku-inventory', icon: 'lock' },
          { key: 'production-inventory', label: '生产物料库存', shortLabel: '物料', path: '/production/inventory', icon: 'inventory' },
          { key: 'stock-in', label: '入库记录', shortLabel: '入库', path: '/stock-in', icon: 'stock-in' },
          { key: 'stock-out', label: '出库记录', shortLabel: '出库', path: '/stock-out', icon: 'stock-out' },
          { key: 'stock', label: '出入库记录', shortLabel: '出入', path: '/stock', icon: 'stock' },
        ],
      },
    ],
  },
  {
    label: '销售与交付',
    items: [
      { key: 'orders', label: '销售订单', shortLabel: '订单', path: '/orders' },
      { key: 'pis', label: 'PI 与履约', shortLabel: 'PI', path: '/pis' },
      { key: 'freight-forwarders', label: '货代信息管理', shortLabel: '货代', path: '/freight-forwarders', icon: 'orders' },
      { key: 'completed-orders', label: '已完成订单', shortLabel: '已完成', path: '/completed-orders', icon: 'check' },
      { key: 'europe-orders', label: '欧洲销售与交付', shortLabel: '欧洲', path: '/europe-orders', icon: 'orders' },
      { key: 'customers', label: '订单客户档案', shortLabel: '档案', path: '/master/customers' },
      { key: 'agents', label: '客户管理', shortLabel: '客户', path: '/master/agents' },
      { key: 'inventory-locks', label: '客户锁定记录', shortLabel: '锁库', path: '/inventory-locks' },
    ],
  },
  {
    label: '售后与追溯',
    items: [
      { key: 'after-sales', label: '售后案例', shortLabel: '售后', path: '/after-sales' },
      { key: 'rework', label: '返工换件', shortLabel: '返工', path: '/rework' },
      { key: 'trace', label: '全链路追溯', shortLabel: '追溯', path: '/trace' },
      { key: 'vehicles', label: '整车档案', shortLabel: '整车', path: '/vehicles' },
    ],
  },
  {
    label: '资料与设置',
    items: [
      { key: 'part-pricing', label: '零件管理', shortLabel: '零件管理', path: '/part-pricing', icon: 'parts' },
      { key: 'parts', label: '零部件管理', shortLabel: '部件', path: '/parts' },
      { key: 'suppliers', label: '供应商管理', shortLabel: '供应', path: '/master/suppliers' },
      { key: 'models', label: '车型管理', shortLabel: '车型', path: '/master/models' },
      { key: 'warehouses', label: '仓库与库位', shortLabel: '仓库', path: '/master/warehouses' },
      { key: 'locations', label: '库位管理', shortLabel: '库位', path: '/master/locations' },
      { key: 'users', label: '用户管理', shortLabel: '用户', path: '/system/users' },
      { key: 'customer-scopes', label: '客户授权', shortLabel: '授权', path: '/system/customer-scopes' },
      { key: 'file-reviews', label: '上传失败核对', shortLabel: '核对', path: '/system/file-reviews' },
      { key: 'roles', label: '角色权限', shortLabel: '角色', path: '/system/roles' },
      { key: 'workstations', label: '工位配置', shortLabel: '工位', path: '/system/workstations' },
      { key: 'config', label: '系统配置', shortLabel: '配置', path: '/system/config' },
      { key: 'operation-logs', label: '操作日志', shortLabel: '日志', path: '/operation-logs' },
    ],
  },
  {
    label: '客户业务工作台',
    items: [
      { key: 'agent-dashboard', label: '客户概览', shortLabel: '概览', path: '/agent/dashboard' },
      { key: 'agent-inventory', label: '客户库存', shortLabel: '库存', path: '/agent/inventory' },
      { key: 'agent-locks', label: '客户锁库', shortLabel: '锁库', path: '/agent/locks' },
      { key: 'purchase-intents', label: '采购意向', shortLabel: '意向', path: '/agent/purchase-intents' },
    ],
  },
]

const navPermissionMap: Record<string, string[]> = {
  workflow: ['PRODUCTION_MANAGE', 'ASSEMBLY_OPERATE', 'REWORK_OPERATE', 'VEHICLE_READ', 'STOCK_IN_OPERATE', 'STOCK_OUT_OPERATE', 'INVENTORY_READ', 'AGENT_INVENTORY_READ', 'AGENT_LOCK_WRITE', 'ORDER_READ', 'PI_READ'],
  'file-reviews': ['FILE_REVIEW_MANAGE'],
  'customer-scopes': ['CUSTOMER_SCOPE_MANAGE'],
  pis: ['PI_READ'],
  'freight-forwarders': ['PI_WRITE'],
  'completed-orders': ['ORDER_READ'],
  'europe-orders': ['PI_READ'],
  'sku-inventory': ['INVENTORY_READ', 'AGENT_INVENTORY_READ'],
  'after-sales': ['AFTER_SALES_READ'],
  production: ['ASSEMBLY_OPERATE', 'REWORK_OPERATE', 'VEHICLE_READ', 'PRODUCTION_MANAGE'],
  'production-tasks': ['ASSEMBLY_OPERATE', 'REWORK_OPERATE', 'VEHICLE_READ', 'PRODUCTION_MANAGE', 'STOCK_IN_OPERATE', 'STOCK_OUT_OPERATE'],
  'production-skus': ['ASSEMBLY_OPERATE', 'REWORK_OPERATE', 'VEHICLE_READ', 'PRODUCTION_MANAGE'],
  'production-templates': ['ASSEMBLY_OPERATE', 'REWORK_OPERATE', 'VEHICLE_READ', 'PRODUCTION_MANAGE'],
  'production-issues': ['ASSEMBLY_OPERATE', 'REWORK_OPERATE', 'VEHICLE_READ', 'PRODUCTION_MANAGE'],
  'production-quarantine': ['ASSEMBLY_OPERATE', 'REWORK_OPERATE', 'VEHICLE_READ', 'PRODUCTION_MANAGE'],
  'production-prints': ['ASSEMBLY_OPERATE', 'REWORK_OPERATE', 'VEHICLE_READ', 'PRODUCTION_MANAGE'],
  'production-scan-failures': ['ASSEMBLY_OPERATE', 'REWORK_OPERATE', 'VEHICLE_READ', 'PRODUCTION_MANAGE'],
  'production-inventory': ['ASSEMBLY_OPERATE', 'REWORK_OPERATE', 'VEHICLE_READ', 'PRODUCTION_MANAGE'],
  dashboard: ['DASHBOARD_READ'], assembly: ['ASSEMBLY_OPERATE'], vehicles: ['VEHICLE_READ'], inventory: ['INVENTORY_READ'],
  'stock-in': ['STOCK_READ'], 'stock-out': ['STOCK_READ'], stock: ['STOCK_READ'], orders: ['ORDER_READ'],
  agents: ['MASTER_READ'], 'inventory-locks': ['AGENT_INVENTORY_READ', 'AGENT_LOCK_WRITE'], rework: ['REWORK_OPERATE'], trace: ['TRACE_READ'],
  'customer-orders': ['ORDER_READ'], 'customer-inventory': ['AGENT_INVENTORY_READ'],
  'part-pricing': ['PART_PRICING_MANAGE'],
  parts: ['PART_READ'], customers: ['MASTER_READ', 'CUSTOMER_PROFILE_WRITE'], suppliers: ['MASTER_READ'], models: ['MASTER_READ'], warehouses: ['MASTER_READ'], locations: ['MASTER_READ'],
  users: ['USER_READ'], roles: ['ROLE_READ'], workstations: ['WORKSTATION_READ'], config: ['SYSTEM_CONFIG_WRITE'],
  logs: ['DATA_EXPORT'], 'operation-logs': ['DATA_EXPORT'], customs: ['DATA_EXPORT'], 'agent-dashboard': ['AGENT_INVENTORY_READ'],
  'agent-inventory': ['AGENT_INVENTORY_READ'], 'agent-locks': ['AGENT_INVENTORY_READ', 'AGENT_LOCK_WRITE'], 'purchase-intents': ['AGENT_INVENTORY_READ', 'PURCHASE_INTENT_WRITE'],
}
const customerStatusViews = new Set<string>(['customer-orders', 'customer-inventory', 'customer-part-prices'])
const customerStatusView = computed(() => customerStatusViews.has(activeView.value) ? activeView.value as CustomerStatusView : null)
const customerWorkbenchViews = new Set(['workflow', ...customerStatusViews])
const agentOnlyViews = new Set(['agent-dashboard', 'agent-inventory', 'agent-locks', 'purchase-intents'])
const pdaJobWorkstations: Record<string, string> = {
  PDA_RECEIVING: 'STOCK_IN',
  PDA_PICKING: 'STOCK_OUT',
  PDA_INVENTORY_VIEWER: 'STOCK_LOOKUP',
}
const pdaRoleCodes = new Set(['PDA_OPERATOR', 'PDA_STOCKTAKE', 'PDA_RELOCATION', ...Object.keys(pdaJobWorkstations)])
const webRoleCodes = new Set([
  'SUPER_ADMIN', 'WEB_OPERATOR', 'CUSTOMER_ALL',
  'BUSINESS_MANAGER', 'BUSINESS_STAFF', 'MANAGEMENT_VIEWER', 'WAREHOUSE_SUPERVISOR', 'DOCUMENT_CLERK', 'FINANCE_VIEWER',
  'AFTER_SALES_STAFF', 'AFTER_SALES_TECH', 'AFTER_SALES_WAREHOUSE', 'AFTER_SALES_SALES',
])
const isPdaJobAccount = computed(() => authContext.value?.userType === 'PDA_OPERATOR' &&
  authContext.value.roles.some(role => role in pdaJobWorkstations) && !isSuperAdmin(authContext.value))
function filterVisibleNavItems(items: NavItem[], context: AuthContext): NavItem[] {
  const permissions = new Set(context.permissions)
  const isAgent = hasRole(context, 'WEB_AGENT')
  return items.flatMap(item => {
    const children = filterVisibleNavItems(item.children ?? [], context)
    const excluded = (['customer-scopes', 'file-reviews', 'europe-orders', 'freight-forwarders'].includes(item.key) && hasRole(context, 'PDA_OPERATOR'))
      || (item.key === 'part-pricing' && hasRole(context, 'PDA_OPERATOR'))
      || (!isAgent && customerStatusViews.has(item.key))
      || (!isAgent && agentOnlyViews.has(item.key))
    const allowed = !excluded && (item.key === 'customer-part-prices' || (navPermissionMap[item.key] ?? []).some(permission => permissions.has(permission)))
    return allowed || children.length ? [{ ...item, children: children.length ? children : undefined }] : []
  })
}
const visibleNavGroups = computed(() => {
  const context = authContext.value
  if (!context || isPdaJobAccount.value) return []
  const isCustomer = isCustomerAccount.value
  const isAdmin = isSuperAdmin(context)
  return navGroups.map(group => {
    let items: NavItem[]
    if (isCustomer) {
      items = group.items.filter(item => customerStatusViews.has(item.key))
    } else if (isAgentAccount.value) {
      items = filterVisibleNavItems(group.items.filter(item => customerWorkbenchViews.has(item.key)), context)
    } else if (isAdmin) {
      items = group.items.filter(item => !customerStatusViews.has(item.key))
    } else {
      items = filterVisibleNavItems(group.items, context)
    }
    return { ...group, items }
  }).filter(group => group.items.length > 0)
})
const allNavItems = navGroups.flatMap(group => flattenNavItems(group.items))
const visibleNavItems = computed(() => visibleNavGroups.value.flatMap(group => flattenNavItems(group.items)))
const customerWorkbenchLinks = computed(() => isAgentAccount.value
  ? visibleNavItems.value.filter(item => customerStatusViews.has(item.key))
  : undefined)
const expandedNavGroups = ref(new Set(navGroups.map(group => group.label)))
function isNavGroupExpanded(label: string) {
  return expandedNavGroups.value.has(label)
}
function toggleNavGroup(label: string) {
  const next = new Set(expandedNavGroups.value)
  if (next.has(label)) next.delete(label)
  else next.add(label)
  expandedNavGroups.value = next
}
const userRoleLabel = computed(() => isCustomerAccount.value ? '客户' : hasRole(authContext.value, 'WEB_AGENT') ? '客户业务账号' : hasRole(authContext.value, 'PDA_OPERATOR') ? 'PDA操作员' : isSuperAdmin(authContext.value) ? '超级管理员' : 'Web业务员')
const canCreateProductionTask = computed(() => !isAgentAccount.value && hasPermission(authContext.value, 'ASSEMBLY_OPERATE') &&
  (isSuperAdmin(authContext.value) || authContext.value?.workstations.some(type => ['ASSEMBLY', 'FRAME', 'MOTOR', 'BATTERY', 'DISPLAY'].includes(type))))

const routeKeyMap = new Map(allNavItems.map((item) => [item.path ?? `/${item.key}`, item.key]))
const initialPath = window.location.pathname
const initialKey = routeKeyMap.get(initialPath) ?? initialPath.slice(1)
if (allNavItems.some(item => item.key === initialKey)) activeView.value = initialKey

function defaultViewForContext(context: AuthContext) {
  if (context.userType === 'CUSTOMER') return 'customer-orders'
  const visibleKeys = new Set(visibleNavItems.value.map(item => item.key))
  if (hasRole(context, 'WEB_AGENT') && visibleKeys.has('customer-orders')) return 'customer-orders'
  if ((isSuperAdmin(context) || context.userType === 'WEB_ADMIN') && visibleKeys.has('dashboard')) return 'dashboard'
  if (visibleKeys.has('workflow')) return 'workflow'
  return visibleNavItems.value[0]?.key ?? 'workflow'
}

function applyAuthorizedLandingView() {
  const context = authContext.value
  if (!context) return
  if (isPdaJobAccount.value) return
  const requestedKey = routeKeyMap.get(window.location.pathname)
  const nextView = requestedKey && visibleNavItems.value.some(item => item.key === requestedKey)
    ? requestedKey
    : defaultViewForContext(context)
  activeView.value = nextView
  if (requestedKey !== nextView) {
    const item = allNavItems.find(entry => entry.key === nextView)
    window.history.replaceState(null, '', item?.path ?? `/${nextView}`)
  }
}

const activeGroupLabel = computed(() => navGroups.find(group => flattenNavItems(group.items).some(item => item.key === activeView.value))?.label ?? '工作台')
const activeNav = computed(() => allNavItems.find(item => item.key === activeView.value))
const productionViewByNavKey: Record<string, string> = {
  production: 'overview',
  'production-tasks': 'tasks',
  'production-skus': 'skus',
  'production-templates': 'templates',
  'production-issues': 'issues',
  'production-quarantine': 'quarantine',
  'production-prints': 'prints',
  'production-scan-failures': 'scan-failures',
  'production-inventory': 'inventory',
}

const activeModule = computed(() => modulePageData.value[activeView.value] ?? {
  subtitle: '基础数据与权限配置',
  stats: [],
  columns: [],
  rows: [],
  action: '新增记录',
})
const userPasswordTarget = ref<{ id: string; username: string } | null>(null)
function openUserPasswordDialog(row: string[]) {
  const id = row[activeModule.value.columns.indexOf('ID')]
  if (!id || !/^[1-9][0-9]*$/.test(id)) {
    ElMessage.error(tr('用户记录不存在或已被更新'))
    return
  }
  userPasswordTarget.value = { id, username: row[0] }
}

function finishUserPasswordAssignment(requiresSignIn: boolean) {
  if (requiresSignIn) {
    clearSession()
  } else {
    void loadModule('users')
  }
}
function moduleColumnWidth(column: string) {
  if (column.includes('聚合码')) return 230
  if (/时间|日期/.test(column)) return 165
  if (/备注|描述|原因|权限/.test(column)) return 210
  if (/SN|编码|编号|单号/.test(column)) return 175
  return 130
}
const moduleTableWidth = computed(() => activeModule.value.columns.reduce((width, column) => width + moduleColumnWidth(column), 200))
const moduleSearch = ref('')
const orderStatusFilter = ref<string | null>(null)
const transportFilter = ref<TransportArrangement | null>(null)
const newOrderTransport = reactive({ arrangement: null as TransportArrangement | null, remark: '' })
type DomesticSkuOption = { skuId: number; skuCode: string; modelName: string; productName: string; specification: string }
const orderSkuOptions = ref<DomesticSkuOption[]>([])
const orderSkuLines = ref<Array<DomesticSkuOption & { quantity: number | undefined }>>([])
const orderSkuChoice = ref<number>()
const orderSkuRequestId = ref('')
const domesticSkuCreationEnabled = ref(false)
let orderSkuSearch = 0
const orderSkuTotal = computed(() => orderSkuLines.value.reduce((sum, line) => sum + (line.quantity ?? 0), 0))

async function loadOrderSkuOptions(keyword = '') {
  const search = ++orderSkuSearch
  try {
    const response = await axios.get('/api/orders/domestic-skus/options', { ...authConfig(), params: { keyword } })
    if (search === orderSkuSearch) orderSkuOptions.value = response.data.data
  } catch (cause) {
    if (search === orderSkuSearch) ElMessage.error(tr(axios.isAxiosError(cause) ? cause.response?.data?.message ?? 'SKU 加载失败' : 'SKU 加载失败'))
  }
}

function addOrderSku(skuId: number) {
  const option = orderSkuOptions.value.find(sku => sku.skuId === skuId)
  if (option && orderSkuLines.value.length < 100 && !orderSkuLines.value.some(line => line.skuId === skuId)) {
    orderSkuLines.value.push({ ...option, quantity: 1 })
  }
  orderSkuChoice.value = undefined
}
const modulePage = ref(1)
const modulePageSize = ref(20)
const moduleTotal = computed(() => modulePageData.value[activeView.value]?.total ?? 0)
const modulePageCount = computed(() => Math.max(1, Math.ceil(moduleTotal.value / modulePageSize.value)))
const filteredModuleRows = computed(() => activeModule.value.rows)

const metrics = ref<{ label: string; value: string; unit: string; trend: string; tone: string }[]>([])
const statusRows = ref<{ label: string; count: number; color: string }[]>([])
const trendRows = ref<{ date: string; assembled: number; stockIn: number; stockOut: number }[]>([])
const quickActions = [
  { key: 'assembly', label: '开始组装', caption: '进入四码绑定工位', icon: '01' },
  { key: 'stock', label: '办理入库', caption: '扫描整车总二维码', icon: '02' },
  { key: 'inventory', label: '查看库存', caption: '按车型和库位筛选', icon: '03' },
  { key: 'trace', label: '查询追溯', caption: '扫描聚合码查看档案', icon: '04' },
]

const recentOperations = ref<{ time: string; action: string; target: string; operator: string; status: string }[]>([])
const actionDialogVisible = ref(false)
const actionSubmitting = ref(false)
type ActionKind = 'part' | 'master' | 'order' | 'user' | 'role' | 'workstation' | 'config' | 'location' | 'lock' | 'rework' | 'intent'
const actionKind = ref<ActionKind>('master')
const editingId = ref<number | null>(null)
const permissionOptions = ref<Array<{ id: number; permissionCode: string; permissionName: string; permissionType: string }>>([])
const selectedPermissionIds = ref<number[]>([])
const permissionTreeRef = ref<{ setCheckedKeys: (keys: number[], leafOnly: boolean) => void; getCheckedKeys: (leafOnly: boolean) => (string | number)[] } | null>(null)
const permissionTreeData = computed(() => {
  const groupNames: Record<string, string> = {
    ASSEMBLY: '生产与库存', PRODUCTION: '生产与库存', INVENTORY: '生产与库存', STOCK: '生产与库存', VEHICLE: '生产与库存', PDA: '生产与库存',
    ORDER: '订单与履约', PI: '订单与履约', AFTER: '售后服务', CUSTOMER: '基础资料', MASTER: '基础资料',
    USER: '系统管理', ROLE: '系统管理', WORKSTATION: '系统管理', SYSTEM: '系统管理', FILE: '系统管理',
    AGENT: '客户业务', DATA: '数据与导出', TRACE: '数据与导出', DASHBOARD: '数据与导出', PART: '基础资料', REWORK: '生产与库存', PURCHASE: '客户业务',
  }
  const groups = new Map<string, { id: string; label: string; children: { id: number; label: string; permissionCode: string }[] }>()
  for (const item of permissionOptions.value) {
    const label = groupNames[item.permissionCode.split('_')[0]] ?? '其他权限'
    if (!groups.has(label)) groups.set(label, { id: `permission-group-${label}`, label, children: [] })
    groups.get(label)!.children.push({ id: item.id, label: item.permissionName, permissionCode: item.permissionCode })
  }
  return Array.from(groups.values()).sort((a, b) => a.label.localeCompare(b.label, 'zh-CN'))
})
function syncPermissionTree() {
  nextTick(() => permissionTreeRef.value?.setCheckedKeys(selectedPermissionIds.value, true))
}
function handlePermissionTreeCheck() {
  const keys = permissionTreeRef.value?.getCheckedKeys(true) ?? []
  selectedPermissionIds.value = keys.filter((key: string | number) => typeof key === 'number') as number[]
}
watch([selectedPermissionIds, permissionOptions, actionDialogVisible], syncPermissionTree)
const selectedRoleIds = ref<number[]>([])
const agentAccessVisible = ref(false)
const agentAccessSaving = ref(false)
const agentAccessId = ref<number | null>(null)
const agentAccessName = ref('')
const agentAccessModels = ref<number[]>([])
const lockOrderVisible = ref(false)
const lockOrderSubmitting = ref(false)
const linkedOrdersVisible = ref(false)
const linkedOrdersLoading = ref(false)
const linkedLockId = ref(0)
const linkedLockNo = ref('')
const linkedOrdersPage = ref(1)
const linkedOrdersTotal = ref(0)
const linkedOrders = ref<Array<{id:number; orderNo:string; customerName:string; orderQty:number; sourceConvertedQty?:number; shippedQty:number; status:string; reservationExpiresAt:string | null; reservationStatus?:ReservationStatus | null}>>([])
const orderStateNames: Record<string,string> = {DRAFT:'草稿',PENDING:'待确认',CONFIRMED:'待出库',PARTIAL_SHIPPED:'部分出库',SHIPPED:'已全部出库',CANCELLED:'已作废',CLOSED:'已关闭'}
async function loadLinkedOrders() {
  linkedOrdersLoading.value=true
  try {
    const response=await axios.get(`/api/inventory-locks/${linkedLockId.value}/orders`,{...authConfig(),params:{page:linkedOrdersPage.value,pageSize:20}})
    linkedOrders.value=response.data.data.records
    linkedOrdersTotal.value=response.data.data.total
  } catch(error) { ElMessage.error(tr(axios.isAxiosError(error)?error.response?.data?.message??'关联订单加载失败':'关联订单加载失败')) }
  finally {linkedOrdersLoading.value=false}
}
async function openLinkedOrders(row:string[]) {
  try {
    const response=await axios.get(`/api/inventory-locks/by-no/${encodeURIComponent(activeView.value === 'agent-dashboard' ? row[7] : row[0])}`,authConfig())
    linkedLockId.value=response.data.data.id
    linkedLockNo.value=response.data.data.lockNo
    linkedOrdersPage.value=1
    linkedOrders.value=[]
    linkedOrdersTotal.value=0
    linkedOrdersVisible.value=true
    await loadLinkedOrders()
  } catch(error) {ElMessage.error(tr(axios.isAxiosError(error)?error.response?.data?.message??'锁定加载失败':'锁定加载失败'))}
}
function locateLinkedOrder(orderNo: string) {
  linkedOrdersVisible.value = false
  journeyOrderNo.value = orderNo
}
const lockOrderForm = reactive({ lockId: 0, lockNo: '', batchNo: '', quantity: 1, remaining: 1, fixedCustomer: false, customerRequirement: '', modelName: '', skuCode: '', customerId: null as number | null, agentId: null as number | null, plannedShipDate: '', requestId: '', salesType: '' as '' | SalesType, europeTradeType: 'EXPORT' as 'DOMESTIC' | 'EXPORT' })
const boundLockSku = ref<PiLockOption>()
const modelSkuOptions = ref<PiLockOption[]>([])
const chosenModelSkuId = ref<number>()
const modelSkuBusy = ref(false)
const modelSkuError = ref('')
const choosingModelSku = computed(() => !lockOrderForm.skuCode && ['EXPORT', 'EUROPE'].includes(lockOrderForm.salesType))
const chosenModelSku = computed(() => modelSkuOptions.value.find(sku => sku.skuId === chosenModelSkuId.value))
const maxLockTransfer = computed(() => chosenModelSku.value && choosingModelSku.value ? chosenModelSku.value.remainingQty : lockOrderForm.remaining)
const validModelTransfer = computed(() => lockOrderForm.customerId && chosenModelSku.value &&
  Number.isInteger(lockOrderForm.quantity) && lockOrderForm.quantity > 0 && lockOrderForm.quantity <= maxLockTransfer.value)
let modelSkuQuery = 0
async function loadModelSkuOptions() {
  const version = ++modelSkuQuery
  modelSkuOptions.value = []
  chosenModelSkuId.value = undefined
  modelSkuError.value = ''
  modelSkuBusy.value = choosingModelSku.value && lockOrderVisible.value
  if (!modelSkuBusy.value) return
  try {
    const options = await piApi.modelLockSkuOptions(lockOrderForm.lockId)
    if (version !== modelSkuQuery) return
    modelSkuOptions.value = options
    if (options.length === 1) chosenModelSkuId.value = options[0].skuId
  } catch (error) {
    if (version === modelSkuQuery) modelSkuError.value = axios.isAxiosError(error) ? error.response?.data?.message || tr('规格加载失败') : tr('规格加载失败')
  } finally {
    if (version === modelSkuQuery) modelSkuBusy.value = false
  }
}
watch([choosingModelSku, lockOrderVisible, () => lockOrderForm.lockId], loadModelSkuOptions)
watch(maxLockTransfer, maximum => { if (lockOrderForm.quantity > maximum) lockOrderForm.quantity = maximum })
const canMergeLockSources = computed(() => domesticSkuCreationEnabled.value && Boolean(lockOrderForm.skuCode))
const hasBatchLockSelection = ref(false)
const canSelectLockSources = computed(() => Boolean(lockOrderForm.skuCode) &&
  (canMergeLockSources.value || lockOrderForm.salesType !== 'DOMESTIC'))
type LockSourceChoice = { id: number; lockNo: string; skuCode: string; expireTime: string; remaining: number }
const lockSourceOptions = ref<LockSourceChoice[]>([])
const selectedLockSources = ref<Array<LockSourceChoice & { quantity: number | undefined }>>([])
const lockSourceChoice = ref<number>()
let lockSourceSearch = 0
const lockSourceTotal = computed(() => selectedLockSources.value.reduce((sum, source) => sum + (source.quantity ?? 0), 0))
const selectedLockSkuCount = computed(() => new Set(selectedLockSources.value.map(source => source.skuCode)).size)
const validLockSources = computed(() => selectedLockSources.value.length > 0 && selectedLockSources.value.every(source =>
  source.quantity != null && Number.isInteger(source.quantity) && source.quantity >= 1 && source.quantity <= source.remaining))

async function loadLockSourceOptions(keyword = '') {
  const search = ++lockSourceSearch
  try {
    const response = await axios.get(`/api/inventory-locks/${lockOrderForm.lockId}/domestic-order-sources`,
      { ...authConfig(), params: { keyword } })
    if (search !== lockSourceSearch || !lockOrderVisible.value) return
    lockSourceOptions.value = response.data.data.map((lock: LockSourceChoice & { lockQty: number; releasedQty: number; convertedQty: number }) => ({
      id: lock.id, lockNo: lock.lockNo, skuCode: lock.skuCode, expireTime: lock.expireTime,
      remaining: lock.lockQty - lock.releasedQty - lock.convertedQty,
    }))
  } catch (cause) {
    if (search === lockSourceSearch && lockOrderVisible.value) ElMessage.error(tr(axios.isAxiosError(cause) ? cause.response?.data?.message ?? '锁定来源加载失败' : '锁定来源加载失败'))
  }
}

function addLockSource(id: number) {
  const source = lockSourceOptions.value.find(option => option.id === id)
  if (source && selectedLockSources.value.length < 100 && !selectedLockSources.value.some(option => option.id === id)) {
    selectedLockSources.value.push({ ...source, quantity: source.remaining })
  }
  lockSourceChoice.value = undefined
}
const canConvertLock = computed(() => Boolean(authContext.value && !authContext.value.roles.includes('WEB_AGENT') &&
  (isSuperAdmin(authContext.value) || (hasPermission(authContext.value,'ORDER_WRITE') && hasPermission(authContext.value,'AGENT_LOCK_WRITE')))))
function canRenewOrderReservation(row: string[]) {
  return canConvertLock.value && Boolean(row[8] && row[8] !== '-') &&
    !['CANCELLED', 'CLOSED', '已作废', '已关闭'].includes(row[6]) &&
    (['TIMED_ACTIVE', 'EXPIRED_REQUIRES_REACQUIRE', '有效', '限时占用中', '已到期', '已到期，需重新占用'].includes(row[9]) ||
      (['FULFILLED', '已履约'].includes(row[9]) && Boolean(row[8] && row[8] !== '-')))
}

// 锁定转单先明确去向：内销在此生成订单；外销、欧洲进入对应菜单从锁定生成 PI，不在此建单。
function continueLockToPi() {
  const salesType = lockOrderForm.salesType
  if (salesType !== 'EXPORT' && salesType !== 'EUROPE') return
  if (!lockOrderForm.customerId) { ElMessage.warning(tr('请选择订单客户')); return }
  if (choosingModelSku.value && !validModelTransfer.value || canSelectLockSources.value && !validLockSources.value) return
  const customer = masterOptions.customers.find((item: { id: number }) => item.id === lockOrderForm.customerId) as { name?: string } | undefined
  const sources = canSelectLockSources.value
    ? selectedLockSources.value.map(({ id, lockNo, quantity }) => ({ lockId: id, lockNo, quantity }))
    : [{ lockId: lockOrderForm.lockId, lockNo: lockOrderForm.lockNo, quantity: lockOrderForm.quantity }]
  setSalesIntent({ kind: 'lock', salesType, sources, modelSku: choosingModelSku.value ? chosenModelSku.value : boundLockSku.value, wholeBatch: hasBatchLockSelection.value, europeTradeType: salesType === 'EUROPE' ? lockOrderForm.europeTradeType : undefined,
    customerId: lockOrderForm.customerId, customerName: customer?.name })
  lockOrderVisible.value = false
  navigate(salesTypeNavKey(salesType))
}
function continueOrderToPi(intent: SalesIntent) {
  setSalesIntent(intent)
  journeyOrderNo.value = ''
  navigate(salesTypeNavKey(intent.salesType))
}
async function submitLockOrder() {
  if (lockOrderForm.salesType !== 'DOMESTIC') { ElMessage.error(tr('请先选择转单去向')); return }
  if (!lockOrderForm.customerId) { ElMessage.error(tr('请选择订单客户')); return }
  const skuOrder = canMergeLockSources.value
  if (skuOrder && !validLockSources.value) {
    ElMessage.error(tr('请选择至少一条锁定，并填写有效数量'))
    return
  }
  lockOrderSubmitting.value = true
  try {
    const endpoint = skuOrder ? '/api/orders/domestic-skus' : `/api/inventory-locks/${lockOrderForm.lockId}/orders`
    const response = await axios.post(endpoint, {
      customerId: lockOrderForm.customerId, requestId: lockOrderForm.requestId,
      plannedShipDate: lockOrderForm.plannedShipDate || null,
      ...(skuOrder ? { agentId: lockOrderForm.agentId, sources: selectedLockSources.value.map(source => ({ lockId: source.id, quantity: source.quantity })) }
        : { quantity: lockOrderForm.quantity, salesType: 'DOMESTIC' }),
    }, authConfig())
    lockOrderVisible.value = false
    ElMessage.success(tr("已创建内销订单 {value0}，库存占用已保留；请在订单办理中生成购销合同后确认订单", { value0: response.data.data.orderNo }))
    workflowRefreshKey.value++
    if (hasPermission(authContext.value, 'ORDER_READ')) journeyOrderNo.value = response.data.data.orderNo
    await loadModule(activeView.value)
  } catch (error) {
    ElMessage.error(tr(axios.isAxiosError(error) ? error.response?.data?.message ?? '转单失败，可重试当前请求' : '转单失败'))
  } finally { lockOrderSubmitting.value = false }
}
async function manageOrderReservation(row: string[], action: 'renew' | 'close') {
  try {
    const response = await axios.get(`/api/orders/by-no/${encodeURIComponent(row[0])}`, authConfig())
    const order = response.data.data
    if (action === 'renew') {
      const fulfilledTimed = order.reservationStatus === 'FULFILLED' && order.reservationHoldMode === 'TIMED'
      if (!['TIMED_ACTIVE', 'EXPIRED_REQUIRES_REACQUIRE'].includes(order.reservationStatus) && !fulfilledTimed) {
        ElMessage.warning(tr("当前占用状态为“{value0}”，无需或不能重新占用", { value0: reservationLabel(order.reservationStatus) }))
        await loadModule(activeView.value)
        return
      }
      const hours = await ElMessageBox.prompt(tr(fulfilledTimed ? '订单已履约，本次续期用于后续受控撤销出库，不会自动撤销。请输入小时数（1–720）' : '输入重新占用的小时数（1–720）；保存时重新检查可用库存'), tr('重新确认库存占用'), { inputValue: '48', inputValidator: (v: string) => Number.isInteger(Number(v)) && Number(v) >= 1 && Number(v) <= 720 ? true : tr('请输入1至720整数') })
      const reason = await ElMessageBox.prompt(tr('请输入重新占用原因'), tr('重新确认库存占用'), { inputValidator: (v: string) => v.trim().length > 0 && v.length <= 500 ? true : tr('请填写500字以内原因') })
      await axios.post(`/api/orders/${order.id}/reservation/renew`, { hours: Number(hours.value), reason: reason.value }, authConfig())
    } else {
      const reason = await ElMessageBox.prompt(tr('关闭未发货数量并释放对应占用，已发货历史保留；关闭后不能撤销已有出库。请输入原因'), tr('关闭剩余数量'), { inputValidator: (v: string) => v.trim().length > 0 && v.length <= 500 ? true : tr('请填写500字以内原因') })
      await axios.post(`/api/orders/${order.id}/close-remainder`, { reason: reason.value }, authConfig())
    }
    ElMessage.success(tr(action === 'renew' ? '库存占用已重新确认' : '剩余数量已关闭'))
    await loadModule(activeView.value)
  } catch (error) {
    if (error === 'cancel' || error === 'close') return
    ElMessage.error(tr(axios.isAxiosError(error) ? error.response?.data?.message ?? '操作失败' : '操作失败'))
  }
}
const agentAccessOptions = ref<Array<{id: number; name: string; code: string; status: string}>>([])

async function editAgentAccess(row: string[]) {
  try {
    const agents = await axios.get('/api/master/agents', { params: { keyword: row[0] }, ...authConfig() })
    const agent = agents.data.data.find((item: {code: string}) => item.code === row[0])
    if (!agent) throw new Error('客户不存在')
    const [models, access] = await Promise.all([
      axios.get('/api/master/models', authConfig()),
      axios.get(`/api/master/agents/${agent.id}/model-access`, authConfig())
    ])
    agentAccessId.value = agent.id
    agentAccessName.value = agent.name
    agentAccessOptions.value = models.data.data
    agentAccessModels.value = access.data.data
    agentAccessVisible.value = true
  } catch (error) {
    ElMessage.error(tr(axios.isAxiosError(error) ? error.response?.data?.message ?? '授权加载失败' : '授权加载失败'))
  }
}
async function saveAgentAccess() {
  agentAccessSaving.value = true
  try {
    await axios.put(`/api/master/agents/${agentAccessId.value}/model-access`, { modelIds: agentAccessModels.value }, authConfig())
    agentAccessVisible.value = false
    ElMessage.success(tr('车型授权已更新'))
  } catch (error) {
    ElMessage.error(tr(axios.isAxiosError(error) ? error.response?.data?.message ?? '授权更新失败' : '授权更新失败'))
  } finally { agentAccessSaving.value = false }
}
const rolesLoaded = ref(false)
const actionLockSku = ref<LockSku | null>(null)
const actionLockVersion = ref(0)
const actionForm = reactive<Record<string, string | number | null>>({ code: '', name: '', contactName: '', contactPhone: '', partSn: '', partType: 'MOTOR', supplierId: null, batchNo: '', qcStatus: 'PASSED', customerId: null, agentId: null, modelId: null, warehouseId: null, orderQty: 1, plannedShipDate: '', remark: '', password: '', displayName: '', userType: 'WEB_OPERATOR', workstationId: null, roleCode: '', roleName: '', workstationCode: '', workstationName: '', workstationType: 'ASSEMBLY', configKey: '', configValue: '', lockQty: 1, expireTime: '', newPartSn: '', reason: '' })
const partPhotoChange = ref<File | 'remove' | null>(null)
const partHasPhoto = ref(false)
const partPhotoError = ref('')
watch(partPhotoChange, () => { partPhotoError.value = '' })

function clearPartPhoto() {
  partPhotoChange.value = null
  partHasPhoto.value = false
  partPhotoError.value = ''
}
const actionTitle = computed(() => {
  const editing = editingId.value !== null
  const titles: Record<string, [string, string]> = {
    part: ['新增零部件', '编辑零部件'], order: ['新建销售订单', '编辑销售订单'],
    user: ['新增用户', '编辑用户'], role: ['新增角色', '编辑角色'],
    workstation: ['新增工位', '编辑工位'], location: ['新增库位', '编辑库位'],
    config: ['更新系统配置', '更新系统配置'], lock: ['创建库存锁定', '创建库存锁定'],
    rework: ['创建返工记录', '创建返工记录'], intent: ['提交采购意向', '提交采购意向'],
  }
  const titlesForAction = titles[actionKind.value]
  if (titlesForAction) return tr(titlesForAction[editing ? 1 : 0])
  return tr(editing ? '编辑{section}' : '新增{section}', { section: tr(activeNav.value?.label ?? '资料') })
})
const editableMasterModules = new Set(['models', 'customers', 'suppliers', 'agents', 'warehouses'])
const canImportActiveModule = computed(() => {
  const context = authContext.value
  return Boolean(importableModules.has(activeView.value) && hasPermission(context, 'DATA_IMPORT') &&
    (isSuperAdmin(context) || (activeView.value === 'parts' && hasPermission(context, 'PART_WRITE')) || (activeView.value === 'orders' && hasPermission(context, 'ORDER_WRITE'))))
})
const writePermissionMap: Record<string, string> = {
  'stock-in': 'STOCK_IN_OPERATE', 'stock-out': 'STOCK_OUT_OPERATE',
  parts: 'PART_WRITE', orders: 'ORDER_WRITE',
  'inventory-locks': 'AGENT_LOCK_WRITE', 'agent-locks': 'AGENT_LOCK_WRITE',
  'purchase-intents': 'PURCHASE_INTENT_WRITE',
}
const canWriteActiveModule = computed(() => {
  const context = authContext.value
  if (!context) return false
  if (isSuperAdmin(context)) return true
  const permission = writePermissionMap[activeView.value]
  return permission !== undefined && hasPermission(context, permission)
})
const canReleaseInventoryLock = computed(() => activeView.value === 'inventory-locks' && isSuperAdmin(authContext.value))
const canShowPrimaryAction = computed(() => {
  if (['vehicles', 'logs', 'operation-logs', 'customs'].includes(activeView.value)) {
    return hasAnyPermission(authContext.value, ['DATA_EXPORT'])
  }
  return canWriteActiveModule.value
})
const rowActionLabel = computed(() => {
  if (activeView.value === 'customers') return '基本资料'
  const editable = ['users', 'roles', 'workstations', 'parts', 'orders', 'locations'].includes(activeView.value) || editableMasterModules.has(activeView.value)
  return editable && canWriteActiveModule.value ? '编辑' : '查看详情'
})
const canOpenCustomerProfiles = computed(() => activeView.value === 'customers' && !isAgentAccount.value && !hasRole(authContext.value, 'PDA_OPERATOR'))

type MasterOption = { id: number; code: string; name: string; contactName?: string | null }
const masterOptions = reactive<{ customers: MasterOption[]; agents: MasterOption[]; models: MasterOption[]; suppliers: MasterOption[]; warehouses: MasterOption[] }>({ customers: [], agents: [], models: [], suppliers: [], warehouses: [] })
const roleOptions = ref<Array<{ id: number; roleCode: string; roleName: string; enabled: boolean }>>([])
const workstationOptions = ref<Array<{ id: number; workstationCode: string; workstationName: string; workstationType: string; enabled: boolean }>>([])
function roleMatchesAccountType(roleCode: string) {
  if (roleCode === 'WEB_CUSTOMER') return false
  if (roleCode === 'WEB_AGENT') return actionForm.userType === 'AGENT'
  if (pdaRoleCodes.has(roleCode)) return actionForm.userType === 'PDA_OPERATOR'
  if (webRoleCodes.has(roleCode)) return ['WEB_ADMIN', 'WEB_OPERATOR'].includes(String(actionForm.userType))
  return true
}
const userRoleOptions = computed(() => roleOptions.value.filter(role =>
  (role.enabled && roleMatchesAccountType(role.roleCode)) || selectedRoleIds.value.includes(role.id),
))
const selectedJobTypes = computed(() => new Set(roleOptions.value
  .filter(role => selectedRoleIds.value.includes(role.id))
  .map(role => pdaJobWorkstations[role.roleCode])
  .filter(Boolean)))
const userWorkstationOptions = computed(() => workstationOptions.value.filter(station =>
  station.id === actionForm.workstationId || (station.enabled &&
    (selectedJobTypes.value.size === 0 || selectedJobTypes.value.has(station.workstationType))),
))
function changeUserAccountType() {
  if (actionForm.userType !== 'AGENT') actionForm.agentId = null
  if (actionForm.userType === 'AGENT') actionForm.workstationId = null
  selectedRoleIds.value = selectedRoleIds.value.filter(id =>
    roleOptions.value.some(role => role.id === id && roleMatchesAccountType(role.roleCode)),
  )
}
const detailDialogVisible = ref(false)
const detailLoading = ref(false)
const detailSection = ref('')
const detailTitle = computed(() => detailSection.value
  ? tr('{section}详情', { section: tr(detailSection.value) })
  : tr('详情'))
const detailData = ref<Record<string, unknown>>({})

function authConfig() {
  return { headers: { Authorization: `Bearer ${localStorage.getItem('bike_access_token')}` } }
}

async function loadMasterOptions() {
  const types = Object.keys(masterOptions) as (keyof typeof masterOptions)[]
  const responses = await Promise.allSettled(types.map((type) => axios.get(`/api/master/${type}`, authConfig())))
  types.forEach((type, index) => {
    const response = responses[index]
    if (response.status !== 'fulfilled') return
    masterOptions[type] = (response.value.data.data ?? []).map((item: { id: number; code: string; name: string; contactName?: string | null }) => ({ id: item.id, code: item.code, name: item.name, contactName: item.contactName }))
  })
}

async function loadSystemOptions() {
  const [rolesResponse, workstationsResponse] = await Promise.all([
    axios.get('/api/roles', authConfig()),
    axios.get('/api/workstations', authConfig()),
  ])
  roleOptions.value = rolesResponse.data.data ?? []
  workstationOptions.value = workstationsResponse.data.data ?? []
}

async function loadDashboard(requestVersion: number) {
  dataLoading.value = true
  dataError.value = ''
  try {
    const [summaryResponse, trendResponse] = await Promise.all([
      axios.get('/api/dashboard/summary', authConfig()),
      axios.get('/api/dashboard/trend?days=7', authConfig()),
    ])
    if (requestVersion !== moduleRequestVersion || activeView.value !== 'dashboard' || !loggedIn.value) return
    const data = summaryResponse.data.data
    metrics.value = data.metrics.map((item: { label: string; value: number; unit: string; trend: string; tone: string }) => ({ ...item, value: item.value.toLocaleString() }))
    statusRows.value = data.statusRows
    recentOperations.value = data.recentOperations
    trendRows.value = trendResponse.data.data?.points ?? []
    lastLoadedAt.value = new Date().toLocaleString('zh-CN', {hour12:false})
  } catch (error) {
    if (requestVersion !== moduleRequestVersion || activeView.value !== 'dashboard' || !loggedIn.value) return
    dataError.value = axios.isAxiosError(error) ? error.response?.data?.message ?? '运营总览数据加载失败' : '运营总览数据加载失败'
    metrics.value = []
    statusRows.value = []
    recentOperations.value = []
    trendRows.value = []
  } finally {
    if (requestVersion === moduleRequestVersion) dataLoading.value = false
  }
}

async function loadAuthContext() {
  const response = await axios.get('/api/auth/context', authConfig())
  authContext.value = response.data.data
  username.value = response.data.data.username
  domesticSkuCreationEnabled.value = false
  if (!response.data.data.mustChangePassword && hasPermission(authContext.value, 'ORDER_WRITE')) {
    const setting = await axios.get('/api/orders/domestic-skus/creation-enabled', authConfig()).catch(() => null)
    domesticSkuCreationEnabled.value = setting?.data.data === true
  }
}

function moduleQueryParams(module: string) {
  const keyword = moduleSearch.value.trim() || undefined
  if (module !== 'orders') return { keyword }
  return {
    keyword,
    salesType: isAgentAccount.value ? undefined : 'DOMESTIC,PENDING',
    transportArrangement: transportFilter.value ?? undefined,
    orderStatus: orderStatusFilter.value ?? undefined,
  }
}

let moduleRequestVersion = 0
async function loadModule(module: string) {
  const requestVersion = ++moduleRequestVersion
  dataLoading.value = false
  if (!authContext.value || authContext.value.mustChangePassword || isCustomerAccount.value || isPdaJobAccount.value || customerStatusViews.has(module) || module === 'part-pricing') return
  if (module.startsWith('production') || ['workflow', 'trace', 'pis', 'freight-forwarders', 'completed-orders', 'europe-orders', 'after-sales', 'sku-inventory', 'customer-scopes', 'file-reviews'].includes(module)) return
  if (module === 'dashboard') return loadDashboard(requestVersion)
  dataLoading.value = true
  dataError.value = ''
  try {
    const response = await axios.get(`/api/modules/${module}`, { params: { ...moduleQueryParams(module), page: modulePage.value, pageSize: modulePageSize.value }, headers: { Authorization: `Bearer ${localStorage.getItem('bike_access_token')}` } })
    if (requestVersion !== moduleRequestVersion || activeView.value !== module || !loggedIn.value) return
    modulePageData.value[module] = response.data.data
    lastLoadedAt.value = new Date().toLocaleString('zh-CN', {hour12:false})
  } catch (error) {
    if (requestVersion !== moduleRequestVersion || activeView.value !== module || !loggedIn.value) return
    dataError.value = axios.isAxiosError(error) ? error.response?.data?.message ?? '业务数据加载失败' : '业务数据加载失败'
    modulePageData.value[module] = { subtitle: '数据暂不可用', stats: [], columns: [], rows: [], action: '新增记录' }
  } finally {
    if (requestVersion === moduleRequestVersion) dataLoading.value = false
  }
}

async function login() {
  loading.value = true
  try {
    const response = await axios.post('/api/auth/login', { username: username.value, password: password.value })
    localStorage.setItem('bike_access_token', response.data.data.accessToken)
    await loadAuthContext()
    loggedIn.value = true
    password.value = ''
    applyAuthorizedLandingView()
    if (authContext.value?.mustChangePassword) {
      passwordChangeVisible.value = true
      return
    }
    applyAuthorizedLandingView()
    await loadModule(activeView.value)
    ElMessage.success(tr('登录成功'))
  } catch (error) {
    const message = axios.isAxiosError(error) ? error.response?.data?.message ?? '登录失败' : '登录失败'
    ElMessage.error(tr(message))
  } finally {
    loading.value = false
  }
}

watch([loggedIn, activeView], ([isLoggedIn]) => {
  if (isLoggedIn && !authContext.value?.mustChangePassword) void loadModule(activeView.value)
})

watch([moduleSearch, transportFilter, orderStatusFilter], () => {
  modulePage.value = 1
  if (loggedIn.value && activeView.value !== 'dashboard') void loadModule(activeView.value)
})

function resetModuleSearch() {
  moduleSearch.value = ''
  transportFilter.value = null
  orderStatusFilter.value = null
}


function changeModulePage(nextPage: number) {
  if (nextPage < 1 || nextPage > modulePageCount.value || nextPage === modulePage.value) return
  modulePage.value = nextPage
  void loadModule(activeView.value)
}

function handleAuthExpired() {
  userPasswordTarget.value = null
  loggedIn.value = false
  authContext.value = null
  passwordChangeVisible.value = false
  accountSettingsVisible.value = false
  currentPassword.value = ''
  newPassword.value = ''
  confirmPassword.value = ''
}

onMounted(() => {
  window.addEventListener('bike-auth-expired', handleAuthExpired)
  window.addEventListener('popstate', handlePopState)
  if (loggedIn.value) void loadAuthContext().then(() => {
    if (authContext.value?.mustChangePassword) {
      passwordChangeVisible.value = true
      return
    }
    applyAuthorizedLandingView()
    return loadModule(activeView.value)
  }).catch(() => logout())
})

onUnmounted(() => {
  window.removeEventListener('bike-auth-expired', handleAuthExpired)
  window.removeEventListener('popstate', handlePopState)
})

function routeKeyForPath(path: string) {
  const key = routeKeyMap.get(path) ?? path.replace(/^\//, '')
  return allNavItems.some(item => item.key === key) ? key : 'workflow'
}

function syncRouteFromLocation() {
  activeView.value = routeKeyForPath(window.location.pathname)
  modulePage.value = 1
  moduleSearch.value = ''
}

function handlePopState() {
  syncRouteFromLocation()
  applyAuthorizedLandingView()
}

function navigate(key: string) {
  if (!visibleNavItems.value.some(item => item.key === key)) return
  activeView.value = key
  const group = navGroups.find(group => flattenNavItems(group.items).some(item => item.key === key))
  if (group) expandedNavGroups.value.add(group.label)
  modulePage.value = 1
  moduleSearch.value = ''
  const item = allNavItems.find(entry => entry.key === key)
  const nextPath = item?.path ?? `/${key}`
  if (window.location.pathname !== nextPath) window.history.pushState(null, '', nextPath)
}

function openOperationGuideStage(stage: string) {
  navigate('workflow')
  const url = new URL(window.location.href)
  url.searchParams.set('stage', stage)
  for (const key of ['skuId', 'modelId', 'skuCode']) url.searchParams.delete(key)
  window.history.replaceState(null, '', url)
  window.dispatchEvent(new PopStateEvent('popstate'))
}

function clearSession() {
  userPasswordTarget.value = null
  dispatchPiId.value = null
  localStorage.removeItem('bike_access_token')
  loggedIn.value = false
  password.value = ''
  passwordChangeVisible.value = false
  accountSettingsVisible.value = false
  currentPassword.value = ''
  newPassword.value = ''
  confirmPassword.value = ''
  authContext.value = null
  operationGuideVisible.value = false
  activeView.value = 'workflow'
  if (window.location.pathname !== '/' || window.location.search) window.history.replaceState(null, '', '/')
}

async function logout() {
  try {
    if (localStorage.getItem('bike_access_token')) await axios.post('/api/auth/logout', {}, authConfig())
    clearSession()
  } catch (error) {
    if (axios.isAxiosError(error) && error.response?.status === 401) clearSession()
    else ElMessage.error(tr('退出未完成，请检查网络后重试'))
  }
}

function openAccountSettings() {
  if (passwordChangeVisible.value) return
  currentPassword.value = ''
  newPassword.value = ''
  confirmPassword.value = ''
  accountSettingsVisible.value = true
}

async function submitPasswordChange() {
  if (passwordChanging.value) return
  if (!currentPassword.value) {
    ElMessage.error(tr('请输入当前密码'))
    return
  }
  if (newPassword.value.length < 8 || newPassword.value.length > 100) {
    ElMessage.error(tr('新密码长度必须为 8-100'))
    return
  }
  if (newPassword.value !== confirmPassword.value) {
    ElMessage.error(tr('两次输入的新密码不一致'))
    return
  }
  passwordChanging.value = true
  try {
    await axios.put('/api/auth/password', { currentPassword: currentPassword.value, newPassword: newPassword.value }, authConfig())
    currentPassword.value = ''
    newPassword.value = ''
    confirmPassword.value = ''
    passwordChangeVisible.value = false
    clearSession()
    ElMessage.success(tr('密码已更新，请使用新密码重新登录'))
  } catch (error) {
    ElMessage.error(tr(axios.isAxiosError(error) ? error.response?.data?.message ?? '密码修改失败' : '密码修改失败'))
  } finally {
    passwordChanging.value = false
  }
}

function resetActionForm() {
  actionLockSku.value = null
  actionLockVersion.value++
  newOrderTransport.arrangement = null
  newOrderTransport.remark = ''
  orderSkuLines.value = []
  orderSkuOptions.value = []
  orderSkuChoice.value = undefined
  orderSkuRequestId.value = createUuid()
  orderSkuSearch++
  clearPartPhoto()
  editingId.value = null
  selectedPermissionIds.value = []
  selectedRoleIds.value = []
  rolesLoaded.value = false
  Object.assign(actionForm, { code: '', name: '', contactName: '', contactPhone: '', partSn: '', partType: 'MOTOR', supplierId: null, batchNo: '', qcStatus: 'PASSED', customerId: null, agentId: null, modelId: null, warehouseId: null, orderQty: 1, plannedShipDate: '', remark: '', password: '', displayName: '', userType: 'WEB_OPERATOR', workstationId: null, roleCode: '', roleName: '', workstationCode: '', workstationName: '', workstationType: 'ASSEMBLY', configKey: '', configValue: '', lockQty: 1, expireTime: '', newPartSn: '', reason: '' })
}

async function openRowAction(row: string[]) {
  const module = activeView.value
  if (!canWriteActiveModule.value || (module === 'orders' && ((row[7] && row[7] !== '-') || !['DRAFT','PENDING','草稿','待确认'].includes(row[6])))) return openRowDetail(row)
  if (!['users', 'roles', 'workstations', 'parts', 'orders', 'locations'].includes(module) && !editableMasterModules.has(module)) return openRowDetail(row)
  resetActionForm()
  actionKind.value = module === 'users' ? 'user' : module === 'roles' ? 'role' : module === 'workstations' ? 'workstation' : module === 'parts' ? 'part' : 'order'
  try {
    if (module === 'parts') {
      const response = await axios.get(`/api/parts/by-sn/${encodeURIComponent(row[0])}`, authConfig())
      const part = response.data.data
      editingId.value = part.id
      partHasPhoto.value = part.hasPhoto === true
      Object.assign(actionForm, { partSn: part.partSn, partType: part.partType, supplierId: part.supplierId, batchNo: part.batchNo ?? '', qcStatus: part.qcStatus ?? '', remark: part.remark ?? '' })
      await loadMasterOptions()
    } else if (module === 'orders') {
      const response = await axios.get(`/api/orders/by-no/${encodeURIComponent(row[0])}`, authConfig())
      const order = response.data.data
      if (order.domesticSkuOrder) {
        journeyOrderNo.value = order.orderNo
        return
      }
      editingId.value = order.id
      Object.assign(actionForm, { customerId: order.customerId, agentId: order.agentId, modelId: order.modelId, orderQty: order.orderQty, plannedShipDate: order.plannedShipDate ?? '', remark: order.remark ?? '' })
      await loadMasterOptions()
    } else if (module === 'users') {
      const response = await axios.get('/api/users', { params: { keyword: row[0], page: 1, pageSize: 20 }, ...authConfig() })
      const user = (response.data.data?.records ?? []).find((item: { username: string }) => item.username === row[0])
      if (!user) throw new Error('用户记录不存在或已被更新')
      editingId.value = user.id
      Object.assign(actionForm, { code: user.username, displayName: user.displayName, userType: user.userType, agentId: user.agentId, workstationId: user.workstationId })
      await Promise.all([loadMasterOptions(), loadSystemOptions()])
      const roleResponse = await axios.get(`/api/users/${user.id}/roles`, authConfig())
      selectedRoleIds.value = roleResponse.data.data ?? []
      rolesLoaded.value = true
    } else if (module === 'roles') {
      const response = await axios.get('/api/roles', { params: { keyword: row[0] }, ...authConfig() })
      const role = (response.data.data ?? []).find((item: { roleCode: string }) => item.roleCode === row[0])
      if (!role) throw new Error('角色记录不存在或已被更新')
      editingId.value = role.id
      Object.assign(actionForm, { roleCode: role.roleCode, roleName: role.roleName })
      const [allResponse, currentResponse] = await Promise.all([
        axios.get('/api/roles/permissions', authConfig()),
        axios.get(`/api/roles/${role.id}/permissions`, authConfig()),
      ])
      permissionOptions.value = allResponse.data.data ?? []
      selectedPermissionIds.value = (currentResponse.data.data ?? []).map((item: { id: number }) => item.id)
    } else if (module === 'locations') {
      const warehouseResponse = await axios.get('/api/master/warehouses', { params: { keyword: row[1] }, ...authConfig() })
      const warehouse = (warehouseResponse.data.data ?? []).find((item: { code: string }) => item.code === row[1])
      if (!warehouse) throw new Error('所属仓库不存在或已被更新')
      const locationResponse = await axios.get(`/api/master/warehouses/${warehouse.id}/locations`, authConfig())
      const location = (locationResponse.data.data ?? []).find((item: { code: string }) => item.code === row[3])
      if (!location) throw new Error('库位不存在或已被更新')
      actionKind.value = 'location'
      editingId.value = location.id
      Object.assign(actionForm, { warehouseId: warehouse.id, code: location.code, name: location.name })
    } else if (editableMasterModules.has(module)) {
      const response = await axios.get(`/api/master/${module}`, { params: { keyword: row[0] }, ...authConfig() })
      const item = (response.data.data ?? []).find((entry: { code: string; name: string }) => entry.code === row[0] || entry.name === row[0])
      if (!item) throw new Error('基础资料不存在或已被更新')
      actionKind.value = 'master'
      editingId.value = item.id
      Object.assign(actionForm, { code: item.code, name: item.name, contactName: item.contactName ?? '', contactPhone: item.contactPhone ?? '' })
    } else {
      const response = await axios.get('/api/workstations', { params: { keyword: row[0] }, ...authConfig() })
      const workstation = (response.data.data ?? []).find((item: { workstationCode: string }) => item.workstationCode === row[0])
      if (!workstation) throw new Error('工位记录不存在或已被更新')
      editingId.value = workstation.id
      Object.assign(actionForm, { workstationCode: workstation.workstationCode, workstationName: workstation.workstationName, workstationType: workstation.workstationType })
    }
    actionDialogVisible.value = true
  } catch (error) {
    ElMessage.error(tr(axios.isAxiosError(error) ? error.response?.data?.message ?? '编辑数据加载失败' : error instanceof Error ? error.message : '编辑数据加载失败'))
  }
}

async function toggleSystemStatus(row: string[]) {
  const module = activeView.value
  if (!['users', 'roles', 'workstations', 'locations'].includes(module)) return
  try {
    let id: number | undefined
    if (module === 'users') {
      const response = await axios.get('/api/users', { params: { keyword: row[0], page: 1, pageSize: 20 }, ...authConfig() })
      id = (response.data.data?.records ?? []).find((item: { username: string }) => item.username === row[0])?.id
    } else if (module === 'roles') {
      const response = await axios.get('/api/roles', { params: { keyword: row[0] }, ...authConfig() })
      id = (response.data.data ?? []).find((item: { roleCode: string }) => item.roleCode === row[0])?.id
    } else if (module === 'workstations') {
      const response = await axios.get('/api/workstations', { params: { keyword: row[0] }, ...authConfig() })
      id = (response.data.data ?? []).find((item: { workstationCode: string }) => item.workstationCode === row[0])?.id
    } else {
      const warehouseResponse = await axios.get('/api/master/warehouses', { params: { keyword: row[1] }, ...authConfig() })
      const warehouse = (warehouseResponse.data.data ?? []).find((item: { code: string }) => item.code === row[1])
      if (warehouse) {
        const locationResponse = await axios.get(`/api/master/warehouses/${warehouse.id}/locations`, authConfig())
        id = (locationResponse.data.data ?? []).find((item: { code: string }) => item.code === row[3])?.id
      }
    }
    if (!id) throw new Error('记录不存在或已被更新')
    const endpoint = module === 'locations' ? `/api/master/locations/${id}/status` : `/api/${module === 'users' ? 'users' : module === 'roles' ? 'roles' : 'workstations'}/${id}/status`
    const statusIndex = module === 'locations' ? 4 : 3
    await axios.put(endpoint, null, { params: { enabled: row[statusIndex] !== '启用' }, ...authConfig() })
    ElMessage.success(tr('状态已更新'))
    await loadModule(activeView.value)
  } catch (error) {
    ElMessage.error(tr(axios.isAxiosError(error) ? error.response?.data?.message ?? '状态更新失败' : error instanceof Error ? error.message : '状态更新失败'))
  }
}

async function changeOrderStatus(row: string[], action: 'confirm' | 'cancel') {
  try {
    const orderResponse = await axios.get(`/api/orders/by-no/${encodeURIComponent(row[0])}`, authConfig())
    const order = orderResponse.data.data
    if (action === 'cancel') {
      const prompt = await ElMessageBox.prompt(tr('请输入作废原因'), tr('作废订单'), { inputValue: '业务作废', inputValidator: (value: string) => value.trim() ? true : tr('作废原因不能为空') })
      await axios.post(`/api/orders/${order.id}/cancel`, null, { params: { reason: prompt.value }, ...authConfig() })
    } else {
      await axios.post(`/api/orders/${order.id}/confirm`, null, authConfig())
    }
    ElMessage.success(tr(action === 'cancel' ? '订单已作废' : '订单已确认'))
    await loadModule(activeView.value)
  } catch (error) {
    if (error === 'cancel' || (error && typeof error === 'object' && 'message' in error && (error as { message?: string }).message === 'cancel')) return
    ElMessage.error(tr(axios.isAxiosError(error) ? error.response?.data?.message ?? '订单状态更新失败' : '订单状态更新失败'))
  }
}

async function changeInventoryLock(row: string[], action: 'release' | 'convert') {
  if (action === 'release' && !canReleaseInventoryLock.value) return
  try {
    const agentPath = activeView.value === 'agent-locks' ? '/api/agent/inventory-locks' : '/api/inventory-locks'
    const response = await axios.get(`${agentPath}/by-no/${encodeURIComponent(row[0])}`, authConfig())
    const lock = response.data.data
    if (!lock) throw new Error('锁定记录不存在或已被更新')
    if (action === 'release') {
      const prompt = await ElMessageBox.prompt(tr('请输入释放原因'), tr('释放库存锁定'), { inputValue: '手工释放', inputValidator: (value: string) => value.trim() ? true : tr('释放原因不能为空') })
      await axios.post(`${agentPath}/${lock.id}/release`, null, { params: { reason: prompt.value }, ...authConfig() })
      ElMessage.success(tr('库存锁定已释放'))
    } else {
      const remaining = Number(lock.lockQty) - Number(lock.releasedQty) - Number(lock.convertedQty)
      if (remaining <= 0 || !['LOCKED', 'PARTIAL_CONVERTED'].includes(lock.status)) {
        ElMessage.warning(tr('该锁定当前没有可转数量，请查看关联订单或刷新锁定列表'))
        workflowRefreshKey.value++
        return
      }
      const customers = await axios.get('/api/master/customers', authConfig())
      masterOptions.customers = customers.data.data.filter((customer: {status: string}) => customer.status === 'ENABLED')
      Object.assign(lockOrderForm, { lockId: lock.id, lockNo: lock.lockNo, batchNo: lock.customerSkuLock && lock.wholeBatchId ? 'LB' + lock.wholeBatchId : '', quantity: remaining, remaining, fixedCustomer: Boolean(lock.customerId), modelName: lock.modelName, customerRequirement: lock.customerRequirement || (!lock.skuId && lock.lockRequestId ? lock.remark || '' : ''), skuCode: lock.skuCode ?? '', customerId: lock.customerId ?? null, agentId: lock.agentId ?? null, plannedShipDate: '', requestId: createUuid(), salesType: '', europeTradeType: 'EXPORT' })
      boundLockSku.value = lock.customerSkuLock && lock.wholeBatchId == null ? { ...lock, modelId: lock.productModelId, remainingQty: remaining, lockRequestId: null } : undefined
      hasBatchLockSelection.value = lock.wholeBatchId != null
      lockSourceOptions.value = []
      lockSourceChoice.value = undefined
      selectedLockSources.value = lock.skuCode && !hasBatchLockSelection.value
        ? [{ id: lock.id, lockNo: lock.lockNo, skuCode: lock.skuCode, expireTime: lock.expireTime, remaining, quantity: remaining }] : []
      lockOrderVisible.value = true
      if (canSelectLockSources.value) {
        if (hasBatchLockSelection.value) {
          await loadLockSourceOptions()
          if (lockOrderVisible.value && lockOrderForm.lockId === lock.id) {
            selectedLockSources.value = lockSourceOptions.value.map(source => ({ ...source, quantity: source.remaining }))
          }
        } else void loadLockSourceOptions()
      }
      return lockOrderVisible.value && lockOrderForm.lockId === lock.id && (!hasBatchLockSelection.value || validLockSources.value)
    }
    await loadModule(activeView.value)
  } catch (error) {
    if (error === 'cancel' || (error && typeof error === 'object' && 'message' in error && (error as { message?: string }).message === 'cancel')) return
    ElMessage.error(tr(axios.isAxiosError(error) ? error.response?.data?.message ?? '库存锁定操作失败' : error instanceof Error ? error.message : '库存锁定操作失败'))
  }
}

async function cancelStockRecord(row: string[]) {
  try {
    const type = activeView.value === 'stock-in' ? 'stock-in' : 'stock-out'
    const response = await axios.get(`/api/${type}/by-no/${encodeURIComponent(row[0])}`, authConfig())
    const record = response.data.data
    if (!record) throw new Error('出入库记录不存在或已被更新')
    const prompt = await ElMessageBox.prompt(tr('请输入撤销原因'), tr('撤销出入库记录'), { inputValue: '业务撤销', inputValidator: (value: string) => value.trim() ? true : tr('撤销原因不能为空') })
    await axios.post(`/api/${type}/${record.id}/cancel`, null, { params: { reason: prompt.value }, ...authConfig() })
    ElMessage.success(tr('记录已撤销'))
    await loadModule(activeView.value)
  } catch (error) {
    if (error === 'cancel' || (error && typeof error === 'object' && 'message' in error && (error as { message?: string }).message === 'cancel')) return
    ElMessage.error(tr(axios.isAxiosError(error) ? error.response?.data?.message ?? '撤销失败' : error instanceof Error ? error.message : '撤销失败'))
  }
}

async function downloadModule(module: string) {
  try {
    const response = await axios.get(`/api/export/${module}`, { params: moduleQueryParams(module), headers: { Authorization: `Bearer ${localStorage.getItem('bike_access_token')}` }, responseType: 'blob' })
    const url = URL.createObjectURL(response.data)
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = `${module}.xlsx`
    anchor.click()
    URL.revokeObjectURL(url)
    ElMessage.success(tr('导出成功'))
  } catch (error) {
    ElMessage.error(tr(axios.isAxiosError(error) ? error.response?.data?.message ?? '导出失败' : '导出失败'))
  }
}

function chooseImport(module: string) {
  importTarget.value = module
  if (importInput.value) importInput.value.value = ''
  importInput.value?.click()
}

async function downloadPartsTemplate() {
  try {
    const response = await axios.get('/api/parts/import-template', {responseType:'blob'})
    const url = URL.createObjectURL(response.data), anchor = document.createElement('a')
    anchor.href = url; anchor.download = 'parts-template.xlsx'; anchor.click(); URL.revokeObjectURL(url)
  } catch (error) { ElMessage.error(tr(axios.isAxiosError(error) ? error.response?.data?.message ?? '模板下载失败' : '模板下载失败')) }
}

async function importModule(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  const module = importTarget.value
  if (!file || !module) return
  const endpoint = module === 'parts' ? '/api/parts/import' : module === 'orders' ? '/api/orders/import' : `/api/master/${module}/import`
  const formData = new FormData()
  formData.append('file', file)
  try {
    const response = await axios.post(endpoint, formData, { headers: { ...authConfig().headers, 'Content-Type': 'multipart/form-data' } })
    const result = response.data.data
    importDetails.value = result
    importDetailsVisible.value = true
    const failed = result.failureRows ?? 0
    ElMessage[failed > 0 ? 'warning' : 'success'](`导入完成：成功 ${result.successRows} 条${failed > 0 ? `，失败 ${failed} 条` : ''}`)
    await loadModule(activeView.value)
  } catch (error) {
    ElMessage.error(tr(axios.isAxiosError(error) ? error.response?.data?.message ?? '导入失败' : '导入失败'))
  } finally {
    input.value = ''
  }
}

function openPrimaryAction() {
  const module = activeView.value
  if (module === 'trace') return navigate('trace')
  if (module === 'vehicles' || module === 'logs' || module === 'operation-logs' || module === 'customs') return void downloadModule(module === 'operation-logs' ? 'logs' : module)
  if (module === 'inventory') return navigate('inventory-locks')
  if (module === 'assembly') return ElMessage.info(tr('请在 PDA 组装工位执行扫码绑定'))
  if (module === 'stock' || module === 'stock-in' || module === 'stock-out') return ElMessage.info(tr('请在 PDA 工位执行扫码作业'))
  if (module === 'inventory-locks' || module === 'agent-locks') actionKind.value = 'lock'
  else if (module === 'purchase-intents') actionKind.value = 'intent'
  else if (module === 'rework') actionKind.value = 'rework'
  else if (module === 'config') actionKind.value = 'config'
  else if (module === 'locations') actionKind.value = 'location'
  else if (module === 'users') actionKind.value = 'user'
  else if (module === 'roles') actionKind.value = 'role'
  else if (module === 'workstations') actionKind.value = 'workstation'
  else if (module.startsWith('agent-')) return ElMessage.info(tr('客户业务请使用对应专用接口'))
  else actionKind.value = module === 'parts' ? 'part' : module === 'orders' ? 'order' : 'master'
  resetActionForm()
  if (actionKind.value === 'order' || actionKind.value === 'part' || actionKind.value === 'lock' || actionKind.value === 'intent' || actionKind.value === 'location') {
    void loadMasterOptions().catch(() => ElMessage.error(tr('基础资料加载失败，请稍后重试')))
  }
  if (actionKind.value === 'user') void Promise.all([loadMasterOptions(), loadSystemOptions()]).catch(() => ElMessage.error(tr('系统选项加载失败，请稍后重试')))
  if (actionKind.value === 'role' || actionKind.value === 'workstation') void loadSystemOptions().catch(() => ElMessage.error(tr('系统选项加载失败，请稍后重试')))
  if (actionKind.value === 'role') void axios.get('/api/roles/permissions', authConfig()).then((response) => { permissionOptions.value = response.data.data ?? [] }).catch(() => ElMessage.error(tr('权限列表加载失败，请稍后重试')))
  actionDialogVisible.value = true
}

async function openRowDetail(row: string[]) {
  const module = activeView.value
  if (module === 'orders' && row[0]) { journeyOrderNo.value = row[0]; return }
  detailSection.value = activeNav.value?.label ?? '记录'
  detailLoading.value = true
  detailDialogVisible.value = true
  try {
    let response
    if (module === 'vehicles' && (row[0] || row[1])) {
      const aggregateCode = row[0] && row[0] !== '-' ? row[0] : row[1]
      response = row[0] && row[0] !== '-'
        ? await axios.get(`/api/vehicles/by-qr/${encodeURIComponent(aggregateCode)}`, authConfig())
        : await axios.get(`/api/vehicles/by-frame/${encodeURIComponent(row[1])}`, authConfig())
    }
    else if (module === 'parts' && row[0]) response = await axios.get(`/api/parts/by-sn/${encodeURIComponent(row[0])}`, authConfig())
    else if (module === 'orders' && row[0]) response = await axios.get(`/api/orders/by-no/${encodeURIComponent(row[0])}`, authConfig())
    else if (module === 'trace' && row[1] && !['-', '未关联'].includes(row[1])) response = await axios.get(`/api/trace/qr/${encodeURIComponent(row[1])}`, authConfig())
    else {
      detailData.value = Object.fromEntries((activeModule.value?.columns ?? []).map((column, index) => [column, row[index] ?? '-']))
      return
    }
    detailData.value = response.data.data ?? {}
  } catch (error) {
    detailDialogVisible.value = false
    ElMessage.error(tr(axios.isAxiosError(error) ? error.response?.data?.message ?? '详情加载失败' : '详情加载失败'))
  } finally {
    detailLoading.value = false
  }
}

async function downloadVehicleQr(print = false) {
  const vehicleId = Number(detailData.value.id)
  if (!Number.isInteger(vehicleId) || vehicleId <= 0) {
    ElMessage.error(tr('当前详情没有可下载的整车二维码'))
    return
  }
  try {
    const response = await axios.get(`/api/vehicles/${vehicleId}/qr/image`, { ...authConfig(), responseType: 'blob' })
    const url = URL.createObjectURL(response.data)
    if (print) {
      const printWindow = window.open('', '_blank', 'noopener,noreferrer')
      if (!printWindow) {
        URL.revokeObjectURL(url)
        ElMessage.error(tr('浏览器阻止了打印窗口，请允许弹窗后重试'))
        return
      }
      printWindow.document.write(`<html><head><title>整车二维码</title></head><body style="margin:0;display:grid;place-items:center;min-height:100vh"><img src="${url}" alt="整车二维码" /></body></html>`)
      printWindow.document.close()
      printWindow.addEventListener('load', () => {
        printWindow.print()
        printWindow.close()
        URL.revokeObjectURL(url)
      }, { once: true })
    } else {
      const anchor = document.createElement('a')
      anchor.href = url
      anchor.download = `vehicle-${vehicleId}-qr.png`
      anchor.click()
      URL.revokeObjectURL(url)
    }
  } catch (error) {
    ElMessage.error(tr(axios.isAxiosError(error) ? error.response?.data?.message ?? '二维码下载失败' : '二维码下载失败'))
  }
}

async function regenerateVehicleQr() {
  const vehicleId = Number(detailData.value.id)
  if (!Number.isInteger(vehicleId) || vehicleId <= 0) {
    ElMessage.error(tr('当前详情没有可更新的整车二维码'))
    return
  }
  try {
    const response = await axios.post(`/api/vehicles/${vehicleId}/qr/regenerate`, null, authConfig())
    detailData.value = response.data.data ?? detailData.value
    ElMessage.success(tr('整车二维码已重新生成'))
    await loadModule('vehicles')
  } catch (error) {
    ElMessage.error(tr(axios.isAxiosError(error) ? error.response?.data?.message ?? '二维码重新生成失败' : '二维码重新生成失败'))
  }
}

async function submitPrimaryAction() {
  if (actionKind.value === 'user' && actionForm.userType === 'PDA_OPERATOR' && selectedJobTypes.value.size > 0) {
    const workstation = workstationOptions.value.find(station => station.id === actionForm.workstationId)
    if (selectedJobTypes.value.size !== 1 || !workstation || !selectedJobTypes.value.has(workstation.workstationType)) {
      ElMessage.warning(tr('请选择同一工位的岗位角色，并绑定对应工位'))
      return
    }
  }
  actionSubmitting.value = true
  try {
    let endpoint = ''
    let actionMethod: 'post' | 'put' = 'post'
    let payload: Record<string, unknown>
    if (actionKind.value === 'part') {
      endpoint = editingId.value === null ? '/api/parts' : `/api/parts/${editingId.value}`
      actionMethod = editingId.value === null ? 'post' : 'put'
      payload = editingId.value === null
        ? { partSn: actionForm.partSn, partType: actionForm.partType, supplierId: actionForm.supplierId || null, batchNo: actionForm.batchNo || null, qcStatus: actionForm.qcStatus, remark: actionForm.remark || null }
        : { supplierId: actionForm.supplierId || null, batchNo: actionForm.batchNo || null, qcStatus: actionForm.qcStatus, remark: actionForm.remark || null }
    } else if (actionKind.value === 'order') {
      payload = { customerId: Number(actionForm.customerId), agentId: actionForm.agentId ? Number(actionForm.agentId) : null, plannedShipDate: actionForm.plannedShipDate || null, remark: actionForm.remark || null }
      if (editingId.value === null && domesticSkuCreationEnabled.value) {
        if (!actionForm.customerId) { ElMessage.warning(tr('请选择订单客户')); return }
        if (!orderSkuLines.value.length || orderSkuLines.value.some(line => !Number.isInteger(line.quantity) || line.quantity! < 1)) {
          ElMessage.warning(tr('请添加 SKU 并填写有效数量'))
          return
        }
        endpoint = '/api/orders/domestic-skus'
        Object.assign(payload, { requestId: orderSkuRequestId.value,
          items: orderSkuLines.value.map(line => ({ skuId: line.skuId, quantity: line.quantity })),
          transportArrangement: newOrderTransport.arrangement, transportRemark: newOrderTransport.remark.trim() || null })
      } else {
        endpoint = editingId.value === null ? '/api/orders' : `/api/orders/${editingId.value}`
        actionMethod = editingId.value === null ? 'post' : 'put'
        Object.assign(payload, { modelId: Number(actionForm.modelId), orderQty: Number(actionForm.orderQty) })
        if (editingId.value === null) Object.assign(payload, { salesType: 'DOMESTIC',
          transportArrangement: newOrderTransport.arrangement, transportRemark: newOrderTransport.remark.trim() || null })
      }
    } else if (actionKind.value === 'user') {
      endpoint = editingId.value === null ? '/api/users' : `/api/users/${editingId.value}`
      actionMethod = editingId.value === null ? 'post' : 'put'
      payload = { username: actionForm.code, password: actionForm.password, displayName: actionForm.displayName, userType: actionForm.userType, agentId: actionForm.agentId ? Number(actionForm.agentId) : null, workstationId: actionForm.workstationId ? Number(actionForm.workstationId) : null }
    } else if (actionKind.value === 'role') {
      endpoint = editingId.value === null ? '/api/roles' : `/api/roles/${editingId.value}`
      actionMethod = editingId.value === null ? 'post' : 'put'
      payload = { roleCode: actionForm.roleCode, roleName: actionForm.roleName }
    } else if (actionKind.value === 'workstation') {
      endpoint = editingId.value === null ? '/api/workstations' : `/api/workstations/${editingId.value}`
      actionMethod = editingId.value === null ? 'post' : 'put'
      payload = { workstationCode: actionForm.workstationCode, workstationName: actionForm.workstationName, workstationType: actionForm.workstationType }
    } else if (actionKind.value === 'config') {
      endpoint = `/api/system-config/${encodeURIComponent(String(actionForm.configKey))}`
      payload = { configValue: actionForm.configValue, remark: actionForm.remark || null }
    } else if (actionKind.value === 'location') {
      endpoint = editingId.value === null
        ? `/api/master/warehouses/${Number(actionForm.warehouseId)}/locations`
        : `/api/master/locations/${editingId.value}`
      actionMethod = editingId.value === null ? 'post' : 'put'
      payload = { code: actionForm.code, name: actionForm.name }
    } else if (actionKind.value === 'lock') {
      if (!actionLockSku.value || Number(actionForm.lockQty) > actionLockSku.value.availableQty) {
        ElMessage.warning(tr('请选择有足够可锁数量的 SKU'))
        return
      }
      endpoint = activeView.value === 'agent-locks' ? '/api/agent/inventory-locks' : '/api/inventory-locks'
      payload = { ...(isAgentAccount.value ? {} : { agentId: Number(actionForm.agentId), expireTime: actionForm.expireTime || null }), productModelId: Number(actionForm.modelId), skuId: actionLockSku.value.skuId, lockQty: Number(actionForm.lockQty), remark: actionForm.remark || null }
    } else if (actionKind.value === 'rework') {
      endpoint = '/api/rework'
      payload = { vehicleQrCode: actionForm.code, partType: actionForm.partType, newPartSn: actionForm.newPartSn, reason: actionForm.reason }
    } else if (actionKind.value === 'intent') {
      endpoint = '/api/agent/purchase-intents'
      payload = { ...(isAgentAccount.value ? {} : { agentId: Number(actionForm.agentId) }), productModelId: Number(actionForm.modelId), intentQty: Number(actionForm.orderQty), expireTime: actionForm.expireTime || null, remark: actionForm.remark || null }
    } else if (actionKind.value === 'master') {
      endpoint = `/api/master/${activeView.value}${editingId.value === null ? '' : `/${editingId.value}`}`
      actionMethod = editingId.value === null ? 'post' : 'put'
      payload = { code: actionForm.code, name: actionForm.name, contactName: actionForm.contactName || null, contactPhone: actionForm.contactPhone || null }
    } else {
      endpoint = `/api/master/${activeView.value}`
      payload = { code: actionForm.code, name: actionForm.name, contactName: actionForm.contactName || null, contactPhone: actionForm.contactPhone || null }
    }
    let requestData: Record<string, unknown> | FormData = payload
    if (actionKind.value === 'part' && partPhotoChange.value) {
      requestData = new FormData()
      requestData.append('part', new Blob([JSON.stringify(payload)], { type: 'application/json' }))
      if (partPhotoChange.value === 'remove') requestData.append('removePhoto', 'true')
      else requestData.append('photo', partPhotoChange.value)
    }
    const response = await axios({ method: actionMethod, url: endpoint, data: requestData, ...authConfig() })
    const savedId = response.data.data?.id ?? editingId.value
    if (actionKind.value === 'user' && savedId !== null && (rolesLoaded.value || selectedRoleIds.value.length > 0)) {
      editingId.value = savedId
      await axios.put(`/api/users/${savedId}/roles`, { roleIds: selectedRoleIds.value }, authConfig())
    }
    if (actionKind.value === 'role' && savedId !== null) {
      await axios.put(`/api/roles/${savedId}/permissions`, { permissionIds: selectedPermissionIds.value }, authConfig())
    }
    actionDialogVisible.value = false
    ElMessage.success(tr('保存成功'))
    await loadModule(activeView.value)
  } catch (error) {
    const failure = axios.isAxiosError(error) ? error.response?.data : undefined
    if (actionKind.value === 'part' && partPhotoChange.value && /^(PART_PHOTO_|ATTACHMENT_)/.test(failure?.code ?? '')) {
      partPhotoError.value = failure.message
    } else {
      ElMessage.error(tr(failure?.message ?? '保存失败'))
    }
  } finally {
    actionSubmitting.value = false
  }
}
</script>

<template>
  <el-config-provider :locale="componentLocale">
  <main v-if="!loggedIn" class="login-shell">
    <div class="login-language"><LanguageMenu /></div>
    <div class="login-art" aria-hidden="true"><div class="login-art-copy"><span class="login-kicker">E-BIKE OPERATIONS</span><h1><strong>E-BIKE</strong> {{ tr("智慧管理系统") }}</h1><p>{{ tr("电动自行车生产 / 库存 / 订单 / 售后一体化平台") }}</p><div class="login-art-tags"><span><AppIcon name="production" />{{ tr("生产管理") }}</span><span><AppIcon name="stock" />{{ tr("库存管理") }}</span><span><AppIcon name="orders" />{{ tr("订单管理") }}</span><span><AppIcon name="service" />{{ tr("售后服务") }}</span></div></div></div>
    <section class="login-panel">
      <div class="login-brand"><span class="brand-mark">B</span><div><strong>BIKE</strong><small>OPERATIONS PLATFORM</small></div></div>
      <p class="eyebrow">{{ tr("欢迎回来") }}</p>
      <h2>{{ tr("E-BIKE 智慧管理系统") }}</h2>
      <p class="description">{{ tr("使用您的账号登录，自动进入对应工作台") }}</p>
      <el-form @submit.prevent="login">
        <el-form-item :label='tr("用户名")'><el-input v-model="username" autocomplete="username" :placeholder='tr("请输入用户名")' /></el-form-item>
        <el-form-item :label='tr("密码")'><el-input v-model="password" type="password" show-password autocomplete="current-password" :placeholder='tr("请输入密码")' /></el-form-item>
        <el-button class="submit" type="primary" :loading="loading" native-type="submit">{{ tr("登录系统") }}</el-button>
      </el-form>
      <p class="login-footnote">{{ tr("生产 · 库存 · 订单 · 售后一体化管理") }}</p>
    </section>
  </main>

  <AppLayout v-else :groups="visibleNavGroups" :active="activeView" :title="activeNav?.label ?? tr('工作台')" :group="activeGroupLabel" :username="username" :role="userRoleLabel" :last-loaded="lastLoadedAt" :is-customer="isCustomerAccount || isAgentAccount" @navigate="navigate" @guide="operationGuideVisible = true" @settings="openAccountSettings" @logout="logout">

    <template #notifications>
      <CustomerOrderNotifications v-if="canReceiveCustomerOrders" :key="username" :can-process-locks="canConvertLock"
        :open-lock="lockNo => changeInventoryLock([lockNo], 'convert')" @order="journeyOrderNo = $event" />
      <DispatchNotifications v-if="canReceiveDispatchNotifications" :key="username + '-dispatch'"
        @order="journeyOrderNo = $event" @pi="dispatchPiId = $event; navigate('pis')" />
    </template>
    <el-empty v-if="!authContext" :description='tr("正在加载账号信息…")' />
    <el-empty v-else-if="passwordChangeVisible" :description='tr("请先修改初始密码")' />
    <CustomerWorkspace v-else-if="customerStatusView && (isCustomerAccount || isAgentAccount)" :key="username" :view="customerStatusView"
      :can-submit="isCustomerAccount" :can-lock="isCustomerAccount || hasPermission(authContext, 'AGENT_LOCK_WRITE')" />
    <PartPricingWorkspace v-else-if="activeView === 'part-pricing' && !isAgentAccount && hasPermission(authContext, 'PART_PRICING_MANAGE')" :key="username" />
    <el-empty v-else-if="isPdaJobAccount" :description='tr("请在 PDA 端使用此岗位账号")' />
      <BusinessWorkspace v-else-if="activeView === 'workflow' && !passwordChangeVisible" :context="authContext"
        :username="username" :refresh-key="workflowRefreshKey" :customer-links="customerWorkbenchLinks"
        @navigate="navigate" @guide="operationGuideVisible = true"
        @convert="lockNo => changeInventoryLock([lockNo], 'convert')" @order="journeyOrderNo = $event" />

      <DashboardPage v-else-if="activeView === 'dashboard'" :metrics="metrics" :status-rows="statusRows" :points="trendRows" :operations="recentOperations" :actions="quickActions" :allowed-views="visibleNavItems.map(item => item.key)" :context="authContext" :loading="dataLoading" :error="dataError" @refresh="loadModule('dashboard')" @navigate="navigate" />

      <ProductionManager v-else-if="productionViewByNavKey[activeView] && !passwordChangeVisible" :key="activeView" :view="productionViewByNavKey[activeView]" :username="username" :context="authContext" @continue="continueProduction" :can-create-task="canCreateProductionTask" @loaded="lastLoadedAt = new Date().toLocaleString()" @navigate="navigate" @order="journeyOrderNo = $event" :can-manage="!isAgentAccount && !hasRole(authContext, 'PDA_OPERATOR') && hasPermission(authContext, 'PRODUCTION_MANAGE')" :can-operate="hasPermission(authContext, 'ASSEMBLY_OPERATE')" :can-report-issue="hasAnyPermission(authContext, ['ASSEMBLY_OPERATE','REWORK_OPERATE'])" />
      <TraceQuery v-else-if="activeView === 'trace' && !passwordChangeVisible" />
      <SkuInventoryPanel v-else-if="activeView === 'sku-inventory' && !passwordChangeVisible" :context="authContext"
        @navigate="navigate"
        @convert="lockNo => changeInventoryLock([lockNo], 'convert')" />
      <EuropeSalesWorkspace v-else-if="activeView === 'europe-orders' && !passwordChangeVisible" :context="authContext" @navigate="navigate" />
      <FreightForwardersPage v-else-if="activeView === 'freight-forwarders' && !passwordChangeVisible && visibleNavItems.some(item => item.key === activeView)" />
      <PiWorkspace v-else-if="activeView === 'pis' && !passwordChangeVisible" :context="authContext" :allow-create="false"
        :requested-detail-id="dispatchPiId" generic-entry @detail-requested="dispatchPiId = null" @navigate="navigate" />
      <CompletedOrdersPage :context="authContext" v-else-if="activeView === 'completed-orders' && hasPermission(authContext, 'ORDER_READ')" @navigate="navigate" />
      <CustomerScopeManager v-else-if="activeView === 'customer-scopes' && !passwordChangeVisible && !isAgentAccount && !hasRole(authContext, 'PDA_OPERATOR') && hasPermission(authContext, 'CUSTOMER_SCOPE_MANAGE')" />
      <FileReviewManager v-else-if="activeView === 'file-reviews' && !passwordChangeVisible && !isAgentAccount && !hasRole(authContext, 'PDA_OPERATOR') && hasPermission(authContext, 'FILE_REVIEW_MANAGE')" />
      <AfterSalesWorkspace v-else-if="activeView === 'after-sales' && !passwordChangeVisible" :auth-context="authContext" />
      <BusinessModulePage v-else :module-key="activeView" :module="activeModule" :title="activeNav?.label ?? tr('业务记录')" v-model:search="moduleSearch" v-model:page="modulePage" v-model:page-size="modulePageSize" :loading="dataLoading" :error="dataError" :context="authContext" :column-width="moduleColumnWidth" @refresh="loadModule(activeView)" @reset="resetModuleSearch" @page-change="loadModule(activeView)" @size-change="modulePage = 1; loadModule(activeView)">
        <template #filters>
          <el-select v-if="activeView === 'orders'" v-model="orderStatusFilter" clearable :value-on-clear="null"
            :aria-label="tr('订单状态')" :placeholder="tr('全部订单状态')">
            <el-option v-for="(label, status) in orderStatusLabels" :key="status" :label="tr(label)" :value="status" />
          </el-select>
        </template>
        <template #before-list><CustomerProfiles v-if="canOpenCustomerProfiles" ref="customerProfiles" :can-write="hasPermission(authContext, 'CUSTOMER_PROFILE_WRITE')" /></template>
        <template #actions>
          <el-select v-if="activeView === 'orders' && !isAgentAccount" v-model="transportFilter"
            :aria-label='tr("按运输安排筛选")' :placeholder='tr("全部运输安排")' :value-on-clear="null" clearable style="width: 190px">
            <el-option v-for="option in transportOptions" :key="option.value" :label="tr(option.label)" :value="option.value" />
          </el-select>
          <CustomerAccountCreate v-if="activeView === 'users' && isSuperAdmin(authContext)" @created="loadModule('users')" /><div class="module-actions"><button v-if="hasPermission(authContext, 'DATA_EXPORT') && ['parts','inventory','stock-in','stock-out','stock','orders','rework'].includes(activeView)" class="secondary-action" @click="downloadModule(activeView === 'operation-logs' ? 'logs' : activeView)">{{ tr("导出当前查询") }}</button><button v-if="activeView === 'parts' && canImportActiveModule" class="secondary-action" @click="downloadPartsTemplate">{{ tr("下载部件导入模板") }}</button></div><PermissionGate :allowed="canShowPrimaryAction"><div class="module-actions"><button v-if="canImportActiveModule" class="secondary-action" @click="chooseImport(activeView)">{{ tr("导入 Excel") }}</button><button class="primary-action" @click="openPrimaryAction">＋ {{ tr(activeModule?.action) }}</button><input ref="importInput" class="hidden-file-input" type="file" accept=".xlsx,.xls" @change="importModule" /></div></PermissionGate></template>
        <template #row-actions="{ row }">
          <button v-if="activeView === 'users' && isSuperAdmin(authContext)" type="button" class="row-action" @click="openUserPasswordDialog(row)">{{ tr("修改密码") }}</button>
          <button v-if="canOpenCustomerProfiles" type="button" class="row-action" @click="customerProfiles?.openForCustomer(row[0], row[1])">{{ tr("PI 商务资料") }}</button>
          <button v-if="activeView === 'orders'" class="row-action" @click="journeyOrderNo = row[0]">{{ tr("订单办理") }}</button><button v-if="['inventory-locks', 'agent-locks', 'agent-dashboard'].includes(activeView) && hasPermission(authContext, 'ORDER_READ')" class="row-action" @click="openLinkedOrders(row)">{{ tr("关联订单") }}</button><button v-if="activeView === 'orders' && canRenewOrderReservation(row)" class="row-action" @click="manageOrderReservation(row, 'renew')">{{ ['FULFILLED', '已履约'].includes(row[9]) ? tr('续占用以撤销出库') : tr('重新占用') }}</button><button v-if="activeView === 'orders' && canWriteActiveModule && ['PARTIAL_SHIPPED', '部分出库'].includes(row[6])" class="row-action" @click="manageOrderReservation(row, 'close')">{{ tr("关闭剩余") }}</button><button v-if="activeView === 'agents' && isSuperAdmin(authContext)" class="row-action" @click="editAgentAccess(row)">{{ tr("车型授权") }}</button><CustomerScopeEditor v-if="activeView === 'users' && hasPermission(authContext, 'CUSTOMER_SCOPE_MANAGE') && ['WEB_ADMIN', 'WEB_OPERATOR'].includes(row[2])" :username="row[0]" /><button v-if="!(activeView === 'users' && row[2] === 'CUSTOMER')" class="row-action" @click="openRowAction(row)">{{ activeView === 'orders' && ((row[7] && row[7] !== '-') || !['DRAFT','PENDING','草稿','待确认'].includes(row[6])) ? tr('查看详情') : tr(rowActionLabel) }}</button><button v-if="canWriteActiveModule && ['users', 'roles', 'workstations', 'locations'].includes(activeView)" class="row-action" @click="toggleSystemStatus(row)">{{ row[activeView === 'locations' ? 4 : 3] === '启用' ? tr('停用') : tr('启用') }}</button><button v-if="canWriteActiveModule && activeView === 'orders' && !['SHIPPED', 'PARTIAL_SHIPPED', 'CANCELLED', 'CLOSED', '已完成', '已出库，履约中', '部分出库', '已作废', '已关闭'].includes(row[6])" class="row-action danger-action" @click="changeOrderStatus(row, 'cancel')">{{ tr("作废") }}</button><button v-if="canReleaseInventoryLock && ['锁定中', '部分转订单', 'LOCKED', 'PARTIAL_CONVERTED'].includes(row[7])" class="row-action" @click="changeInventoryLock(row, 'release')">{{ tr("释放") }}</button><button v-if="canWriteActiveModule && ['inventory-locks', 'agent-locks'].includes(activeView) && ['锁定中', '部分转订单', 'LOCKED', 'PARTIAL_CONVERTED'].includes(row[7]) && canConvertLock && Number(row[3]) - Number(row[4]) - Number(row[5]) > 0" class="row-action" @click="changeInventoryLock(row, 'convert')">{{ tr("转订单 / PI") }}</button><button v-if="canWriteActiveModule && ['stock-in', 'stock-out'].includes(activeView) && ['已完成', 'COMPLETED'].includes(row[6])" class="row-action danger-action" @click="cancelStockRecord(row)">{{ tr("撤销") }}</button></template>
      </BusinessModulePage>
    <template #dialogs>
    <UserPasswordDialog v-if="userPasswordTarget" :user-id="userPasswordTarget.id" :username="userPasswordTarget.username"
      @closed="userPasswordTarget = null" @assigned="finishUserPasswordAssignment" />
    <OrderJourney v-if="journeyOrderNo && !passwordChangeVisible && !isCustomerAccount" :order-no="journeyOrderNo" :context="authContext" @close="journeyOrderNo = ''; refreshOrderJourney()" @changed="refreshOrderJourney" @continue-pi="continueOrderToPi" />
    <ProductionFulfillmentGuide v-if="authContext && !isCustomerAccount && !isAgentAccount" v-model="operationGuideVisible" :context="authContext" initial-view="flow" @navigate="navigate" @stage="openOperationGuideStage" />
    <el-dialog v-model="importDetailsVisible" :title='tr("导入结果")' width="min(720px, 95vw)">
      <template v-if="importDetails"><p>{{ trInline("成功") }} {{ importDetails.successRows }} {{ trInline("条，失败") }} {{ importDetails.failureRows }} {{ trInline("条。请按错误行修正后重新导入。") }}</p>
        <el-table :data="importDetails.failures"><el-table-column prop="rowNumber" :label='tr("Excel 行号")' width="120" /><el-table-column prop="reason" :label='tr("错误原因")' /></el-table>
      </template>
    </el-dialog>
    <el-dialog v-model="actionDialogVisible" :title="actionTitle"
      :width="actionKind === 'role' ? '680px' : actionKind === 'part' ? 'min(560px, 94vw)' : '520px'"
      :close-on-click-modal="actionKind !== 'part' || !actionSubmitting"
      :close-on-press-escape="actionKind !== 'part' || !actionSubmitting"
      :show-close="actionKind !== 'part' || !actionSubmitting" @closed="clearPartPhoto">
      <el-form v-if="actionKind === 'part'" label-width="100px">
        <el-form-item :label='tr("零部件 SN")'><el-input v-model="actionForm.partSn" :disabled="editingId !== null" /></el-form-item>
        <el-form-item :label='tr("零部件类型")'><el-select v-model="actionForm.partType" :disabled="editingId !== null"><el-option :label='tr("电机")' value="MOTOR" /><el-option :label='tr("电池")' value="BATTERY" /><el-option :label='tr("仪表")' value="DISPLAY" /></el-select></el-form-item>
        <el-form-item :label='tr("供应商")'><el-select v-model="actionForm.supplierId" clearable filterable :placeholder='tr("请选择供应商")'><el-option v-for="item in masterOptions.suppliers" :key="item.id" :label="`${item.name}（${item.code}）`" :value="item.id" /></el-select></el-form-item>
        <el-form-item :label='tr("批次号")'><el-input v-model="actionForm.batchNo" /></el-form-item>
        <el-form-item :label="tr('图片（选填）')">
          <PartPhotoEditor v-if="actionDialogVisible" v-model="partPhotoChange" :part-id="partHasPhoto ? editingId ?? undefined : undefined"
            :part-sn="String(actionForm.partSn || '')" :disabled="actionSubmitting" :server-error="partPhotoError" />
        </el-form-item>
        <el-form-item :label='tr("备注")'><el-input v-model="actionForm.remark" type="textarea" /></el-form-item>
      </el-form>
      <el-form v-else-if="actionKind === 'order'" label-width="100px">
        <el-form-item :label='tr("订单客户")'><el-select v-model="actionForm.customerId" filterable :placeholder='tr("请选择订单客户")'><el-option v-for="item in masterOptions.customers" :key="item.id" :label="`${item.name}（${item.code}）`" :value="item.id" /></el-select></el-form-item>
        <el-form-item :label='tr("所属客户")'><el-select v-model="actionForm.agentId" clearable filterable :placeholder='tr("可选的所属客户")'><el-option v-for="item in masterOptions.agents" :key="item.id" :label="`${item.name}（${item.code}）`" :value="item.id" /></el-select></el-form-item>
        <template v-if="editingId === null && domesticSkuCreationEnabled">
          <el-form-item :label='tr("订单 SKU")'>
            <el-select v-model="orderSkuChoice" filterable remote :remote-method="loadOrderSkuOptions"
              :placeholder='tr("搜索并添加 SKU")' @visible-change="$event && loadOrderSkuOptions()" @change="addOrderSku">
              <el-option v-for="sku in orderSkuOptions" :key="sku.skuId" :value="sku.skuId"
                :label="`${sku.skuCode} · ${sku.productName || sku.modelName}`"
                :disabled="orderSkuLines.some(line => line.skuId === sku.skuId)" />
            </el-select>
          </el-form-item>
          <el-form-item v-for="(line, index) in orderSkuLines" :key="line.skuId" :label="line.skuCode">
            <el-input-number v-model="line.quantity" :aria-label="line.skuCode + ' ' + tr('数量')" :min="1" :max="1000000" :precision="0" />
            <el-button link type="danger" @click="orderSkuLines.splice(index, 1)">{{ tr("移除") }}</el-button>
          </el-form-item>
          <el-form-item :label='tr("订单数量")'>{{ tr("{count} 个 SKU，共 {quantity} 台", { count: orderSkuLines.length, quantity: orderSkuTotal }) }}</el-form-item>
        </template>
        <template v-else>
          <el-form-item :label='tr("车型")'><el-select v-model="actionForm.modelId" filterable :placeholder='tr("请选择车型")'><el-option v-for="item in masterOptions.models" :key="item.id" :label="`${item.name}（${item.code}）`" :value="item.id" /></el-select></el-form-item>
          <el-form-item :label='tr("订单数量")'><el-input-number v-model="actionForm.orderQty" :min="1" /></el-form-item>
        </template>
        <el-form-item :label='tr("计划发货")'><el-date-picker v-model="actionForm.plannedShipDate" type="date" value-format="YYYY-MM-DD" /></el-form-item>
        <OrderTransportFields v-if="editingId === null" v-model:arrangement="newOrderTransport.arrangement" v-model:remark="newOrderTransport.remark" />
        <el-form-item :label='tr("备注")'><el-input v-model="actionForm.remark" type="textarea" /></el-form-item>
      </el-form>
      <el-form v-else-if="actionKind === 'user'" label-width="100px">
        <el-form-item :label='tr("用户名")'><el-input v-model="actionForm.code" autocomplete="username" :disabled="editingId !== null" /></el-form-item>
        <el-form-item v-if="editingId === null" :label='tr("初始密码")'><el-input v-model="actionForm.password" type="password" show-password autocomplete="new-password" /></el-form-item>
        <el-form-item :label='tr("姓名")'><el-input v-model="actionForm.displayName" /></el-form-item>
        <el-form-item :label='tr("账号类型")'>
          <el-select v-model="actionForm.userType" @change="changeUserAccountType">
            <el-option :label='tr("后台账号")' value="WEB_OPERATOR" />
            <el-option :label='tr("后台账号（管理员类型）")' value="WEB_ADMIN" />
            <el-option :label='tr("PDA操作员")' value="PDA_OPERATOR" />
            <el-option :label='tr("客户业务账号")' value="AGENT" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="actionForm.userType === 'AGENT'" :label='tr("所属客户")'><el-select v-model="actionForm.agentId" clearable filterable><el-option v-for="item in masterOptions.agents" :key="item.id" :label="`${item.name}（${item.code}）`" :value="item.id" /></el-select></el-form-item>
        <el-form-item :label='tr("角色")'>
          <el-select v-model="selectedRoleIds" multiple clearable filterable :placeholder='tr("选择岗位角色")'>
            <el-option v-for="item in userRoleOptions" :key="item.id" :label="`${item.roleName}（${item.roleCode}）`" :value="item.id" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="actionForm.userType !== 'AGENT'" :label='tr("工位")'>
          <el-select v-model="actionForm.workstationId" clearable filterable :placeholder='tr("选择岗位对应的工位")'>
            <el-option v-for="item in userWorkstationOptions" :key="item.id" :label="`${item.workstationName}（${item.workstationCode}）`" :value="item.id" />
          </el-select>
        </el-form-item>
      </el-form>
      <el-form v-else-if="actionKind === 'role'" label-width="100px">
        <el-form-item :label='tr("角色编码")'><el-input v-model="actionForm.roleCode" /></el-form-item>
        <el-form-item :label='tr("角色名称")'><el-input v-model="actionForm.roleName" /></el-form-item>
        <el-form-item :label='tr("功能权限")'><el-tree ref="permissionTreeRef" class="permission-tree" :data="permissionTreeData" node-key="id" show-checkbox default-expand-all :default-checked-keys="selectedPermissionIds" @check="handlePermissionTreeCheck"><template #default="{ data }"><span class="permission-tree-label"><strong>{{ tr(data.label) }}</strong><small v-if="data.permissionCode">{{ data.permissionCode }}</small></span></template></el-tree></el-form-item>
      </el-form>
      <el-form v-else-if="actionKind === 'workstation'" label-width="100px">
        <el-form-item :label='tr("工位编码")'><el-input v-model="actionForm.workstationCode" /></el-form-item>
        <el-form-item :label='tr("工位名称")'><el-input v-model="actionForm.workstationName" /></el-form-item>
        <el-form-item :label='tr("工位类型")'><el-select v-model="actionForm.workstationType"><el-option :label='tr("车架工位")' value="FRAME" /><el-option :label='tr("电机工位")' value="MOTOR" /><el-option :label='tr("电池工位")' value="BATTERY" /><el-option :label='tr("仪表工位")' value="DISPLAY" /><el-option :label='tr("车灯工位")' value="LIGHT" /><el-option :label='tr("总装工位")' value="ASSEMBLY" /><el-option :label='tr("入库")' value="STOCK_IN" /><el-option :label='tr("出库")' value="STOCK_OUT" /><el-option :label='tr("库存查询")' value="STOCK_LOOKUP" /><el-option :label='tr("返工")' value="REWORK" /></el-select></el-form-item>
      </el-form>
      <el-form v-else-if="actionKind === 'config'" label-width="100px">
        <el-form-item :label='tr("配置键")'><el-input v-model="actionForm.configKey" /></el-form-item>
        <el-form-item :label='tr("配置值")'><el-input v-model="actionForm.configValue" /></el-form-item>
        <el-form-item :label='tr("说明")'><el-input v-model="actionForm.remark" type="textarea" /></el-form-item>
      </el-form>
      <el-form v-else-if="actionKind === 'location'" label-width="100px">
        <el-form-item :label='tr("仓库")'><el-select v-model="actionForm.warehouseId" filterable :disabled="editingId !== null"><el-option v-for="item in masterOptions.warehouses" :key="item.id" :label="`${item.name}（${item.code}）`" :value="item.id" /></el-select></el-form-item>
        <el-form-item :label='tr("库位编码")'><el-input v-model="actionForm.code" /></el-form-item>
        <el-form-item :label='tr("库位名称")'><el-input v-model="actionForm.name" /></el-form-item>
      </el-form>
      <el-form v-else-if="actionKind === 'lock'" label-width="100px">
        <el-form-item v-if="!isAgentAccount" :label='tr("客户")'><el-select v-model="actionForm.agentId" filterable><el-option v-for="item in masterOptions.agents" :key="item.id" :label="`${item.name}（${item.code}）`" :value="item.id" /></el-select></el-form-item>
        <el-form-item :label='tr("车型")'><el-select v-model="actionForm.modelId" filterable><el-option v-for="item in masterOptions.models" :key="item.id" :label="`${item.name}（${item.code}）`" :value="item.id" /></el-select></el-form-item>
        <LockSkuPicker :key="actionLockVersion" v-model="actionLockSku" :model-id="Number(actionForm.modelId)" />
        <el-form-item :label='tr("锁定数量")'><el-input-number v-model="actionForm.lockQty" :min="1" :max="actionLockSku?.availableQty || 1" /></el-form-item>
        <el-form-item v-if="!isAgentAccount" :label='tr("有效期")'><el-date-picker v-model="actionForm.expireTime" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" /></el-form-item>
        <el-form-item :label='tr("备注")'><el-input v-model="actionForm.remark" type="textarea" /></el-form-item>
      </el-form>
      <el-form v-else-if="actionKind === 'rework'" label-width="100px">
        <el-form-item :label='tr("聚合码")'><el-input v-model="actionForm.code" :placeholder='tr("扫描或输入车辆聚合码")' /></el-form-item>
        <el-form-item :label='tr("更换类型")'><el-select v-model="actionForm.partType"><el-option :label='tr("电机")' value="MOTOR" /><el-option :label='tr("电池")' value="BATTERY" /><el-option :label='tr("仪表")' value="DISPLAY" /></el-select></el-form-item>
        <el-form-item :label='tr("新零部件 SN")'><el-input v-model="actionForm.newPartSn" /></el-form-item>
        <el-form-item :label='tr("返工原因")'><el-input v-model="actionForm.reason" type="textarea" /></el-form-item>
      </el-form>
      <el-form v-else-if="actionKind === 'intent'" label-width="100px">
        <el-form-item v-if="!isAgentAccount" :label='tr("客户")'><el-select v-model="actionForm.agentId" filterable><el-option v-for="item in masterOptions.agents" :key="item.id" :label="`${item.name}（${item.code}）`" :value="item.id" /></el-select></el-form-item>
        <el-form-item :label='tr("车型")'><el-select v-model="actionForm.modelId" filterable><el-option v-for="item in masterOptions.models" :key="item.id" :label="`${item.name}（${item.code}）`" :value="item.id" /></el-select></el-form-item>
        <el-form-item :label='tr("意向数量")'><el-input-number v-model="actionForm.orderQty" :min="1" /></el-form-item>
        <el-form-item :label='tr("有效期")'><el-date-picker v-model="actionForm.expireTime" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" /></el-form-item>
        <el-form-item :label='tr("备注")'><el-input v-model="actionForm.remark" type="textarea" /></el-form-item>
      </el-form>
      <el-form v-else label-width="100px">
        <el-form-item :label='tr("编码")'><el-input v-model="actionForm.code" /></el-form-item>
        <el-form-item :label='tr("名称")'><el-input v-model="actionForm.name" /></el-form-item>
        <el-form-item :label='tr("联系人")'><el-input v-model="actionForm.contactName" /></el-form-item>
        <el-form-item :label='tr("联系电话")'><el-input v-model="actionForm.contactPhone" /></el-form-item>
      </el-form>
      <template #footer><el-button :disabled="actionKind === 'part' && actionSubmitting" @click="actionDialogVisible = false">{{ tr("取消") }}</el-button><el-button type="primary" :loading="actionSubmitting" @click="submitPrimaryAction">{{ tr("保存") }}</el-button></template>
    </el-dialog>
    <el-dialog v-model="lockOrderVisible" :title='tr("锁定转单 · 选择销售去向")' width="min(800px, 96vw)" :close-on-click-modal="false">
      <p>{{ trInline("来源：") }}{{ lockOrderForm.batchNo || lockOrderForm.lockNo }}<template v-if="!hasBatchLockSelection && lockOrderForm.skuCode"> · {{ lockOrderForm.skuCode }}</template><template v-else-if="!hasBatchLockSelection"> · {{ lockOrderForm.modelName }} · {{ tr("剩余") }} {{ lockOrderForm.remaining }} {{ tr("台") }}</template></p>
      <div class="lock-sales-types" role="radiogroup" :aria-label='tr("转单去向")'>
        <button v-for="option in salesTypeOptions" :key="option.value" type="button" role="radio" :aria-checked="lockOrderForm.salesType === option.value" :class="{ active: lockOrderForm.salesType === option.value }"
          :disabled="option.value === 'DOMESTIC' && hasBatchLockSelection && !canMergeLockSources" @click="lockOrderForm.salesType = option.value">
          <strong>{{ tr(option.title) }}</strong><small>{{ tr(option.menu) }} {{ trInline("· 模板：") }}{{ option.template }}</small><span>{{ tr(option.description) }}</span>
        </button>
      </div>
      <el-form v-if="canSelectLockSources || choosingModelSku || lockOrderForm.salesType === 'DOMESTIC'" label-width="100px">
        <el-form-item :label='tr("客户")'><el-select v-model="lockOrderForm.customerId" :disabled="lockOrderForm.fixedCustomer" filterable><el-option v-for="customer in masterOptions.customers" :key="customer.id" :value="customer.id" :label="`${customer.code} · ${customer.name}`" /></el-select></el-form-item>
        <el-form-item v-if="lockOrderForm.customerRequirement" :label='tr("原单客户需求")'>
          <span style="white-space: pre-wrap">{{ lockOrderForm.customerRequirement }}</span>
        </el-form-item>
        <el-form-item v-if="choosingModelSku" :label='tr("商品规格")'>
          <el-select v-model="chosenModelSkuId" :aria-label='tr("商品规格")' :loading="modelSkuBusy" filterable
            :disabled="!modelSkuOptions.length" :placeholder='tr("选择该车型的 SKU")'>
            <el-option v-for="sku in modelSkuOptions" :key="sku.skuId" :value="sku.skuId"
              :label="[sku.skuCode, sku.productName, sku.specification, tr('可转 {count} 台', { count: sku.remainingQty })].filter(Boolean).join(' · ')" />
          </el-select>
          <div v-if="!modelSkuBusy && !modelSkuOptions.length" role="status">
            {{ modelSkuError || tr("该车型暂无有库存的 SKU，请核对该车型的入库规格。") }}
            <el-button link @click="loadModelSkuOptions">{{ tr("重新查询") }}</el-button>
          </div>
        </el-form-item>
        <template v-if="canSelectLockSources">
          <el-form-item v-if="!hasBatchLockSelection && !boundLockSku" :label='tr("锁定来源")'>
            <el-select v-model="lockSourceChoice" filterable remote :remote-method="loadLockSourceOptions"
              :placeholder='tr("添加同一订单客户、同一所属客户的锁定")' @visible-change="$event && loadLockSourceOptions()" @change="addLockSource">
              <el-option v-for="source in lockSourceOptions" :key="source.id" :value="source.id"
                :label="`${source.skuCode} · ${source.lockNo} · ${tr('剩余')} ${source.remaining} ${tr('台')}`"
                :disabled="selectedLockSources.some(selected => selected.id === source.id)" />
            </el-select>
          </el-form-item>
          <p v-if="hasBatchLockSelection">{{ tr("同一次预锁的 SKU 按预锁数量一起转入一个订单。") }}</p>
          <el-table :data="selectedLockSources" :empty-text='tr(hasBatchLockSelection ? "暂无可转出的预锁批次" : "请选择锁定来源")'>
            <el-table-column prop="skuCode" label="SKU" min-width="140" />
            <el-table-column prop="lockNo" :label='tr("锁定单号")' min-width="170" />
            <el-table-column :label='tr("可转数量")' width="100" prop="remaining" />
            <el-table-column :label='tr("本次转出")' width="140">
              <template #default="{ row }">
                <span v-if="hasBatchLockSelection || row.remaining === 1">{{ row.quantity }}</span>
                <el-input-number v-else v-model="row.quantity" :aria-label="row.lockNo + ' ' + tr('本次转出')" :min="1" :max="row.remaining" :precision="0" size="small" />
              </template>
            </el-table-column>
            <el-table-column v-if="!hasBatchLockSelection && !boundLockSku" width="65">
              <template #default="{ $index }"><el-button link type="danger" @click="selectedLockSources.splice($index, 1)">{{ tr("移除") }}</el-button></template>
            </el-table-column>
          </el-table>
        </template>
        <el-form-item v-else :label='tr("本单转出数量")'>
          <el-input-number v-model="lockOrderForm.quantity" :aria-label='tr("本单转出数量")'
            :min="1" :max="maxLockTransfer" :precision="0" />
          <div style="width: 100%">
            {{ tr("本单最多可转 {quantity} 台。", { quantity: maxLockTransfer }) }}
          </div>
        </el-form-item>
        <el-form-item v-if="lockOrderForm.salesType === 'DOMESTIC'" :label='tr("计划出库日")'><el-date-picker v-model="lockOrderForm.plannedShipDate" value-format="YYYY-MM-DD" /></el-form-item>
      </el-form>
      <template v-if="lockOrderForm.salesType === 'EUROPE'">
        <el-radio-group v-model="lockOrderForm.europeTradeType" :aria-label='tr("欧洲贸易类型")'><el-radio-button value="DOMESTIC">{{ tr("欧洲内销") }}</el-radio-button><el-radio-button value="EXPORT">{{ tr("欧洲外销") }}</el-radio-button></el-radio-group>
      </template>
      <template #footer>
        <div class="lock-order-footer">
          <strong v-if="lockOrderForm.salesType === 'DOMESTIC' && canMergeLockSources">
            {{ tr("生成 1 张内销订单 · {count} 个 SKU，共 {quantity} 台", { count: selectedLockSkuCount, quantity: lockSourceTotal }) }}
          </strong>
          <strong v-else-if="canSelectLockSources && validLockSources">
            {{ tr("{count} 个 SKU，共 {quantity} 台", { count: selectedLockSkuCount, quantity: lockSourceTotal }) }}
          </strong>
          <div>
            <el-button @click="lockOrderVisible = false">{{ tr("取消") }}</el-button>
            <el-button v-if="lockOrderForm.salesType === 'DOMESTIC'" type="primary" :loading="lockOrderSubmitting"
              :disabled="canMergeLockSources && !validLockSources" @click="submitLockOrder">{{ tr("创建内销订单") }}</el-button>
            <el-button v-else type="primary" :disabled="!lockOrderForm.salesType || !lockOrderForm.customerId || choosingModelSku && !validModelTransfer || canSelectLockSources && !validLockSources" @click="continueLockToPi">{{ lockOrderForm.salesType ? tr('前往生成 PI') : tr('请先选择去向') }}</el-button>
          </div>
        </div>
      </template>
    </el-dialog>
    <el-dialog v-model="agentAccessVisible" :title="tr('{value0} · 车型授权', { value0: agentAccessName })" width="620px">
      <p>{{ tr("选择允许该客户查看库存、锁定库存和提交采购意向的车型。清空后撤销全部车型授权；历史锁定仍可查看和释放。") }}</p>
      <el-select v-model="agentAccessModels" multiple filterable :placeholder='tr("选择授权车型")' style="width: 100%">
        <el-option v-for="model in agentAccessOptions" :key="model.id" :value="model.id" :label="`${model.code} · ${model.name}${model.status === 'ENABLED' ? '' : tr('（停用）')}`" :disabled="model.status !== 'ENABLED'" />
      </el-select>
      <template #footer><el-button @click="agentAccessVisible = false">{{ tr("取消") }}</el-button><el-button type="primary" :loading="agentAccessSaving" @click="saveAgentAccess">{{ tr("保存授权") }}</el-button></template>
    </el-dialog>
    <el-dialog v-model="linkedOrdersVisible" :title="tr('{value0} · 关联订单', { value0: linkedLockNo })" width="900px">
      <el-table :data="linkedOrders" v-loading="linkedOrdersLoading" :empty-text='tr("没有转换生成的订单")'>
        <RecordIdColumn />
        <el-table-column prop="orderNo" :label='tr("订单号")' min-width="190" />
        <el-table-column prop="customerName" :label='tr("客户")' />
        <el-table-column prop="orderQty" :label='tr("订单总台数")' />
        <el-table-column :label='tr("本锁定转入")' min-width="105"><template #default="{ row }">{{ row.sourceConvertedQty ?? '—' }}</template></el-table-column>
        <el-table-column prop="shippedQty" :label='tr("已发货")' />
        <el-table-column :label='tr("状态")'><template #default="scope">{{ tr(orderStateNames[scope.row.status] ?? scope.row.status) }}</template></el-table-column>
        <el-table-column :label='tr("占用状态")' min-width="185"><template #default="scope">{{ tr(reservationLabel(scope.row.reservationStatus, isAgentAccount)) }}</template></el-table-column>
        <el-table-column v-if="!isAgentAccount" :label='tr("占用截止")' min-width="210"><template #default="scope">{{ ['PAID_HELD','CREDIT_HELD'].includes(scope.row.reservationStatus) ? tr('待履约或人工关闭') : ['TIMED_ACTIVE', 'EXPIRED_REQUIRES_REACQUIRE'].includes(scope.row.reservationStatus) ? scope.row.reservationExpiresAt || '—' : '—' }}</template></el-table-column>
        <el-table-column :label='tr("操作")' width="100" fixed="right"><template #default="scope"><el-button link type="primary" @click="locateLinkedOrder(scope.row.orderNo)">{{ tr("查看订单") }}</el-button></template></el-table-column>
      </el-table>
      <el-pagination v-model:current-page="linkedOrdersPage" :page-size="20" :total="linkedOrdersTotal" layout="prev, pager, next, total" @current-change="loadLinkedOrders" />
    </el-dialog>
    <el-dialog v-model="detailDialogVisible" :title="detailTitle" width="680px">
      <div v-loading="detailLoading" class="detail-content">
        <RecordDetails v-if="Object.keys(detailData).length" :value="detailData" />
        <el-empty v-else :description='tr("暂无详情数据")' />
      </div>
      <template #footer>
        <el-button v-if="activeView === 'vehicles' && detailData.id" @click="downloadVehicleQr(false)">{{ tr("下载二维码") }}</el-button>
        <el-button v-if="activeView === 'vehicles' && detailData.id" type="primary" @click="downloadVehicleQr(true)">{{ tr("打印二维码") }}</el-button>
        <el-button v-if="activeView === 'vehicles' && detailData.id && canWriteActiveModule" type="warning" @click="regenerateVehicleQr">{{ tr("重新生成二维码") }}</el-button>
        <el-button @click="detailDialogVisible = false">{{ tr("关闭") }}</el-button>
      </template>
    </el-dialog>
    <AccountSettingsDialog v-model="accountSettingsVisible" v-model:current-password="currentPassword" v-model:new-password="newPassword" v-model:confirm-password="confirmPassword" :username="username" :role="userRoleLabel" :busy="passwordChanging" @submit="submitPasswordChange" />
    <el-dialog v-model="passwordChangeVisible" :title='tr("首次登录请修改密码")' width="460px" :close-on-click-modal="false" :show-close="false">
      <el-form label-width="110px">
        <el-form-item :label='tr("当前密码")'><el-input v-model="currentPassword" type="password" show-password autocomplete="current-password" /></el-form-item>
        <el-form-item :label='tr("新密码")'><el-input v-model="newPassword" type="password" show-password autocomplete="new-password" /></el-form-item>
        <el-form-item :label='tr("确认新密码")'><el-input v-model="confirmPassword" type="password" show-password autocomplete="new-password" /></el-form-item>
      </el-form>
      <template #footer><el-button type="primary" :loading="passwordChanging" @click="submitPasswordChange">{{ tr("更新密码") }}</el-button></template>
    </el-dialog>
    </template>
  </AppLayout>
  </el-config-provider>
</template>

<style scoped>
.lock-order-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  text-align: start;
}
.lock-order-footer > div { margin-inline-start: auto; }
.login-language { position: absolute; z-index: 3; top: max(.7rem, env(safe-area-inset-top)); right: max(1rem, env(safe-area-inset-right)); }
</style>
