type Counts = Record<string, number>
export type Snapshot = Trend & {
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

export async function loadDashboard(merchant: string, request: (path: string) => Promise<unknown>, days = 7) {
  if (!/^[1-9]\d{0,18}$/.test(merchant) || BigInt(merchant) > 9223372036854775807n) {
    throw Error('가맹점 ID를 확인하세요.')
  }
  const body = await request('/api/merchants/' + merchant + "/dashboard?days=" + days) as {success: boolean; data: Snapshot}
  const row = body?.data
  if (body?.success !== true || row?.days !== days || row?.merchantId !== merchant ||
      typeof row.asOf !== 'string' || !Number.isFinite(Date.parse(row.asOf)) ||
      typeof row.reservedUnits !== 'string' || !/^\d+$/.test(row.reservedUnits) ||
      !count(row.shortageCount) || !count(total(row.orders)) ||
      total(row.orders) !== total(row.payments) || total(row.orders) !== total(row.settlements)) {
    throw Error('가맹점 집계 응답을 확인할 수 없습니다.')
  }
  series(row)
  return row
}

type Daily = { date: string; currency: string; orderCount: number; approvedCount: number; approvedAmount: string }
type Trend = { through: string; days: number; daily: Daily[] }
export const periods = [7, 30, 90]

function cents(amount: string) {
  const [whole, fraction = ''] = amount.split('.')
  return BigInt(whole + fraction.padEnd(2, '0'))
}

export function series({ through, days, daily }: Trend) {
  const invalid = Error('주문 추이 응답을 확인할 수 없습니다.')
  if (!periods.includes(days) || typeof through !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(through) ||
      !Number.isFinite(Date.parse(through)) || !Array.isArray(daily)) throw invalid
  const dates = Array.from({ length: days }, (_, i) =>
    new Date(Date.parse(through) - (days - 1 - i) * 86400000).toISOString().slice(0, 10))
  if (dates.at(-1) !== through) throw invalid
  const groups = new Map<string, Map<string, Daily>>()
  for (const item of daily) {
    if (!dates.includes(item?.date) || typeof item.currency !== 'string' || !/^[A-Z]{3}$/.test(item.currency) ||
        !count(item.orderCount) || !count(item.approvedCount) || item.approvedCount > item.orderCount ||
        typeof item.approvedAmount !== 'string' || !/^\d{1,40}(\.\d{1,2})?$/.test(item.approvedAmount)) throw invalid
    const group = groups.get(item.currency) ?? new Map<string, Daily>()
    if (group.has(item.date)) throw invalid
    group.set(item.date, item)
    groups.set(item.currency, group)
  }
  return Array.from(groups, ([currency, group]) => {
    const points = dates.map(date => group.get(date) ?? {
      date, currency, orderCount: 0, approvedCount: 0, approvedAmount: '0.00',
    })
    const orders = points.reduce((sum, p) => sum + p.orderCount, 0)
    const approved = points.reduce((sum, p) => sum + p.approvedCount, 0)
    if (!count(orders) || !count(approved)) throw invalid
    const sum = points.reduce((value, p) => value + cents(p.approvedAmount), 0n)
    const amount = (sum / 100n).toLocaleString('ko-KR') + '.' + String(sum % 100n).padStart(2, '0')
    return { currency, points, orders, approved, amount }
  })
}
