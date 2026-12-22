import test from 'node:test'
import assert from 'node:assert/strict'
import { availabilityPath, loadBalance, parseBalance } from '../src/inventory.ts'

const scope = { merchant: '9007199254740993', store: '2', sku: '3' }
const data = { onHand: 8, reserved: 5, available: 3, threshold: null, shortage: false }

test('keep precise tenant IDs and nullable thresholds', async () => {
  assert.deepEqual(await loadBalance(scope, async path => {
    assert.equal(path, '/api/merchants/9007199254740993/stores/2/skus/3/availability')
    return { success: true, data }
  }), data)
})

test('reject invalid path segments', () => {
  for (const sku of ['0', '../4', '-1', '9223372036854775808']) {
    assert.throws(() => availabilityPath({ ...scope, sku }))
  }
})

test('reject failures and inconsistent quantities', () => {
  assert.throws(() => parseBalance({ success: false, data }))
  for (const available of [4, '3', -1, Number.MAX_SAFE_INTEGER + 1]) {
    assert.throws(() => parseBalance({ success: true, data: { ...data, available } }))
  }
})

test('connect only the requested merchant and store', async () => {
  const { connectStore } = await import('../src/inventory.ts')
  const target = { merchant: '1', store: '2' }
  const store = { merchantId: 1, id: 2, name: '서울' }
  assert.equal(await connectStore(target, async path => {
    assert.equal(path, '/api/merchants/1/stores/2')
    return { success: true, data: store }
  }), '서울')
  for (const change of [{ merchantId: 2 }, { id: 3 }, { name: '' }]) {
    await assert.rejects(connectStore(target, async () => ({ success: true, data: { ...store, ...change } })))
  }
  await assert.rejects(connectStore(scope, async () => ({ success: true, data: { ...store, merchantId: Number(scope.merchant) } })))
})

test('manual movements preserve reserved inventory and safe quantities', async () => {
  const { preview, parseHistory } = await import('../src/inventory.ts')
  const balance = { onHand: 10, reserved: 4 }
  assert.equal(preview(balance, 'OUT', '6'), 4)
  assert.equal(preview(balance, 'OUT', '7'), null)
  assert.equal(preview(balance, 'IN', '2'), 12)
  assert.equal(preview(balance, 'COUNT', '3'), null)
  assert.equal(preview(balance, 'COUNT', '4'), 4)
  assert.equal(preview(balance, 'IN', '9007199254740991'), null)
  assert.equal(preview(balance, 'OUT', '0'), null)
  assert.throws(() => parseHistory({ success: true, data: [{ id: '../' }] }))
})
