/// <reference types="vite/client" />
import { filterProducts, searchCatalog, type Page, type StockFilter } from './catalog'
import { useState, type FormEvent } from 'react'
import { createRoot } from 'react-dom/client'
import { connectStore, loadBalance, type Balance, type Scope } from './inventory'
import { StockAdjustment } from './StockAdjustment'
import { Management } from './ProductManager'
import './style.css'
import { MerchantDashboard } from './MerchantDashboard'
import { OrderBrowser } from './OrderBrowser'
import { OrderHours } from './OrderHours'

const samples = [
  { sku: '101', name: '코튼 티셔츠', onHand: 120, reserved: 28, available: 92, threshold: 20, shortage: false },
  { sku: '102', name: '캔버스 백', onHand: 18, reserved: 14, available: 4, threshold: 10, shortage: true },
  { sku: '103', name: '스테인리스 텀블러', onHand: 36, reserved: 6, available: 30, threshold: null, shortage: false },
]

class AccessError extends Error {}

async function sendRequest(path: string, method = 'GET', body?: object) {
  const response = await fetch(path, {
    cache: 'no-store', redirect: 'error', signal: AbortSignal.timeout(10000),
    method, body: body ? JSON.stringify(body) : undefined,
    headers: { Accept: 'application/json', ...(body ? { 'Content-Type': 'application/json' } : {}) },
  })
  if (response.status === 204 && method !== 'GET') return
  if (response.status === 409) throw Error('다른 변경이 있습니다. 다시 조회하세요.')
  if (response.status === 400) throw Error('입력값 또는 중복 등록 여부를 확인하세요.')
  if (response.status === 401) throw new AccessError('로그인이 필요합니다.')
  if (response.status === 403) throw new AccessError('가맹점 조회 권한이 없습니다.')
  if (response.status === 404) throw Error('요청한 정보를 찾을 수 없습니다.')
  if (!response.ok || !response.headers.get('content-type')?.includes('application/json')) {
    throw Error('API 연결 설정을 확인해 주세요.')
  }
  const result = await response.json()
  if (method !== 'GET' && result?.success !== true) throw Error('저장 결과를 다시 조회하세요.')
  return result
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
  const [revision, setRevision] = useState(0)

  function request(path: string, method = 'GET', body?: object) {
    if (method !== 'GET') setRevision(value => value + 1)
    return sendRequest(path, method, body)
  }

  const [scope, setScope] = useState<Scope>({ merchant: '', store: '', sku: '' })
  const [balance, setBalance] = useState<Balance>()
  const [message, setMessage] = useState('')
  const [storeName, setStoreName] = useState('')
  const fields: (keyof Scope)[] = storeName ? ['sku'] : ['merchant', 'store']
  const [busy, setBusy] = useState(false)

  const [term, setTerm] = useState('')
  const [page, setPage] = useState<Page>()

  function clearCatalog() {
    setTerm('')
    setPage(undefined)
  }

  function disconnect() {
    clearCatalog()
    setStoreName('')
    setBalance(undefined)
    setScope({ merchant: '', store: '', sku: '' })
  }

  async function manage(action: () => Promise<void>, refresh: boolean) {
    setBusy(true)
    setMessage('')
    try {
      await action()
      if (refresh) {
        setPage(undefined)
        setBalance(undefined)
        setMessage('저장했습니다. 상품 또는 재고를 다시 조회하세요.')
      }
    } catch (error) {
      if (error instanceof AccessError) disconnect()
      setMessage(error instanceof AccessError || (error instanceof Error && error.constructor === Error)
        ? error.message : '결과를 확인하지 못했습니다. 재시도 전에 다시 조회하세요.')
    } finally {
      setBusy(false)
    }
  }

  async function search(after = '0') {
    setBusy(true)
    setMessage('검색 중…')
    setBalance(undefined)
    setScope({ ...scope, sku: '' })
    try {
      setPage(await searchCatalog(scope.merchant, term, after, request))
      setMessage('')
    } catch (error) {
      setPage(undefined)
      if (error instanceof AccessError) disconnect()
      setMessage(error instanceof AccessError ? error.message : '상품 목록을 가져오지 못했습니다.')
    } finally {
      setBusy(false)
    }
  }

  async function submit(event: FormEvent) {
    event.preventDefault()
    setBusy(true)
    setBalance(undefined)
    setMessage('조회 중…')
    try {
      if (storeName) setBalance(await loadBalance(scope, request))
      else setStoreName(await connectStore(scope, request))
      setMessage('')
    } catch (error) {
      if (error instanceof AccessError) disconnect()
      setMessage(error instanceof AccessError || (error instanceof Error && error.constructor === Error)
        ? error.message : '서버에 연결할 수 없습니다. 연결 상태를 확인해 주세요.')
    } finally {
      setBusy(false)
    }
  }

  return <>
    {storeName ? <div className="line connected">
      <h2>{storeName} · 가맹점 {scope.merchant} / 매장 {scope.store}</h2>
      <button disabled={busy} onClick={() => {
        disconnect()
        setMessage('')
      }}>매장 변경</button>
    </div> : <>
      <p>로그인 후 가맹점과 매장 ID로 조회 권한을 확인하세요.</p>
      {import.meta.env.VITE_GATEWAY_LOGIN === 'true'
        ? <p><a href="/auth/login">가맹점 로그인</a></p>
        : <p>인증 게이트웨이 연결이 필요합니다. 샘플은 데모 데이터 탭에서 확인하세요.</p>}
    </>}
    {storeName && <MerchantDashboard key={revision} merchant={scope.merchant} busy={busy} run={manage} request={request} />}
    {storeName && <OrderHours key={scope.merchant + "-" + scope.store} merchant={scope.merchant} busy={busy} run={manage} request={request} />}
    {storeName && <OrderBrowser invalidateStock={() => setBalance(undefined)} merchant={scope.merchant} busy={busy} run={manage} request={request} />}
    {storeName && <section id="merchant-stock">
      <form onSubmit={event => { event.preventDefault(); void search() }}>
        <label>가맹점 상품명 또는 SKU 코드
          <input type="search" maxLength={120} disabled={busy} value={term} onChange={event => {
            setTerm(event.target.value)
            setPage(undefined)
            setMessage('')
            setBalance(undefined)
          }} />
        </label>
        <button disabled={busy}>상품 검색</button>
      </form>
      {page && <div className="results">
        {!page.items.length && <p>검색 결과가 없습니다.</p>}
        {page.items.map(item => <button key={item.skuId} disabled={busy}
          aria-pressed={scope.sku === item.skuId} onClick={() => {
            setScope({ ...scope, sku: item.skuId })
            setBalance(undefined)
            setMessage('')
          }}>
          {item.name} · {item.code} · {item.sellable ? '판매 중' : '판매 중지'}
        </button>)}
        {page.next && <button disabled={busy} onClick={() => void search(page.next ?? '0')}>다음 20건</button>}
      </div>}
      <small>상품을 선택한 뒤 아래에서 현재 매장의 재고를 조회하세요.</small>
    </section>}
    <form onSubmit={submit}>
      {fields.map(key =>
        <label key={key}>{{ merchant: '가맹점', store: '매장', sku: 'SKU' }[key]} ID
          <input required inputMode="numeric" disabled={busy} value={scope[key]}
            onChange={e => {
              setScope({ ...scope, [key]: e.target.value })
              setBalance(undefined)
              setMessage('')
            }} />
        </label>)}
      <button disabled={busy}>{storeName ? '조회' : '매장 연결'}</button>
    </form>
    {storeName && <Management key={scope.sku + ':' + Boolean(page)} scope={scope}
      item={page?.items.find(item => item.skuId === scope.sku)}
      request={request} busy={busy} run={manage} />}
    <div role="status">{message}</div>
    {balance && <Summary title={`SKU ${scope.sku}`} balance={balance} />}
    {balance && <StockAdjustment scope={scope} balance={balance} busy={busy} run={manage} request={request} />}
  </>
}

