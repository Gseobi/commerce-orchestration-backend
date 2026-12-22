import test from 'node:test'
import assert from 'node:assert/strict'
import { orderPage, orderDetail } from '../src/orders.ts'

const order = { orderId: '12', status: 'CREATED', totalAmount: '125.20', currency: 'USD' }
const detail = { ...order, merchantId: 3, orderId: 12, totalAmount: 125.2, status: 'CANCELLED' }
const reply = data => async () => ({ success: true, data })

test('cursor preserves long identifiers and rejects unordered or invalid pages', async () => {
  const page = { items: [order], next: '12' }
  assert.deepEqual(await orderPage('3', '9007199254740993', async path => {
    assert.equal(path, '/api/merchants/3/orders?before=9007199254740993')
    return { success: true, data: page }
  }), page)
  await assert.rejects(orderPage('3', '12', reply(page)))
  await assert.rejects(orderPage('3', '0', reply({ ...page, next: '../' })))
  await assert.rejects(orderPage('3', '0', reply({ ...page, items: [order, order] })))
  await assert.rejects(orderPage('3', '0', reply({ ...page, items: [null] })))
  assert.deepEqual((await orderPage('3', '0', reply({ items: [], next: null }))).items, [])
})

test('detail refreshes status only after matching merchant, order and amount', async () => {
  assert.deepEqual(await orderDetail('3', order, async path => {
    assert.equal(path, '/api/merchants/3/orders/12')
    return { success: true, data: detail }
  }), { ...order, status: detail.status })
  for (const change of [{ merchantId: 4 }, { orderId: 9 }, { totalAmount: 5 }, { currency: 'KRW' }]) {
    await assert.rejects(orderDetail('3', order, reply({ ...detail, ...change })))
  }
})
