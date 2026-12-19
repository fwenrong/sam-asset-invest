<script setup lang="ts">
export interface NavMenuItem {
  id: string
  name: string
  type: 'D' | 'M' | 'B'
  path?: string
  icon?: string
  children?: NavMenuItem[]
}

defineProps<{
  item: NavMenuItem
}>()
</script>

<template>
  <el-sub-menu
    v-if="item.children && item.children.length > 0"
    :index="item.path || `dir-${item.id}`"
  >
    <template #title>
      <el-icon v-if="item.icon"><component :is="item.icon" /></el-icon>
      <span>{{ item.name }}</span>
    </template>
    <SidebarMenuItem
      v-for="child in item.children"
      :key="child.id"
      :item="child"
    />
  </el-sub-menu>
  <el-menu-item
    v-else-if="item.type === 'M' && item.path"
    :index="item.path"
  >
    <el-icon v-if="item.icon"><component :is="item.icon" /></el-icon>
    <template #title>{{ item.name }}</template>
  </el-menu-item>
</template>
