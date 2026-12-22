export function quantity(value: string) {
  if (!/^\d+$/.test(value) || !Number.isSafeInteger(Number(value))) throw Error('수량을 확인하세요.')
  return Number(value)
}

export function price(value: string) {
  if (!/^[0-9]{1,12}(\.\d{1,2})?$/.test(value) || Number(value) <= 0) {
    throw Error('가격은 양수이며 정수 12자리, 소수 2자리까지 가능합니다.')
  }
  return Number(value)
}

export function readOffer(body: unknown) {
  const response = body as {success?: boolean; data?: {
    unitPrice: number; currency: string; version: number; sellable: boolean
  }}
  const offer = response?.data
  if (response?.success !== true || !offer || typeof offer.unitPrice !== 'number' ||
      typeof offer.currency !== 'string' || !/^[A-Z]{3}$/.test(offer.currency) ||
      typeof offer.sellable !== 'boolean' || !Number.isSafeInteger(offer.version) || offer.version < 0) {
    throw Error('판매 조건을 다시 확인하세요.')
  }
  price(String(offer.unitPrice))
  return offer
}
