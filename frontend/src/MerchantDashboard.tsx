import { useState } from 'react'
import { loadDashboard, total, type Snapshot } from './dashboard'
import './dashboard.css'

const sample: Snapshot = {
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
  const row = 'demo' in props ? sample : snapshot

  function refresh() {
    if ('demo' in props) return
    setSnapshot(undefined)
    setFailed(false)
    props.run(async () => {
      try {
        setSnapshot(await loadDashboard(props.merchant, props.request))
      } catch (error) {
        setFailed(true)
        throw error
      }
    }, false)
  }

  return <section className="dashboard" aria-label="운영 대시보드">
    <div className="line">
      <h2>가맹점 전체 현황</h2>
      {'demo' in props ? <strong>데모 예시</strong> :
        <button disabled={props.busy} onClick={refresh}>현황 새로고침</button>}
    </div>
    {failed && <p role="alert">현황을 불러오지 못했습니다. 다시 조회하세요.</p>}
    {row && <>
      <p>집계 기준 <time dateTime={row.asOf}>{new Date(row.asOf).toLocaleString('ko-KR')}</time></p>
      <dl aria-live="polite">
        <div><dt>주문</dt><dd>{total(row.orders).toLocaleString('ko-KR')}건</dd></div>
        <div><dt>예약 재고</dt><dd>{BigInt(row.reservedUnits).toLocaleString('ko-KR')}개</dd></div>
        <div><dt>부족 매장·SKU 조합</dt><dd>{row.shortageCount.toLocaleString('ko-KR')}건</dd></div>
      </dl>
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
    </>}
  </section>
}
