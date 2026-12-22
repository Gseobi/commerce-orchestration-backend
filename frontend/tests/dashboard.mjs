import test from 'node:test'
import assert from 'node:assert/strict'
import { loadDashboard } from '../src/dashboard.ts'

const data = {
  merchantId: '7', asOf: '2026-12-22T00:00:00Z', orders: { CREATED: 21 },
  payments: { NO_RECORD: 21 }, settlements: { NO_RECORD: 21 },
  reservedUnits: '9007199254740993', shortageCount: 3,
}

test('merchant-wide counts include missing records and exact reserved totals', async () => {
  assert.deepEqual(await loadDashboard('7', async path => {
    assert.equal(path, '/api/merchants/7/dashboard')
    return { success: true, data }
  }), data)
})

test('explicit zero counts are distinct from failed, mismatched and partial snapshots', async () => {
  const zero = { ...data, orders: {}, payments: {}, settlements: {}, reservedUnits: '0', shortageCount: 0 }
  const read = row => loadDashboard('7', async () => ({ success: true, data: row }))
  assert.deepEqual(await read(zero), zero)
  for (const bad of [{ merchantId: '8' }, { shortageCount: -1 }, { payments: [] }, { orders: { CREATED: 2 } },
    { reservedUnits: 0 }, { settlements: null }, { asOf: '' }]) {
    await assert.rejects(read({ ...zero, ...bad }))
  }
  await assert.rejects(loadDashboard('7', async () => ({ success: false, data: zero })))
})
