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

test('cancel only CREATED orders and verify the response owner and status', async () => {
  const { cancelCreated } = await import('../src/orders.ts')
  let count = 0
  const submit = async (path, method) => {
    count++
    assert.equal(path, '/api/merchants/3/orders/12/cancel')
    assert.equal(method, 'POST')
    return { success: true, data: detail }
  }
  for (const status of ['PAID', 'CANCELLED', 'PAYMENT_PENDING']) {
    await assert.rejects(cancelCreated('3', { ...order, status }, submit))
  }
  assert.equal((await cancelCreated('3', order, submit)).status, 'CANCELLED')
  assert.equal(count, 1)
  await assert.rejects(cancelCreated('3', order, reply({ ...detail, merchantId: 5 })))
  await assert.rejects(cancelCreated('3', order, reply({ ...detail, status: 'CREATED' })))
})

test('keep absent records distinct from released stock and successful payment', async () => {
  const { financial, reservations } = await import('../src/orders.ts')
  const record = { orderId: '12', orderStatus: 'CREATED', paymentStatus: null, settlementStatus: null }
  assert.deepEqual(await financial('3', '12', reply(record)), record)
  await assert.rejects(financial('3', '13', reply(record)))
  assert.deepEqual(await reservations('3', '12', reply([])), [])
  const row = { storeId: '1', skuId: '2', quantity: 3, status: 'RELEASED' }
  assert.deepEqual(await reservations('3', '12', reply([row])), [row])
  await assert.rejects(reservations('3', '12', reply([{ ...row, status: 'OTHER' }])))
})
