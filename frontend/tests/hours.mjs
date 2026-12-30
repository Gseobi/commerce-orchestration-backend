import test from 'node:test'
import assert from 'node:assert/strict'
import { orderHours, validateHours } from '../src/hours.ts'

const sample = { version: 0, enabled: true, days: ['MONDAY'], opens: '22:00', closes: '07:00', holidays: ['2028-02-29'] }

test('hours validate weekdays, times and holidays', () => {
  assert.deepEqual(validateHours(sample), sample)
  for (const bad of [{ days: [] }, { days: ['FRI'] }, { opens: '24:00' }, { closes: '22:00' },
    { holidays: ['2026-02-29'] }, { holidays: ['2028-02-29', '2028-02-29'] }, { version: -1 }]) {
    assert.throws(() => validateHours({ ...sample, ...bad }))
  }
})

test('merchant scope, expected version and failure envelopes', async () => {
  const path = '/api/merchants/42/order-hours'
  const request = async (url, method, body) => {
    assert.equal(url, path)
    if (method) {
      assert.equal(method, 'PUT')
      assert.deepEqual(body, sample)
    }
    return { success: true, data: { ...sample, version: method ? 1 : 0 } }
  }
  const current = await orderHours('42', request)
  assert.deepEqual(current, sample)
  assert.equal((await orderHours('42', request, current)).version, 1)
  await assert.rejects(orderHours('1/2', request), /가맹점 ID/)
  await assert.rejects(orderHours('42', async () => ({ success: false, data: current })))
  await assert.rejects(orderHours('42', async () => ({ success: true, data: current }), current))
})
