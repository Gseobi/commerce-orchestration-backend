export type Order = { orderId: string; status: string; totalAmount: string; currency: string }
type Page = { items: Order[]; next: string | null }
type Request = (path: string) => Promise<unknown>

function id(value: unknown): value is string {
  return typeof value === 'string' && /^[1-9]\d{0,18}$/.test(value) && BigInt(value) <= 9223372036854775807n
}

function endpoint(merchant: string) {
  if (!id(merchant)) throw Error('가맹점 번호를 확인하세요.')
  return '/api/merchants/' + merchant + '/orders'
}

export async function orderPage(merchant: string, before: string, request: Request): Promise<Page> {
  if (before !== '0' && !id(before)) throw Error('주문 조회 범위를 확인하세요.')
  const body = await request(endpoint(merchant) + '?before=' + before) as { success: boolean; data: Page }
  const page = body?.data
  const invalid = Error('주문 목록 응답을 확인할 수 없습니다.')
  if (body?.success !== true || !Array.isArray(page?.items) || page.items.length > 20) throw invalid
  let cursor = before
  for (const item of page.items) {
    if (!id(item?.orderId) || (cursor !== '0' && BigInt(item.orderId) >= BigInt(cursor)) ||
        typeof item.status !== 'string' || !item.status.trim() ||
        typeof item.totalAmount !== 'string' || !/^\d+(\.\d+)?$/.test(item.totalAmount) ||
        typeof item.currency !== 'string' || !/^[A-Z]{3}$/.test(item.currency)) throw invalid
    cursor = item.orderId
  }
  if (page.next != null && (!id(page.next) || !page.items.length || page.next !== cursor)) throw invalid
  return page
}

export async function orderDetail(merchant: string, selected: Order, request: Request): Promise<Order> {
  if (!id(selected.orderId)) throw Error('주문 번호를 확인하세요.')
  const body = await request(endpoint(merchant) + '/' + selected.orderId) as {
    success: boolean
    data: { merchantId: number; orderId: number; totalAmount: number; status: string; currency: string }
  }
  const row = body?.data
  if (body?.success !== true || !Number.isSafeInteger(row?.merchantId) || String(row.merchantId) !== merchant ||
      !Number.isSafeInteger(row.orderId) || String(row.orderId) !== selected.orderId ||
      typeof row.status !== 'string' || !row.status.trim() || row.currency !== selected.currency ||
      !Number.isFinite(row.totalAmount) || row.totalAmount !== Number(selected.totalAmount)) {
    throw Error('주문 상세와 목록을 대조할 수 없습니다. 목록을 새로 조회하세요.')
  }
  // Preserve the exact amount string from the list. The legacy detail API returns a JSON number.
  return { ...selected, status: row.status }
}
