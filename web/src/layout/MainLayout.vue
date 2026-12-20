<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessageBox, ElNotification } from 'element-plus'
import { Search, Fold, Expand, ArrowDown, Bell } from '@element-plus/icons-vue'
import { useUserStore } from '@/stores/user'
import { logout } from '@/api/auth'
import { getCustomerPage } from '@/api/customer'
import { getProductPage } from '@/api/product'
import { getOrderPage } from '@/api/trade'
import { getTradeDateInfo, type TradeDateInfo } from '@/api/system'
import { getUnreadAlertCount } from '@/api/monitor'
import { subscribeRealtimeSse, type SseSubscription } from '@/api/realtime'
import SidebarMenuItem, { type NavMenuItem } from './SidebarMenuItem.vue'
import logoUrl from '@/assets/logo.png'

const userStore = useUserStore()
const route = useRoute()
const router = useRouter()

const bizDate = computed(() => {
  const d = new Date()
  const y = d.getFullYear()
  const m = String(d.getMonth() + 1).padStart(2, '0')
  const day = String(d.getDate()).padStart(2, '0')
  return `${y}-${m}-${day}`
})

const tradeInfo = ref<TradeDateInfo | null>(null)
const unreadAlerts = ref({ openCount: 0, criticalCount: 0 })
let sseSub: SseSubscription | null = null

async function refreshAlertBadge() {
  if (!userStore.token) return
  try {
    const res = await getUnreadAlertCount()
    unreadAlerts.value = { openCount: Number(res.openCount || 0), criticalCount: Number(res.criticalCount || 0) }
  } catch {
    /* 忽略 */
  }
}

onMounted(() => {
  if (userStore.token) {
    getTradeDateInfo()
      .then((res) => {
        tradeInfo.value = res
      })
      .catch(() => {
        /* 忽略首屏瞬时未鉴权状态 */
      })
    refreshAlertBadge()
    sseSub = subscribeRealtimeSse({
      onEvent(ev) {
        if (ev.topic === 'ALERT' || ev.topic === 'RISK') {
          refreshAlertBadge()
          if (ev.severity === 'CRITICAL') {
            ElNotification({
              title: ev.title,
              message: ev.detail || ev.bizNo || '',
              type: 'error',
              duration: 5000,
              onClick: () => ev.targetPath && router.push(ev.targetPath),
            })
          }
        }
      },
    })
  }
})

onBeforeUnmount(() => {
  sseSub?.close()
})

/* ---------- 顶栏全局搜索：客户 / 产品 / 订单 分组结果，点击跳转对应页 ---------- */
interface SearchItem {
  value: string
  group: string
  label: string
  desc: string
  path: string
}

const searchKeyword = ref('')
const searchLoading = ref(false)
const searchItems = ref<SearchItem[]>([])

async function fetchSearch(keyword: string, cb: (results: SearchItem[]) => void) {
  searchKeyword.value = keyword
  const q = keyword?.trim()
  if (!q) {
    searchItems.value = []
    cb([])
    return
  }
  searchLoading.value = true
  try {
    const [cRes, pRes, oRes] = await Promise.allSettled([
      getCustomerPage({ pageNo: 1, pageSize: 5, keyword: q }),
      getProductPage({ pageNo: 1, pageSize: 5, keyword: q }),
      getOrderPage({ pageNo: 1, pageSize: 5, keyword: q }),
    ])
    const cList = cRes.status === 'fulfilled' ? cRes.value.list : []
    const pList = pRes.status === 'fulfilled' ? pRes.value.list : []
    const oList = oRes.status === 'fulfilled' ? oRes.value.list : []
    const items: SearchItem[] = [
      ...cList.map((x) => ({
        value: x.customerNo,
        group: '客户',
        label: x.name,
        desc: `${x.customerNo} · ${x.status === 1 ? '已冻结' : '正常'}`,
        path: '/customer',
      })),
      ...pList.map((x) => ({
        value: x.productCode,
        group: '产品',
        label: x.shortName || x.name,
        desc: `${x.productCode} · 净值 ${Number(x.nav).toFixed(4)}`,
        path: '/product',
      })),
      ...oList.map((x) => ({
        value: x.orderNo,
        group: '订单',
        label: x.orderNo,
        desc: `${x.customerName} · ${x.productName} · ${x.statusLabel}`,
        path: '/trade',
      })),
    ]
    searchItems.value = items
    cb(items)
  } catch {
    cb([])
  } finally {
    searchLoading.value = false
  }
}

