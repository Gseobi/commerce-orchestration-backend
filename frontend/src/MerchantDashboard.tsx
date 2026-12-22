import { useEffect, useEffectEvent, useState } from 'react'
import { loadDashboard, total, periods, series, type Snapshot } from './dashboard'
import './dashboard.css'

const sample: Snapshot = {
  days: 7, through: '2026-12-22',
  daily: [
    { date: '2026-12-16', currency: 'KRW', orderCount: 10, approvedCount: 9, approvedAmount: '270000' },
    { date: '2026-12-20', currency: 'KRW', orderCount: 8, approvedCount: 5, approvedAmount: '82000' },
    { date: '2026-12-22', currency: 'USD', orderCount: 6, approvedCount: 4, approvedAmount: '127.50' },
  ],
  merchantId: 'demo', asOf: '2026-12-22T00:00:00Z',
  orders: { CREATED: 4, PAYMENT_PENDING: 2, PAID: 18 },
  payments: { NO_RECORD: 4, READY: 2, APPROVED: 18 },
  settlements: { NO_RECORD: 6, COMPLETED: 18 },
  reservedUnits: '48', shortageCount: 1,
}

type Props = {
  merchant: string
  busy: boolean
  request: (path: string) => Promise<unknown>
  run: (action: () => Promise<void>, refresh: boolean) => void
}

export function MerchantDashboard(props: Props | { demo: true }) {
  const [snapshot, setSnapshot] = useState<Snapshot>()
  const [failed, setFailed] = useState(false)
  const [days, setDays] = useState(7)
  const [metric, setMetric] = useState('주문 수')
  const [auto, setAuto] = useState(false)
  const row = 'demo' in props ? { ...sample, days } : snapshot
  const tick = useEffectEvent(() => {
    if (document.visibilityState === 'visible' && !('demo' in props) && !props.busy) refresh()
  })
  useEffect(() => {
    if (!auto) return
    const timer = window.setInterval(tick, 60000)
    return () => window.clearInterval(timer)
  }, [auto])

  function refresh(period = days) {
    if ('demo' in props) return

    setFailed(false)
    props.run(async () => {
      try {
        setSnapshot(await loadDashboard(props.merchant, props.request, period))
      } catch (error) {
        setSnapshot(undefined)
        setFailed(true)
        throw error
      }
    }, false)
  }

  return <section className="dashboard" aria-label="운영 대시보드">
    <div className="line">
      <h2>가맹점 전체 현황</h2>
      {'demo' in props ? <strong>데모 예시</strong> :
        <button disabled={props.busy} onClick={() => refresh()}>현황 새로고침</button>}
    </div>
    <div className="line">
      <label>주문 추이 기간
        <select value={days} disabled={'busy' in props && props.busy} onChange={event => {
          const period = Number(event.target.value)
          setDays(period)
          setSnapshot(undefined)
          refresh(period)
        }}>
          {periods.map(n => <option key={n} value={n}>{n}일</option>)}
        </select>
      </label>
      {'merchant' in props && <label className="poll">
        <input type="checkbox" checked={auto} onChange={event => setAuto(event.target.checked)} />
        60초마다 새로고침
      </label>}
    </div>
    {failed && <p role="alert">현황을 불러오지 못했습니다. 다시 조회하세요.</p>}
    {row && <>
      <p>집계 기준 <time dateTime={row.asOf}>{new Date(row.asOf).toLocaleString('ko-KR')}</time></p>
      <dl aria-live="polite">
        <div><dt>주문</dt><dd>{total(row.orders).toLocaleString('ko-KR')}건</dd></div>
        <div><dt>예약 재고</dt><dd>{BigInt(row.reservedUnits).toLocaleString('ko-KR')}개</dd></div>
        <div><dt>부족 매장·SKU 조합</dt><dd>{row.shortageCount.toLocaleString('ko-KR')}건</dd></div>
      </dl>
      <div className="notices">
        {row.shortageCount > 0 && <a href={'demo' in props ? '#sample-stock' : '#merchant-stock'}>
          재고 부족 {row.shortageCount}건 · 상품별 재고 확인
        </a>}
        {([['결제 실패', row.payments.FAILED], ['정산 실패', row.settlements.FAILED],
          ['결제 확인 필요', row.payments.CONFIRMATION_REQUIRED]] as const).map(([label, n]) =>
          n > 0 && <a key={label} href="#merchant-orders">{label} {n}건 · 주문에서 결제·정산 조회</a>)}
      </div>
      <small>주문별 최신 결제와 정산을 각각 한 건으로 집계합니다.</small>
      <div className="buckets">
        {([['주문', row.orders], ['결제', row.payments], ['정산', row.settlements]] as const).map(([name, counts]) =>
          <div key={name}>
            <strong>{name} 상태</strong>
            {Object.keys(counts).length === 0 && <p>0건</p>}
            {Object.entries(counts).map(([status, count]) => <p key={status}>
              {status === 'NO_RECORD' ? '기록 없음' : status} · {count.toLocaleString('ko-KR')}건
            </p>)}
          </div>)}
      </div>
      <h3>주문일 기준 {row.days}일 추이 · {row.through}까지</h3>
      <small>DB 날짜 기준입니다. 승인액은 최신 결제가 승인된 주문의 결제 금액입니다. 순매출과 다릅니다.</small>
      <label className="metric">일별 그래프
        <select value={metric} onChange={event => setMetric(event.target.value)}>
          <option>주문 수</option><option>승인액</option>
        </select>
      </label>
      {!row.daily.length && <p>기간 중 주문이 없습니다.</p>}
      {series(row).map(({ currency, points, orders, approved, amount }) => {
        // Only bar lengths use floating-point approximations. Labels and totals retain exact decimals.
        const values = points.map(p => metric === '주문 수' ? p.orderCount : Number(p.approvedAmount))
        const max = Math.max(...values) || 1
        return <details className="trend" open={row.days === 7} key={currency + row.days}>
          <summary>{currency} · 주문 {orders}건 · 승인 {approved}건 · 승인액 {amount} {currency}</summary>
          <ol>
            {points.map((p, index) => <li key={p.date}>
              <time dateTime={p.date}>{p.date}</time>
              <meter min={0} max={max} value={values[index]} aria-label={metric} />
              <div>주문 {p.orderCount}건 · 승인 {p.approvedCount}건 · {p.approvedAmount} {currency}</div>
            </li>)}
          </ol>
        </details>
      })}
    </>}
  </section>
}
