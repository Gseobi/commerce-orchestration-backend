import test from 'node:test'
import assert from 'node:assert/strict'
import { loadDashboard, series } from '../src/dashboard.ts'

const data = {
  days: 7, daily: [], through: '2026-12-22',
  merchantId: '7', asOf: '2026-12-22T00:00:00Z', orders: { CREATED: 21 },
  payments: { NO_RECORD: 21 }, settlements: { NO_RECORD: 21 },
  reservedUnits: '9007199254740993', shortageCount: 3,
}

test('merchant-wide counts include missing records and exact reserved totals', async () => {
  assert.deepEqual(await loadDashboard('7', async path => {
    assert.equal(path, '/api/merchants/7/dashboard?days=7')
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

test('calendar fills gaps and totals exact cents per currency', () => {
  const point = { date: '2024-02-29', currency: 'USD', orderCount: 2, approvedCount: 1, approvedAmount: '0.10' }
  const trend = { days: 7, through: '2024-03-01', daily: [
    point, { ...point, date: '2024-03-01', approvedAmount: '0.20' }, { ...point, currency: 'KRW', approvedAmount: '500' },
  ] }
  for (const days of [7, 30, 90]) {
    const [usd, krw] = series({ ...trend, days })
    assert.equal(usd.points.length, days)
    assert.equal(usd.points[0].orderCount, 0)
    assert.equal(usd.amount, '0.30')
    assert.equal(krw.amount, '500.00')
  }
  for (const bad of [point, { ...point, date: '2024-03-02' }, { ...point, currency: 'K' }]) {
    assert.throws(() => series({ ...trend, daily: [point, bad] }))
  }
})
