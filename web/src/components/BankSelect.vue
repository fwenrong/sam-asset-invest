<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { getBankBranches, getBankHeads, type BankBranchOpt, type BankHead } from '@/api/bank'

/**
 * 开户行级联模糊下拉：先选总行（法人机构）→ 再选分行/网点（选填）。
 * 只选总行时即以总行信息作为开户行；选中分行则以分行信息为准。
 * v-model:bank-no / v-model:bank-name 双向绑定开户行联行号与名称。
 */
const props = defineProps<{
  bankNo?: string
  bankName?: string
  headPlaceholder?: string
  branchPlaceholder?: string
}>()

const emit = defineEmits<{
  (e: 'update:bankNo', value: string): void
  (e: 'update:bankName', value: string): void
}>()

const headLoading = ref(false)
const branchLoading = ref(false)
const headOptions = ref<BankHead[]>([])
const branchOptions = ref<BankBranchOpt[]>([])
const selectedHead = ref<string>('')
const selectedBranch = ref<string>('')

async function loadHeads(keyword: string) {
  headLoading.value = true
  try {
    const list = await getBankHeads(keyword || '')
    // 编辑回显：当前值不在结果中时预置一个选项，保证显示
    if (props.bankNo && props.bankName && !list.some((h) => h.bankNo === props.bankNo)) {
      list.unshift({ bankNo: props.bankNo, bankName: props.bankName, bankCode: '' })
    }
    headOptions.value = list
  } finally {
    headLoading.value = false
  }
}

function loadBranches(keyword: string) {
  const head = headOptions.value.find((h) => h.bankNo === selectedHead.value)
  if (!head) return Promise.resolve()
  branchLoading.value = true
  return getBankBranches(head.bankNo, keyword || '')
    .then((list) => {
      branchOptions.value = list
    })
    .finally(() => {
      branchLoading.value = false
    })
}

function onHeadChange(no: string) {
  selectedHead.value = no
  selectedBranch.value = ''
  branchOptions.value = []
  const head = headOptions.value.find((h) => h.bankNo === no)
  if (head) {
    emit('update:bankNo', head.bankNo)
    emit('update:bankName', head.bankName)
    loadBranches('')
  } else {
    // 清空总行：清空开户行
    emit('update:bankNo', '')
    emit('update:bankName', '')
  }
}

function onBranchChange(no: string) {
  selectedBranch.value = no
  if (!no) {
    // 清空分支：回退为总行信息
    const head = headOptions.value.find((h) => h.bankNo === selectedHead.value)
    if (head) {
      emit('update:bankNo', head.bankNo)
      emit('update:bankName', head.bankName)
    }
    return
  }
  const branch = branchOptions.value.find((b) => b.bankNo === no)
  if (branch) {
    emit('update:bankNo', branch.bankNo)
    emit('update:bankName', branch.bankName)
  }
}

async function syncFromProps() {
  const no = props.bankNo?.trim() || ''
  if (!no) {
    selectedHead.value = ''
    selectedBranch.value = ''
    branchOptions.value = []
    return
  }
  if (no === selectedBranch.value || (!selectedBranch.value && no === selectedHead.value)) {
    return
  }
  if (headOptions.value.length === 0) {
    await loadHeads('')
  }
  if (!headOptions.value.some((h) => h.bankNo === no)) {
    headOptions.value = [
      { bankNo: no, bankName: props.bankName?.trim() || no, bankCode: '' },
      ...headOptions.value,
    ]
  }
  selectedHead.value = no
  selectedBranch.value = ''
  branchOptions.value = []
}

watch(
  () => [props.bankNo, props.bankName],
  () => {
    void syncFromProps()
  },
)

onMounted(async () => {
  await loadHeads('')
  await syncFromProps()
})
</script>

<template>
  <div class="bank-select">
    <el-select
      v-model="selectedHead"
      filterable
      remote
      clearable
      reserve-keyword
      :remote-method="loadHeads"
      :loading="headLoading"
      :placeholder="headPlaceholder || '搜索总行，如：工商'"
      no-data-text="输入关键字搜索"
      class="head-select"
      @change="onHeadChange"
      @focus="headOptions.length === 0 && loadHeads('')"
    >
      <el-option v-for="h in headOptions" :key="h.bankNo" :label="h.bankName" :value="h.bankNo" />
    </el-select>
    <el-select
      v-model="selectedBranch"
      filterable
      remote
      clearable
      reserve-keyword
      :remote-method="loadBranches"
      :loading="branchLoading"
      :placeholder="branchPlaceholder || '搜索分行/网点（选填）'"
      :disabled="!selectedHead"
      no-data-text="输入关键字搜索"
      class="branch-select"
      @change="onBranchChange"
      @focus="selectedHead && branchOptions.length === 0 && loadBranches('')"
    >
      <el-option v-for="b in branchOptions" :key="b.bankNo" :label="b.bankName" :value="b.bankNo" />
    </el-select>
  </div>
</template>

<style scoped>
.bank-select {
  display: flex;
  flex-direction: column;
  gap: 8px;
  width: 100%;
}

.head-select,
.branch-select {
  width: 100%;
}
</style>
