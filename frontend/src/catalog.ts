export type StockFilter = 'all' | 'normal' | 'low' | 'unset'

type Product = { name: string; sku: string; threshold: number | null; shortage: boolean }

export function filterProducts<T extends Product>(items: readonly T[], query: string, filter: StockFilter) {
  const keyword = query.trim().toLowerCase()
  return items.filter(item => {
    const status = item.shortage ? 'low' : item.threshold === null ? 'unset' : 'normal'
    return (filter === 'all' || status === filter) &&
      (item.name.toLowerCase().includes(keyword) || item.sku.includes(keyword))
  })
}

export type Entry = { options?: Record<string, string>; productId: string; skuId: string; code: string; name: string; sellable: boolean }
export type Page = { items: Entry[]; next: string | null }

export async function searchCatalog(merchant: string, q: string, after: string,
  request: (path: string) => Promise<unknown>): Promise<Page> {
  const id = /^[1-9][0-9]{0,18}$/
  if (!id.test(merchant) || (after !== '0' && !id.test(after))) throw Error('잘못된 조회 범위입니다.')
  const path = `/api/merchants/${merchant}/catalog/skus?q=${encodeURIComponent(q.trim())}&after=${after}`
  const body = await request(path) as { success?: boolean; data?: Page } | null
  const page = body?.data
  if (body?.success !== true || !page || !Array.isArray(page.items) || page.items.length > 20 ||
      !page.items.every(item => item && typeof item.productId === "string" && id.test(item.productId) && typeof item.skuId === 'string' && id.test(item.skuId) &&
        BigInt(item.skuId) > BigInt(after) && typeof item.name === 'string' &&
        (item.options === undefined || (item.options !== null && typeof item.options === 'object' &&
          !Array.isArray(item.options) && Object.values(item.options).every(v => typeof v === 'string'))) &&
        typeof item.code === 'string' && typeof item.sellable === 'boolean') ||
      (page.next != null && page.next !== page.items.at(-1)?.skuId)) {
    throw Error('상품 목록 응답을 확인할 수 없습니다.')
  }
  return page
}

export function skuOptions(pairs: [string, string][]) {
  const entries = new Map<string, string>()
  for (const pair of pairs) {
    const [key, value] = pair.map(text => text.trim().normalize('NFC'))
    if (!key && !value) continue
    if (pair.some(text => /[\u0000-\u001f\u007f-\u009f]/.test(text)) ||
        !key || !value || key.length > 32 || value.length > 32) {
      throw Error('옵션명과 값을 각각 1~32자로 입력하세요.')
    }
    if (entries.has(key)) throw Error('옵션명이 중복됩니다.')
    entries.set(key, value)
  }
  if (entries.size > 8) throw Error('옵션은 최대 8개입니다.')
  return Object.fromEntries(entries)
}