function onSearchSelect(item: SearchItem) {
  router.push({ path: item.path, query: { keyword: item.value || searchKeyword.value } })
}

/** 递归过滤 D-目录 与 M-菜单，按钮权限不下沉到导航，且裁剪无可见子项的空目录 */
function filterNavTree(nodes: NavMenuItem[]): NavMenuItem[] {
  const result: NavMenuItem[] = []
  for (const m of nodes || []) {
    if (m.type !== 'D' && m.type !== 'M') continue
    const children = filterNavTree(m.children || [])
    if (m.type === 'D' && children.length === 0) continue
    result.push({ ...m, children })
  }
  return result
}

const navMenus = computed(() => filterNavTree(userStore.menus))

function collectLeafPaths(nodes: NavMenuItem[], out = new Set<string>()): Set<string> {
  for (const n of nodes) {
    if (n.type === 'M' && n.path) out.add(n.path)
    if (n.children?.length) collectLeafPaths(n.children, out)
  }
  return out
}

const activePath = computed(() => {
  const leaves = collectLeafPaths(navMenus.value)
  if (leaves.has(route.fullPath)) return route.fullPath
  if (route.path === '/settlement' && route.query.tab === 'redeem' && leaves.has('/settlement?tab=purchase')) {
    return '/settlement?tab=purchase'
  }
  return route.path
})

/* ---------- 侧边栏可收缩（状态持久化） ---------- */
const COLLAPSE_KEY = 'sam_sidebar_collapsed'
const sidebarCollapsed = ref(localStorage.getItem(COLLAPSE_KEY) === '1')

function toggleSidebar() {
  sidebarCollapsed.value = !sidebarCollapsed.value
  localStorage.setItem(COLLAPSE_KEY, sidebarCollapsed.value ? '1' : '0')
}

function onMenuSelect(path: string) {
  router.push(path)
}

async function onLogout() {
  await ElMessageBox.confirm('确定退出当前机构运营会话吗？', '安全退出', { type: 'warning' })
  sseSub?.close()
  try {
    await logout()
  } finally {
    userStore.clear()
    router.push('/login')
  }
}
</script>

