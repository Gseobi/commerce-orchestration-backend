import { useState } from 'react'
import {
  cancelCreated, financial, orderDetail, orderPage, reservations,
  type Financial, type Order, type OrderRequest, type Reservation,
} from './orders'
import './orders.css'

type Props = {
  merchant: string
  busy: boolean
  run: (action: () => Promise<void>, refresh: boolean) => void
  request: OrderRequest
  invalidateStock: () => void
}

export function OrderBrowser({ merchant, busy, run, request, invalidateStock }: Props) {
  const [page, setPage] = useState<Awaited<ReturnType<typeof orderPage>>>()
  const [detail, setDetail] = useState<Order>()

  const [stock, setStock] = useState<Reservation[]>()
  const [money, setMoney] = useState<Financial>()

  function clearDetail() {
    setDetail(undefined)
    setStock(undefined)
    setMoney(undefined)
  }

  function show(current: Order) {
    setDetail(current)
    setPage(old => old && { ...old, items: old.items.map(o => o.orderId === current.orderId ? current : o) })
  }

  function list(before = '0') {
    clearDetail()
    run(async () => setPage(await orderPage(merchant, before, request)), false)
  }

  function select(order: Order) {
    clearDetail()
    run(async () => show(await orderDetail(merchant, order, request)), false)
  }

  function cancel(order: Order) {
    if (!window.confirm('주문 #' + order.orderId + '을 취소하고 예약 재고를 해제할까요?')) return
    clearDetail()
    invalidateStock()
    run(async () => {
      let result: Order
      try {
        result = await cancelCreated(merchant, order, request)
      } catch (error) {
        setPage(undefined)
        throw error
      }
      show(result)
      setStock(await reservations(merchant, result.orderId, request))
    }, false)
  }

  return <section id="merchant-orders" className="orders" aria-label="가맹점 주문">
    <div className="line">
      <h2>가맹점 전체 주문</h2>
      <button disabled={busy} onClick={() => list()}>최근 주문 조회</button>
    </div>
    <p>모든 매장의 주문을 주문 번호가 큰 순서로 표시합니다. 주문을 선택하면 현재 상태를 확인할 수 있습니다.</p>
    {page && !page.items.length && <p>조회할 주문이 없습니다.</p>}
    {page?.items.map(order => <div key={order.orderId}>
      <button className="order-row" disabled={busy} aria-expanded={detail?.orderId === order.orderId}
        onClick={() => select(order)}>
        <b>주문 #{order.orderId}</b>
        <span>{detail?.orderId === order.orderId ? detail.status : order.status}</span>
        <span>{order.totalAmount} {order.currency}</span>
      </button>
      {detail?.orderId === order.orderId && <article aria-live="polite">
        <b>주문 상세</b>
        <dl>
          <div><dt>가맹점</dt><dd>{merchant}</dd></div>
          <div><dt>주문 번호</dt><dd>{detail.orderId}</dd></div>
          <div><dt>현재 상태</dt><dd>{detail.status}</dd></div>
          <div><dt>주문 금액</dt><dd>{detail.totalAmount} {detail.currency}</dd></div>
        </dl>
        <div className="line">
          {detail.status === 'CREATED' && <button disabled={busy} onClick={() => cancel(detail)}>주문 취소</button>}
          <button disabled={busy} onClick={() => {
            setStock(undefined)
            run(async () => setStock(await reservations(merchant, detail.orderId, request)), false)
          }}>재고 예약 조회</button>
          <button disabled={busy} onClick={() => {
            setMoney(undefined)
            run(async () => {
              const status = await financial(merchant, detail.orderId, request)
              if (status.orderStatus !== detail.status) setStock(undefined)
              show({ ...detail, status: status.orderStatus })
              setMoney(status)
            }, false)
          }}>결제·정산 조회</button>
          <button disabled={busy} onClick={clearDetail}>상세 닫기</button>
        </div>
        {stock && !stock.length && <p>재고 예약 기록이 없습니다.</p>}
        {stock?.map(row => <p key={row.skuId}>
          매장 {row.storeId} · SKU {row.skuId} · {row.quantity}개 ·
          {row.status === 'RELEASED' ? ' 예약 해제' : row.status === 'COMMITTED' ? ' 차감 완료' : ' 예약 중'}
        </p>)}
        {money && <dl>
          <div><dt>내부 결제 상태</dt><dd>{money.paymentStatus ?? '기록 없음'}</dd></div>
          <div><dt>내부 정산 상태</dt><dd>{money.settlementStatus ?? '기록 없음'}</dd></div>
        </dl>}
      </article>}
    </div>)}
    {page?.next && <button disabled={busy} onClick={() => list(page.next ?? '0')}>이전 주문 조회</button>}
  </section>
}
