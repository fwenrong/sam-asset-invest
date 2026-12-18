/**
 * 金额工具：后端金额一律以"分"（Long，JSON 传输为字符串）存储与传输，
 * 前端展示与输入一律为"元"。本文件是分↔元转换的唯一入口。
 *
 * 设计规约见 AGENTS.md 代码约定 1：
 * - 金额字段（amount/fee/balance/scale/marketValue/profit/totalBalance 等）→ 分
 * - 份额/净值/每份额分红/费率为"单位值"，不参与本转换（保持原有格式化）
 */

/** 千分位分组 */
function groupThousand(intPart: string): string {
  return intPart.replace(/\B(?=(\d{3})+(?!\d))/g, ',');
}

/**
 * 分 → 元展示串（千分位 + 固定 2 位小数），如 "123456" → "1,234.56"。
 * 空值按 0 处理。
 */
export function fenToYuan(fen: string | number | null | undefined): string {
  const value = Number(fen ?? 0);
  const safe = Number.isFinite(value) ? value : 0;
  const sign = safe < 0 ? '-' : '';
  const cents = Math.round(Math.abs(safe));
  return `${sign}${groupThousand(String(Math.floor(cents / 100)))}.${String(cents % 100).padStart(2, '0')}`;
}

/** 分 → 元数值（用于 ECharts 等需要 number 的场景） */
export function fenToYuanNumber(fen: string | number | null | undefined): number {
  const value = Number(fen ?? 0);
  return (Number.isFinite(value) ? value : 0) / 100;
}

/**
 * 元 → 分（四舍五入到分）。用于表单提交：页面输入元，传输存分。
 * 自动剔除千分位逗号，避免展示格式化串回填表单后转为 NaN/0。
 */
export function yuanToFen(yuan: number | string | null | undefined): number {
  const normalized = typeof yuan === 'string' ? yuan.replace(/,/g, '').trim() : (yuan ?? 0);
  const value = Number(normalized || 0);
  return Math.round((Number.isFinite(value) ? value : 0) * 100);
}
