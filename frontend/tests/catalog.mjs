import test from 'node:test'
import assert from 'node:assert/strict'
import { filterProducts } from '../src/catalog.ts'

const items = [
  { name: 'Bag', sku: '101', threshold: 0, shortage: false },
  { name: '가방', sku: '102', threshold: 3, shortage: true },
  { name: '컵', sku: '103', threshold: null, shortage: false },
]

test('match names and SKU with stock filters', () => {
  assert.deepEqual(filterProducts(items, ' BAG ', 'normal'), [items[0]])
  assert.deepEqual(filterProducts(items, '10', 'low'), [items[1]])
  assert.deepEqual(filterProducts(items, '컵', 'unset'), [items[2]])
  assert.deepEqual(filterProducts(items, '가방', 'normal'), [])
  assert.deepEqual(filterProducts(items, '', 'all'), items)
})

test('encode terms, preserve cursor and reject invalid responses', async () => {
  const { searchCatalog } = await import('../src/catalog.ts')
  const skuId = '9007199254740993'
  const data = { items: [{ productId: '3', skuId, code: 'A', name: 'Bag', sellable: true }], next: skuId }
  assert.deepEqual(await searchCatalog('5', 'A&B', '2', async path => {
    assert.equal(path, '/api/merchants/5/catalog/skus?q=A%26B&after=2')
    return { success: true, data }
  }), data)
  for (const next of ['1', '../']) {
    await assert.rejects(searchCatalog('5', '', '0', async () => ({ success: true, data: { ...data, next } })))
  }
  await assert.rejects(searchCatalog('5', '', skuId, async () => ({ success: true, data })))
})

test('normalize options, ignore empty rows and reject duplicate names or incomplete pairs', async () => {
  const { skuOptions } = await import('../src/catalog.ts')
  assert.deepEqual(skuOptions([[' 색상 ', ' 검정 '], ['', '']]), { 색상: '검정' })
  assert.throws(() => skuOptions([['색상', '']]))
  assert.throws(() => skuOptions([['é', '1'], ['e\u0301', '2']]))
  assert.throws(() => skuOptions([['a', 'x'.repeat(33)]]))
  assert.throws(() => skuOptions(Array.from({ length: 9 }, (_, i) => [String(i), 'x'])))
})