<template>
  <div class="layout">
    <aside class="sidebar" :class="{ collapsed: sidebarCollapsed }">
      <div class="brand" :title="sidebarCollapsed ? '汇盈通 · SAM 资管核心' : ''">
        <div class="brand-logo"><img :src="logoUrl" alt="汇盈通" /></div>
        <div v-if="!sidebarCollapsed" class="brand-text">
          <div class="brand-name">汇盈通</div>
          <div class="brand-sub">SAM 机构运营台</div>
        </div>
        <button v-if="!sidebarCollapsed" class="collapse-btn" title="收起菜单" @click="toggleSidebar">
          <el-icon :size="15"><Fold /></el-icon>
        </button>
      </div>
      <button
        v-if="sidebarCollapsed"
        class="collapse-btn collapsed-toggle"
        title="展开菜单"
        @click="toggleSidebar"
      >
        <el-icon :size="15"><Expand /></el-icon>
      </button>
      <el-scrollbar class="menu-scroll">
        <el-menu
          :default-active="activePath"
          class="sidebar-menu"
          :collapse="sidebarCollapsed"
          :collapse-transition="false"
          unique-opened
          @select="onMenuSelect"
        >
          <SidebarMenuItem v-for="menu in navMenus" :key="menu.id" :item="menu" />
        </el-menu>
      </el-scrollbar>
      <div v-if="!sidebarCollapsed" class="sidebar-foot">
        <span class="sys-dot" />
        <span>TA / 清算核心就绪</span>
      </div>
    </aside>

    <div class="main-wrap">
      <header class="topbar">
        <div class="topbar-left">
          <div class="topbar-title">{{ route.meta.title || '' }}</div>
          <span class="biz-date-chip mono">
            <template v-if="tradeInfo">
              {{ tradeInfo.tradingDay ? `营业日 ${tradeInfo.applyDate} · 开市` : `自然日 ${tradeInfo.baseDate || bizDate} · 休市（顺延 ${tradeInfo.applyDate}）` }}
            </template>
            <template v-else>
              营业日 {{ bizDate }}
            </template>
          </span>
        </div>
        <div class="topbar-search">
          <el-autocomplete
            v-model="searchKeyword"
            :fetch-suggestions="fetchSearch"
            placeholder="检索客户号 / 产品代码 / 交易订单号"
            :trigger-on-focus="false"
            :teleported="false"
            :prefix-icon="Search"
            clearable
            size="default"
            class="search-input"
            @select="(item: Record<string, any>) => onSearchSelect(item as SearchItem)"
          >
            <template #default="{ item }">
              <div class="search-item">
                <span class="search-group">{{ (item as SearchItem).group }}</span>
                <span class="search-label">{{ (item as SearchItem).label }}</span>
                <span class="search-desc">{{ (item as SearchItem).desc }}</span>
              </div>
            </template>
          </el-autocomplete>
        </div>
        <div class="topbar-right">
          <button
            v-if="userStore.hasPerm('monitor:intraday:view')"
            type="button"
            class="pwd-warn-chip"
            :class="{ danger: unreadAlerts.criticalCount > 0 }"
            title="前往盘中异常监控与告警中心"
            @click="router.push('/monitor')"
          >
            <el-icon style="vertical-align: -2px; margin-right: 3px"><Bell /></el-icon>
            {{ unreadAlerts.openCount > 0 ? `告警 ${unreadAlerts.openCount}` : '盘中监控' }}
          </button>
          <button
            v-if="userStore.passwordExpired || userStore.passwordExpiringSoon"
            type="button"
            class="pwd-warn-chip"
            :class="{ danger: userStore.passwordExpired }"
            @click="router.push('/profile')"
          >
            {{
              userStore.passwordExpired
                ? '密码需修改'
                : `密码 ${userStore.passwordExpireDaysLeft ?? 0} 天后过期`
            }}
          </button>
          <el-dropdown>
            <span class="user-chip">
              <span class="user-avatar">{{ userStore.nickname?.slice(0, 1) || '管' }}</span>
              <span class="user-meta">
                <span class="user-name">{{ userStore.nickname || userStore.username }}</span>
                <span class="user-role">{{ userStore.username }}</span>
              </span>
              <el-icon :size="12" class="user-arrow"><ArrowDown /></el-icon>
            </span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item @click="router.push('/profile')">个人中心 · 安全设置</el-dropdown-item>
                <el-dropdown-item divided @click="onLogout">退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>
      <main class="content">
        <router-view />
      </main>
    </div>
  </div>
</template>

<style scoped>
.layout {
  display: flex;
  height: 100vh;
  overflow: hidden;
}

.sidebar {
  width: var(--sidebar-w);
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  transition: width 0.18s ease;
  background: linear-gradient(180deg, var(--nav-bg) 0%, var(--nav-bg-end) 100%);
  border-right: 1px solid var(--nav-border);
  color: var(--nav-text);
}

