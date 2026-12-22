import { createRouter, createWebHistory } from 'vue-router'
import { useUserStore } from '@/stores/user'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/login',
      name: 'Login',
      component: () => import('@/views/login/index.vue'),
      meta: { title: '登录' },
    },
    {
      path: '/',
      component: () => import('@/layout/MainLayout.vue'),
      redirect: '/dashboard',
      children: [
        {
          path: 'dashboard',
          name: 'Dashboard',
          component: () => import('@/views/dashboard/index.vue'),
          meta: { title: '工作台' },
        },
        {
          path: 'dashboard/nav-trend',
          name: 'DashboardNavTrend',
          component: () => import('@/views/dashboard/nav-trend.vue'),
          meta: { title: '净值走势查询' },
        },
        // 业务页面：M1 主数据已实现，其余按里程碑逐个替换占位页
        {
          path: 'customer',
          component: () => import('@/views/customer/index.vue'),
          meta: { title: '客户管理' },
        },
        {
          path: 'product',
          component: () => import('@/views/product/index.vue'),
          meta: { title: '产品管理' },
        },
        {
          path: 'exchange',
          component: () => import('@/views/exchange/index.vue'),
          meta: { title: '场内证券与市场规则' },
        },
        {
          path: 'trade',
          component: () => import('@/views/trade/index.vue'),
          meta: { title: '交易管理' },
        },
        {
          path: 'aip',
          component: () => import('@/views/aip/index.vue'),
          meta: { title: '定投计划' },
        },
        {
          path: 'holding',
          component: () => import('@/views/holding/index.vue'),
          meta: { title: '持仓查询' },
        },
        {
          path: 'settlement',
          component: () => import('@/views/settlement/index.vue'),
          meta: { title: '资金清算' },
        },
        {
          path: 'dividend',
          component: () => import('@/views/dividend/index.vue'),
          meta: { title: '分红管理' },
        },
        {
          path: 'ta',
          component: () => import('@/views/ta/index.vue'),
          meta: { title: '份额登记' },
        },
        {
          path: 'monitor',
          component: () => import('@/views/monitor/index.vue'),
          meta: { title: '盘中监控台' },
        },
        {
          path: 'export',
          component: () => import('@/views/export/index.vue'),
          meta: { title: '对账单与凭证导出' },
        },
        {
          path: 'aml',
          component: () => import('@/views/aml/index.vue'),
          meta: { title: '反洗钱监管报送' },
        },
        {
          path: 'system/user',
          component: () => import('@/views/system/user/index.vue'),
          meta: { title: '用户管理' },
        },
        {
          path: 'system/role',
          component: () => import('@/views/system/role/index.vue'),
          meta: { title: '角色管理' },
        },
        {
          path: 'system/menu',
          component: () => import('@/views/system/menu/index.vue'),
          meta: { title: '菜单管理' },
        },
        {
          path: 'system/dict',
          component: () => import('@/views/system/dict/index.vue'),
          meta: { title: '数据字典' },
        },
        {
          path: 'system/calendar',
          component: () => import('@/views/system/calendar/index.vue'),
          meta: { title: '交易日历' },
        },
        {
          path: 'system/oper-log',
          component: () => import('@/views/system/oper-log/index.vue'),
          meta: { title: '操作日志' },
        },
        {
          path: 'system/approval',
          component: () => import('@/views/system/approval/index.vue'),
          meta: { title: '双人复核中心' },
        },
        {
          path: 'system/risk-control',
          component: () => import('@/views/system/risk-control/index.vue'),
          meta: { title: '风控规则与黑名单' },
        },
        {
          path: 'system/books',
          component: () => import('@/views/system/books/index.vue'),
          meta: { title: '多法人账套管理' },
        },
        {
          path: 'profile',
          component: () => import('@/views/profile/index.vue'),
          meta: { title: '个人中心' },
        },
      ],
    },
    {
      path: '/:pathMatch(.*)*',
      redirect: '/dashboard',
    },
  ],
})

router.beforeEach(async (to) => {
  const userStore = useUserStore()
  if (to.path === '/login') {
    return true
  }
  if (!userStore.token) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  // 进入首个业务页面前拉取权限信息（刷新后 store 丢失）
  if (userStore.menus.length === 0) {
    try {
      await userStore.loadPermissionInfo()
    } catch {
      return { path: '/login' }
    }
  }
  return true
})

router.afterEach((to) => {
  document.title = to.meta.title ? `${to.meta.title} · 汇盈通` : '汇盈通 · 投资交易管理系统'
})

// 路由异步组件加载失败（如动态 import 网络异常）必须显式记录，避免导航静默中断
router.onError((error) => {
  console.error('[router error]', error)
})

export default router
