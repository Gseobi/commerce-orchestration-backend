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

export type Entry = { productId: string; skuId: string; code: string; name: string; sellable: boolean }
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
        typeof item.code === 'string' && typeof item.sellable === 'boolean') ||
      (page.next != null && page.next !== page.items.at(-1)?.skuId)) {
    throw Error('상품 목록 응답을 확인할 수 없습니다.')
  }
  return page
}
