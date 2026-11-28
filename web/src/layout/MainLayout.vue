<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import { useUserStore } from '@/stores/user'
import { logout } from '@/api/auth'
import { getCustomerPage } from '@/api/customer'
import { getProductPage } from '@/api/product'
import { getOrderPage } from '@/api/trade'

const userStore = useUserStore()
const route = useRoute()
const router = useRouter()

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
  if (!keyword || keyword.trim().length === 0) {
    searchItems.value = []
    cb([])
    return
  }
  searchLoading.value = true
  try {
    const [c, p, o] = await Promise.all([
      getCustomerPage({ pageNo: 1, pageSize: 5, keyword }),
      getProductPage({ pageNo: 1, pageSize: 5, keyword }),
      getOrderPage({ pageNo: 1, pageSize: 5, keyword }),
    ])
    const items: SearchItem[] = [
      ...c.list.map((x) => ({
        value: `c-${x.id}`,
        group: '客户',
        label: x.name,
        desc: `${x.customerNo} · ${x.status === 1 ? '已冻结' : '正常'}`,
        path: '/customer',
      })),
      ...p.list.map((x) => ({
        value: `p-${x.id}`,
        group: '产品',
        label: x.shortName || x.name,
        desc: `${x.productCode} · 净值 ${Number(x.nav).toFixed(4)}`,
        path: '/product',
      })),
      ...o.list.map((x) => ({
        value: `o-${x.id}`,
        group: '订单',
        label: x.orderNo,
        desc: `${x.customerName} · ${x.productName} · ${x.statusLabel}`,
        path: '/trade',
      })),
    ]
    searchItems.value = items
    cb(items)
  } finally {
    searchLoading.value = false
  }
}

function onSearchSelect(item: SearchItem) {
  router.push({ path: item.path, query: { keyword: searchKeyword.value } })
}

/** 仅渲染 D-目录 与 M-菜单，按钮权限不下沉到导航 */
const navMenus = computed(() =>
  userStore.menus
    .filter((m) => m.type === 'D' || m.type === 'M')
    .map((m) => ({ ...m, children: (m.children || []).filter((c) => c.type === 'M' || c.type === 'D') })),
)

const activePath = computed(() => route.path)

function onMenuSelect(path: string) {
  router.push(path)
}

async function onLogout() {
  await ElMessageBox.confirm('确定退出登录吗？', '提示', { type: 'warning' })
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
    <aside class="sidebar">
      <div class="brand">
        <div class="brand-logo">汇</div>
        <div class="brand-text">
          <div class="brand-name">汇盈通</div>
          <div class="brand-sub">投资交易管理系统</div>
        </div>
      </div>
      <el-scrollbar>
        <el-menu :default-active="activePath" class="sidebar-menu" @select="onMenuSelect">
          <template v-for="menu in navMenus" :key="menu.id">
            <el-sub-menu v-if="menu.children && menu.children.length > 0" :index="menu.path!">
              <template #title>
                <el-icon v-if="menu.icon"><component :is="menu.icon" /></el-icon>
                <span>{{ menu.name }}</span>
              </template>
              <el-menu-item v-for="child in menu.children" :key="child.id" :index="child.path!">
                {{ child.name }}
              </el-menu-item>
            </el-sub-menu>
            <el-menu-item v-else :index="menu.path!">
              <el-icon v-if="menu.icon"><component :is="menu.icon" /></el-icon>
              <span>{{ menu.name }}</span>
            </el-menu-item>
          </template>
        </el-menu>
      </el-scrollbar>
      <div class="sidebar-footer">演示数据 · 虚构主体</div>
    </aside>

    <div class="main-wrap">
      <header class="topbar">
        <div class="topbar-title">{{ route.meta.title || '' }}</div>
        <div class="topbar-search">
          <el-autocomplete
            v-model="searchKeyword"
            :fetch-suggestions="fetchSearch"
            placeholder="全局搜索：客户 / 产品 / 订单"
            :trigger-on-focus="false"
            :prefix-icon="Search"
            clearable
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
          <el-dropdown>
            <span class="user-chip">
              <el-avatar :size="28" class="user-avatar">{{ userStore.nickname?.slice(0, 1) || '用' }}</el-avatar>
              <span class="user-name">{{ userStore.nickname || userStore.username }}</span>
              <el-icon><ArrowDown /></el-icon>
            </span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item @click="onLogout">退出登录</el-dropdown-item>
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
  background: radial-gradient(120% 60% at 0% 0%, rgba(46, 107, 255, 0.14), transparent 60%),
    linear-gradient(180deg, var(--ink-900), var(--ink-800));
  color: #e6ecf5;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 16px 18px;
}

.brand-logo {
  width: 34px;
  height: 34px;
  border-radius: 9px;
  display: grid;
  place-items: center;
  font-weight: 700;
  font-size: 16px;
  color: #fff;
  background: linear-gradient(135deg, var(--blue-600), var(--blue-700));
}

.brand-name {
  font-size: 15px;
  font-weight: 700;
  letter-spacing: 1px;
}

.brand-sub {
  font-size: 10.5px;
  color: rgba(230, 236, 245, 0.55);
  margin-top: 1px;
}

.sidebar-menu {
  background: transparent;
  border-right: none;
  --el-menu-bg-color: transparent;
  --el-menu-text-color: rgba(230, 236, 245, 0.78);
  --el-menu-hover-bg-color: rgba(46, 107, 255, 0.18);
  --el-menu-active-color: #ffffff;
  --el-menu-hover-text-color: #ffffff;
}

.sidebar-menu :deep(.el-menu-item.is-active) {
  background: linear-gradient(90deg, rgba(46, 107, 255, 0.85), rgba(30, 86, 232, 0.55));
  color: #fff;
  border-radius: 8px;
  margin: 2px 10px;
  width: calc(100% - 20px);
}

.sidebar-menu :deep(.el-menu-item),
.sidebar-menu :deep(.el-sub-menu__title) {
  margin: 2px 10px;
  width: calc(100% - 20px);
  border-radius: 8px;
  height: 42px;
  line-height: 42px;
}

.sidebar-footer {
  padding: 12px 18px;
  font-size: 10.5px;
  color: rgba(230, 236, 245, 0.35);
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
}

.topbar-title {
  font-size: 16px;
  font-weight: 600;
  color: var(--text-1);
}

.topbar-search {
  flex: 1;
  max-width: 380px;
  margin: 0 24px;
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
  padding: 1px 7px;
  border-radius: 5px;
  background: var(--info-bg);
  color: var(--blue-600);
  font-size: 10.5px;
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

.user-chip {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  outline: none;
}

.user-avatar {
  background: linear-gradient(135deg, var(--blue-600), var(--blue-700));
  color: #fff;
  font-size: 13px;
}

.user-name {
  color: var(--text-1);
  font-size: 13px;
}

.content {
  flex: 1;
  overflow: auto;
  padding: var(--page-pad);
}
</style>

