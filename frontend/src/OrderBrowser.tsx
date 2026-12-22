import { useState } from 'react'
import { orderDetail, orderPage, type Order } from './orders'
import './orders.css'

type Props = {
  merchant: string
  busy: boolean
  run: (action: () => Promise<void>, refresh: boolean) => void
  request: (path: string) => Promise<unknown>
}

export function OrderBrowser({ merchant, busy, run, request }: Props) {
  const [page, setPage] = useState<Awaited<ReturnType<typeof orderPage>>>()
  const [detail, setDetail] = useState<Order>()

  function list(before = '0') {
    setDetail(undefined)
    run(async () => setPage(await orderPage(merchant, before, request)), false)
  }

  function select(order: Order) {
    setDetail(undefined)
    run(async () => setDetail(await orderDetail(merchant, order, request)), false)
  }

  return <section className="orders" aria-label="가맹점 주문">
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
        <button onClick={() => setDetail(undefined)}>상세 닫기</button>
      </article>}
    </div>)}
    {page?.next && <button disabled={busy} onClick={() => list(page.next ?? '0')}>이전 주문 조회</button>}
  </section>
}
