<script setup lang="ts">
import { useRoute } from 'vue-router'

const route = useRoute()
</script>

<template>
  <div class="card coming-soon">
    <el-empty :description="`${route.meta.title} 模块按里程碑计划实现中`">
      <template #image>
        <el-icon :size="56" color="#2E6BFF"><Tickets /></el-icon>
      </template>
      <el-tag type="info">开发路线：M1 主数据 → M2 交易核心 → M3 清算 → M4 登记/持仓 → M5 分红 → M6 工作台</el-tag>
    </el-empty>
  </div>
</template>

<style scoped>
.coming-soon {
  padding: 80px 0;
  display: flex;
  justify-content: center;
}
</style>
