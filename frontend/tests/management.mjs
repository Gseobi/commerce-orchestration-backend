import test from 'node:test'
import assert from 'node:assert/strict'
import { price, quantity, readOffer } from '../src/management.ts'

test('allow zero balances but not zero prices or lossy values', () => {
  assert.equal(quantity('0'), 0)
  assert.equal(price('12.34'), 12.34)
  for (const v of ['0', '1e3', '-1', '0.003', '9999999999999']) assert.throws(() => price(v))
  for (const v of ['-1', '0.5', '', '9007199254740992']) assert.throws(() => quantity(v))
})

test('preserve the server offer version and disabled flag', () => {
  const data = { unitPrice: 50, currency: 'KRW', sellable: false, version: 3 }
  assert.deepEqual(readOffer({ success: true, data }), data)
  assert.throws(() => readOffer({ success: true, data: { ...data, version: -1 } }))
})
