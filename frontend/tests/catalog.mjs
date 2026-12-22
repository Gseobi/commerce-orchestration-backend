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