.sidebar.collapsed {
  width: 56px;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  height: var(--topbar-h);
  padding: 0 14px;
  border-bottom: 1px solid var(--nav-border);
  flex-shrink: 0;
}

.sidebar.collapsed .brand {
  justify-content: center;
  padding: 0 8px;
}

.brand-logo {
  width: 32px;
  height: 32px;
  border-radius: 5px;
  overflow: hidden;
  flex-shrink: 0;
  border: 1px solid rgba(212, 155, 53, 0.45);
}

.brand-logo img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  transform: scale(1.35);
}

.brand-name {
  font-size: 14px;
  font-weight: 700;
  letter-spacing: 1px;
  color: #f8fafc;
  line-height: 1.2;
}

.brand-sub {
  font-size: 10px;
  color: var(--nav-text-muted);
  letter-spacing: 0.4px;
  margin-top: 2px;
}

.collapse-btn {
  margin-left: auto;
  width: 26px;
  height: 26px;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  background: transparent;
  border: none;
  color: var(--nav-text-muted);
  border-radius: 4px;
  cursor: pointer;
}

.collapse-btn:hover {
  background: var(--nav-hover-bg);
  color: #f8fafc;
}

.sidebar.collapsed .collapse-btn.collapsed-toggle {
  margin: 6px auto 2px;
  width: 36px;
  height: 28px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.menu-scroll {
  flex: 1;
  padding: 8px 0;
}

.sidebar-menu {
  background: transparent;
  border-right: none;
  --el-menu-bg-color: transparent;
  --el-menu-text-color: var(--nav-text);
  --el-menu-hover-bg-color: var(--nav-hover-bg);
  --el-menu-active-color: #ffffff;
  --el-menu-hover-text-color: #ffffff;
  --el-menu-base-level-padding: 14px;
  --el-menu-level-padding: 14px;
}

.sidebar-menu :deep(.el-sub-menu .el-sub-menu__title) {
  font-size: 12.5px;
  height: 34px;
  line-height: 34px;
}

.sidebar-menu :deep(.el-sub-menu .el-sub-menu .el-menu-item) {
  font-size: 12.5px;
  height: 34px;
  line-height: 34px;
}

.sidebar.collapsed .sidebar-menu {
  --el-menu-icon-width: 20px;
  --el-menu-base-level-padding: 18px;
}

.sidebar-menu :deep(.el-menu-item),
.sidebar-menu :deep(.el-sub-menu__title) {
  position: relative;
  margin: 2px 8px;
  width: calc(100% - 16px);
  box-sizing: border-box;
  border-radius: 4px;
  height: 38px;
  line-height: 38px;
  font-size: 13px;
  border: 1px solid transparent;
}

.sidebar-menu :deep(.el-sub-menu__title) {
  padding-right: 30px !important;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.sidebar-menu :deep(.el-sub-menu__title .el-sub-menu__icon-arrow) {
  position: absolute;
  top: 50%;
  right: 10px;
  width: 12px;
  height: 12px;
  margin-top: -6px;
  font-size: 12px;
  pointer-events: none;
}

.sidebar-menu :deep(.el-sub-menu > .el-menu) {
  overflow: hidden;
}

.sidebar-menu :deep(.el-menu-item .el-icon),
.sidebar-menu :deep(.el-sub-menu__title .el-icon) {
  color: var(--nav-text-muted);
  transition: color 0.15s;
}

.sidebar-menu :deep(.el-menu-item:hover .el-icon),
.sidebar-menu :deep(.el-sub-menu__title:hover .el-icon) {
  color: #ffffff;
}

.sidebar-menu :deep(.el-menu-item.is-active) {
  background: var(--nav-active-bg);
  border-color: var(--nav-active-border);
  color: #ffffff;
  font-weight: 600;
}

.sidebar-menu :deep(.el-menu-item.is-active .el-icon) {
  color: var(--nav-active-accent);
}

.sidebar-menu :deep(.el-menu-item.is-active)::before {
  content: '';
  position: absolute;
  left: -1px;
  top: 6px;
  bottom: 6px;
  width: 3px;
  border-radius: 0 2px 2px 0;
  background: var(--nav-active-accent);
}

.sidebar.collapsed .sidebar-menu :deep(.el-menu-item),
.sidebar.collapsed .sidebar-menu :deep(.el-sub-menu__title) {
  margin: 2px 8px;
  width: calc(100% - 16px);
  padding-left: 10px;
  padding-right: 10px;
}

.sidebar-foot {
  padding: 10px 14px;
  border-top: 1px solid var(--nav-border);
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 11px;
  color: var(--nav-text-muted);
}

.sys-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #22c55e;
  flex-shrink: 0;
}

.main-wrap {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.topbar {
  height: var(--topbar-h);
  flex-shrink: 0;
  background: var(--surface);
  border-bottom: 1px solid var(--border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 var(--page-pad);
  gap: 16px;
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}

.topbar-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--text-1);
}

.biz-date-chip {
  font-size: 11px;
  color: var(--text-2);
  background: var(--surface-2);
  border: 1px solid var(--border);
  padding: 2px 8px;
  border-radius: 3px;
}

.topbar-search {
  flex: 1;
  max-width: 360px;
  margin-left: auto;
}

.search-input {
  width: 100%;
}

.search-item {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
}

.search-group {
  flex-shrink: 0;
  padding: 1px 6px;
  border-radius: 3px;
  background: var(--info-bg);
  color: var(--blue-600);
  font-size: 10.5px;
  font-weight: 500;
}

.search-label {
  color: var(--text-1);
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.search-desc {
  color: var(--text-3);
  font-size: 11px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  margin-left: auto;
}

.topbar-right {
  display: flex;
  align-items: center;
  gap: 10px;
}

.pwd-warn-chip {
  font-size: 11px;
  font-weight: 500;
  padding: 3px 8px;
  border-radius: 4px;
  border: 1px solid rgba(180, 83, 9, 0.3);
  background: var(--warn-bg);
  color: var(--warn);
  cursor: pointer;
}

.pwd-warn-chip.danger {
  border-color: rgba(185, 28, 28, 0.3);
  background: rgba(254, 226, 226, 0.65);
  color: #b91c1c;
}

.user-chip {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  outline: none;
  padding: 3px 6px;
  border-radius: 4px;
}

.user-chip:hover {
  background: var(--surface-2);
}

.user-avatar {
  width: 26px;
  height: 26px;
  border-radius: 4px;
  background: var(--ink-800);
  color: #f8fafc;
  display: grid;
  place-items: center;
  font-size: 12px;
  font-weight: 600;
  border: 1px solid rgba(198, 139, 44, 0.4);
}

.user-meta {
  display: flex;
  flex-direction: column;
  line-height: 1.15;
}

.user-name {
  color: var(--text-1);
  font-size: 12.5px;
  font-weight: 600;
}

.user-role {
  color: var(--text-3);
  font-size: 10.5px;
}

.user-arrow {
  color: var(--text-3);
}

.content {
  flex: 1;
  overflow: auto;
  padding: var(--page-pad);
}
</style>

<!-- 非作用域样式：收缩态子菜单弹层被 Element Plus 传送至 body -->
<style>
.el-menu--vertical .el-menu--popup {
  background: var(--nav-bg);
  border: 1px solid var(--nav-border);
  border-radius: 6px;
  padding: 4px;
  min-width: 148px;
}

.el-menu--vertical .el-menu--popup .el-menu-item {
  color: var(--nav-text);
  border-radius: 4px;
  height: 36px;
  line-height: 36px;
}

.el-menu--vertical .el-menu--popup .el-menu-item:hover,
.el-menu--vertical .el-menu--popup .el-menu-item.is-active {
  background: var(--nav-active-bg);
  color: #ffffff;
}
</style>
