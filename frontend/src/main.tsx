import { useState, type FormEvent } from 'react'
import { createRoot } from 'react-dom/client'
import { loadBalance, type Balance, type Scope } from './inventory'
import './style.css'

const samples = [
  { sku: '101', name: '코튼 티셔츠', onHand: 120, reserved: 28, available: 92, threshold: 20, shortage: false },
  { sku: '102', name: '캔버스 백', onHand: 18, reserved: 14, available: 4, threshold: 10, shortage: true },
  { sku: '103', name: '스테인리스 텀블러', onHand: 36, reserved: 6, available: 30, threshold: null, shortage: false },
]

async function request(path: string) {
  const response = await fetch(path, {
    cache: 'no-store', redirect: 'error', signal: AbortSignal.timeout(10000),
    headers: { Accept: 'application/json' },
  })
  if ([401, 403].includes(response.status)) throw Error('인증과 가맹점 조회 권한을 확인해 주세요.')
  if (response.status === 404) throw Error('재고를 찾을 수 없습니다.')
  if (!response.ok || !response.headers.get('content-type')?.includes('application/json')) {
    throw Error('API 연결 설정을 확인해 주세요.')
  }
  return response.json()
}

function Summary({ balance: b, title }: { balance: Balance; title: string }) {
  return <section>
    <div className="line">
      <h2>{title}</h2>
      <strong className={b.shortage ? 'low' : ''}>
        {b.shortage ? '재고 부족' : b.threshold === null ? '기준 미설정' : '정상'}
      </strong>
    </div>
    <dl>
      {[['판매 가능', b.available], ['보유 재고', b.onHand], ['예약 수량', b.reserved],
        ['부족 기준', b.threshold]].map(([name, amount]) =>
        <div key={name}><dt>{name}</dt><dd>{amount === null ? '미설정' : amount.toLocaleString('ko-KR')}</dd></div>)}
    </dl>
    <small>판매 가능 수량은 보유 재고에서 예약 수량을 뺀 값입니다.</small>
  </section>
}

function Lookup() {
  const [scope, setScope] = useState<Scope>({ merchant: '', store: '', sku: '' })
  const [balance, setBalance] = useState<Balance>()
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)

  async function submit(event: FormEvent) {
    event.preventDefault()
    setBusy(true)
    setBalance(undefined)
    setMessage('조회 중…')
    try {
      setBalance(await loadBalance(scope, request))
      setMessage('')
    } catch (error) {
      setMessage(error instanceof Error && error.constructor === Error
        ? error.message : '서버에 연결할 수 없습니다. 연결 상태를 확인해 주세요.')
    } finally {
      setBusy(false)
    }
  }

  return <>
    <p>인증된 동일 출처 API 연결이 필요합니다.</p>
    <form onSubmit={submit}>
      {(Object.keys(scope) as (keyof Scope)[]).map(key =>
        <label key={key}>{{ merchant: '가맹점', store: '매장', sku: 'SKU' }[key]} ID
          <input required inputMode="numeric" disabled={busy} value={scope[key]}
            onChange={e => {
              setScope({ ...scope, [key]: e.target.value })
              setBalance(undefined)
              setMessage('')
            }} />
        </label>)}
      <button disabled={busy}>조회</button>
    </form>
    <div role="status">{message}</div>
    {balance && <Summary title={`SKU ${scope.sku}`} balance={balance} />}
  </>
}

function App() {
  const [demo, setDemo] = useState(true)
  const [item, setItem] = useState(samples[0])
  return <>
    <header><div>Commerce <span>가맹점 관리</span></div></header>
    <main>
      <h1>재고 조회</h1>
      <div className="modes">
        <button aria-pressed={demo} onClick={() => setDemo(true)}>데모 데이터</button>
        <button aria-pressed={!demo} onClick={() => setDemo(false)}>API 조회</button>
      </div>
      {demo ? <>
        <p>샘플 매장의 가상 데이터입니다.</p>
        <label>상품 선택
          <select value={item.sku} onChange={e => setItem(samples[e.target.selectedIndex])}>
            {samples.map(s => <option key={s.sku} value={s.sku}>{s.name} · SKU {s.sku}</option>)}
          </select>
        </label>
        <Summary title={item.name} balance={item} />
      </> : <Lookup />}
    </main>
  </>
}

createRoot(document.getElementById('root')!).render(<App />)
