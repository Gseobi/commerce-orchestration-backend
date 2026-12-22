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
