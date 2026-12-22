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

export type OrderRequest = (path: string, method?: 'POST') => Promise<unknown>

export async function cancelCreated(merchant: string, order: Order, request: OrderRequest) {
  if (order.status !== 'CREATED') throw Error('생성 상태인 주문만 취소할 수 있습니다.')
  const result = await orderDetail(merchant, order, path => request(path + '/cancel', 'POST'))
  if (result.status !== 'CANCELLED') throw Error('취소 결과를 다시 확인하세요.')
  return result
}

export type Reservation = { storeId: string; skuId: string; quantity: number; status: string }
export type Financial = { orderId: string; orderStatus: string; paymentStatus?: string | null; settlementStatus?: string | null }

export async function reservations(merchant: string, orderId: string, request: Request) {
  if (!id(orderId)) throw Error('주문 번호를 확인하세요.')
  const body = await request(endpoint(merchant) + '/' + orderId + '/reservations') as {
    success: boolean; data: Reservation[]
  }
  if (body?.success !== true || !Array.isArray(body.data) ||
      !body.data.every(row => id(row?.storeId) && id(row.skuId) && Number.isSafeInteger(row.quantity) &&
        row.quantity > 0 && ['RESERVED', 'COMMITTED', 'RELEASED'].includes(row.status))) {
    throw Error('재고 예약 내역을 확인할 수 없습니다.')
  }
  return body.data
}

export async function financial(merchant: string, orderId: string, request: Request) {
  if (!id(orderId)) throw Error('주문 번호를 확인하세요.')
  const body = await request(endpoint(merchant) + '/' + orderId + '/financial-status') as {
    success: boolean; data: Financial
  }
  const row = body?.data
  if (body?.success !== true || row?.orderId !== orderId || typeof row.orderStatus !== 'string' ||
      !row.orderStatus.trim() || [row.paymentStatus, row.settlementStatus].some(value =>
        value != null && (typeof value !== 'string' || !value.trim()))) {
    throw Error('결제·정산 상태를 확인할 수 없습니다.')
  }
  return row
}
