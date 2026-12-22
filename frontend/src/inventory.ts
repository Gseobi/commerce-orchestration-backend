export type Scope = { merchant: string; store: string; sku: string }
export type Balance = {
  onHand: number
  reserved: number
  available: number
  threshold: number | null
  shortage: boolean
}

function validId(id: string) {
  if (!/^[1-9]\d{0,18}$/.test(id) || BigInt(id) > 9223372036854775807n) {
    throw Error('ID는 양의 정수로 입력해 주세요.')
  }
  return id
}

export function storePath({ merchant, store }: Omit<Scope, 'sku'>) {
  return `/api/merchants/${validId(merchant)}/stores/${validId(store)}`
}

function quantity(value: unknown): value is number {
  return typeof value === 'number' && Number.isSafeInteger(value) && value >= 0
}

export function parseBalance(body: unknown): Balance {
  if (body && typeof body === 'object' && 'success' in body && body.success === true &&
      'data' in body && body.data && typeof body.data === 'object') {
    const { onHand, reserved, available, threshold, shortage } = body.data as Partial<Balance>
    if (quantity(onHand) && quantity(reserved) && quantity(available) &&
        onHand - reserved === available && (threshold === null || quantity(threshold)) &&
        typeof shortage === 'boolean') {
      return { onHand, reserved, available, threshold, shortage }
    }
  }
  throw Error('재고 응답을 확인할 수 없습니다.')
}

export async function loadBalance(scope: Scope, request: (path: string) => Promise<unknown>) {
  return parseBalance(await request(availabilityPath(scope)))
}

export function availabilityPath(scope: Scope) {
  return `${storePath(scope)}/skus/${validId(scope.sku)}/availability`
}

export async function connectStore(scope: Omit<Scope, 'sku'>, request: (path: string) => Promise<unknown>) {
  const body = await request(storePath(scope))
  if (body && typeof body === 'object' && 'success' in body && body.success === true &&
      'data' in body && body.data && typeof body.data === 'object') {
    const data = body.data as Record<string, unknown>
    if (Number.isSafeInteger(data.id) && Number.isSafeInteger(data.merchantId) &&
        String(data.id) === scope.store && String(data.merchantId) === scope.merchant &&
        typeof data.name === 'string' && data.name.trim()) return data.name
  }
  throw Error('매장 정보를 확인할 수 없습니다.')
}

export const changes = { IN: '입고', OUT: '출고', COUNT: '실사' }
export type Kind = keyof typeof changes

export function preview(balance: Balance, kind: Kind, input: string) {
  const n = Number(input)
  if (!/^\d+$/.test(input) || !Number.isSafeInteger(n) || (kind !== 'COUNT' && n === 0)) return null
  const next = kind === 'COUNT' ? n : balance.onHand + (kind === 'IN' ? n : -n)
  return Number.isSafeInteger(next) && next >= balance.reserved ? next : null
}

export type Movement = {
  id: string; reference: string; kind: Kind; previous: string; resulting: string; createdAt: string
}

export function parseHistory(response: unknown): Movement[] {
  const body = response as { success?: boolean; data?: Movement[] }
  if (body?.success !== true || !Array.isArray(body.data) || body.data.length > 20 ||
      !body.data.every(row => row && typeof row.id === 'string' && /^[1-9]\d*$/.test(row.id) &&
        typeof row.reference === 'string' && Object.hasOwn(changes, row.kind) &&
        typeof row.previous === 'string' && typeof row.resulting === 'string' &&
        typeof row.createdAt === 'string' && Number.isFinite(Date.parse(row.createdAt)))) {
    throw Error('전표 응답을 확인할 수 없습니다.')
  }
  return body.data
}