function App() {
  const [demo, setDemo] = useState(true)
  const [query, setQuery] = useState('')
  const [filter, setFilter] = useState<StockFilter>('all')
  const [sku, setSku] = useState('')
  const matches = filterProducts(samples, query, filter)
  const item = matches.find(product => product.sku === sku) ?? matches[0]
  return <>
    <header><div>Commerce <span>가맹점 관리</span></div></header>
    <main>
      <h1>{demo ? '재고 조회' : '상품·재고 및 주문 조회'}</h1>
      <div className="modes">
        <button aria-pressed={demo} onClick={() => setDemo(true)}>데모 데이터</button>
        <button aria-pressed={!demo} onClick={() => setDemo(false)}>API 조회</button>
      </div>
      {demo ? <>
        <MerchantDashboard demo />
        <OrderHours demo />
        <p>샘플 매장의 가상 데이터입니다.</p>
        <div id="sample-stock" className="catalog">
          <label>상품명 또는 SKU
            <input type="search" value={query} onChange={e => setQuery(e.target.value)} />
          </label>
          <label>재고 상태
            <select value={filter} onChange={e => setFilter(e.target.value as StockFilter)}>
              <option value="all">전체</option>
              <option value="normal">정상</option>
              <option value="low">재고 부족</option>
              <option value="unset">기준 미설정</option>
            </select>
          </label>
          <button onClick={() => { setQuery(''); setFilter('all'); setSku('') }}>초기화</button>
        </div>
        <p role="status">검색 결과 {matches.length}건</p>
        {item ? <>
          <label>상품 선택
            <select value={item.sku} onChange={e => setSku(e.target.value)}>
              {matches.map(s => <option key={s.sku} value={s.sku}>{s.name} · SKU {s.sku}</option>)}
            </select>
          </label>
          <Summary title={item.name} balance={item} />
        </> : <p>일치하는 상품이 없습니다. 검색어나 재고 상태를 변경해 주세요.</p>}
      </> : <Lookup />}
    </main>
  </>
}

createRoot(document.getElementById('root')!).render(<App />)
