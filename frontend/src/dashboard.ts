type Counts = Record<string, number>
export type Snapshot = {
  merchantId: string
  asOf: string
  orders: Counts
  payments: Counts
  settlements: Counts
  reservedUnits: string
  shortageCount: number
}

function count(value: number) {
  return Number.isSafeInteger(value) && value >= 0
}

export function total(counts: Counts): number {
  if (!counts || typeof counts !== 'object' || Array.isArray(counts)) return NaN
  let sum = 0
  for (const [key, value] of Object.entries(counts)) {
    if (!/^[A-Z][A-Z0-9_]*$/.test(key) || !count(value)) return NaN
    sum += value
  }
  return sum
}

export async function loadDashboard(merchant: string, request: (path: string) => Promise<unknown>) {
  if (!/^[1-9]\d{0,18}$/.test(merchant) || BigInt(merchant) > 9223372036854775807n) {
    throw Error('가맹점 ID를 확인하세요.')
  }
  const body = await request('/api/merchants/' + merchant + '/dashboard') as {success: boolean; data: Snapshot}
  const row = body?.data
  if (body?.success !== true || row?.merchantId !== merchant ||
      typeof row.asOf !== 'string' || !Number.isFinite(Date.parse(row.asOf)) ||
      typeof row.reservedUnits !== 'string' || !/^\d+$/.test(row.reservedUnits) ||
      !count(row.shortageCount) || !count(total(row.orders)) ||
      total(row.orders) !== total(row.payments) || total(row.orders) !== total(row.settlements)) {
    throw Error('가맹점 집계 응답을 확인할 수 없습니다.')
  }
  return row
}
