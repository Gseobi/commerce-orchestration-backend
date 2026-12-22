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
