import { useState, type FormEvent } from 'react'
import { skuOptions, type Entry } from './catalog'
import type { Scope } from './inventory'
import { price, quantity, readOffer } from './management'

type Props = {
  scope: Scope
  item?: Entry
  busy: boolean
  run: (action: () => Promise<void>, refresh: boolean) => void
  request: (path: string, method?: string, body?: object) => Promise<unknown>
}

function OptionFields() {
  const [count, setCount] = useState(1)
  return <details className="sku-options">
    <summary>SKU 옵션 설정 (선택)</summary>
    {Array.from({ length: count }, (_, i) => <div key={i}>
      <label>옵션명 {i + 1}<input name={'key' + i} maxLength={32} placeholder="색상" /></label>
      <label>옵션값 {i + 1}<input name={'value' + i} maxLength={32} placeholder="검정" /></label>
    </div>)}
    {count < 8 && <button type="button" onClick={() => setCount(count + 1)}>옵션 추가</button>}
    <small>양쪽이 빈 행은 제외합니다. 등록 후 옵션은 변경할 수 없습니다.</small>
  </details>
}

export function Management({ scope, item, busy, run, request }: Props) {
  const [offer, setOffer] = useState<ReturnType<typeof readOffer>>()
  const base = '/api/merchants/' + scope.merchant
  const products = base + '/catalog/products'
  const stock = base + '/stores/' + scope.store + '/skus/' + scope.sku
  const threshold = stock + '/shortage-threshold'
  const offerPath = base + '/catalog/skus/' + scope.sku + '/offer'

  function save(action: (field: (name: string) => string) => Promise<unknown>) {
    return (event: FormEvent<HTMLFormElement>) => {
      event.preventDefault()
      const form = event.currentTarget
      const fields = new FormData(form)
      run(async () => {
        await action(name => String(fields.get(name) ?? '').trim())
        form.reset()
        setOffer(undefined)
      }, true)
    }
  }

  function registration(existing?: Entry) {
    return <form onSubmit={save(field => {
      const options = skuOptions(Array.from({ length: 8 }, (_, i) => [field('key' + i), field('value' + i)]))
      const sku = { options, code: field('code'), unitPrice: price(field('price')), currency: field('currency') }
      return existing ? request(products + '/' + existing.productId + '/skus', 'POST', sku)
        : request(products, 'POST', { ...sku, name: field('name') })
    })}>
      {!existing && <label>상품명<input name="name" required maxLength={120} /></label>}
      <label>SKU 코드<input name="code" required pattern="[A-Z0-9\-]+" maxLength={64} placeholder="BAG-01" /></label>
      <label>판매가<input name="price" required inputMode="decimal" /></label>
      <label>통화<input name="currency" defaultValue="KRW" required pattern="[A-Z]{3}" /></label>
      <OptionFields />
      <button>{existing ? 'SKU 추가' : '상품과 첫 SKU 등록'}</button>
    </form>
  }

  return <fieldset disabled={busy}>
    <legend>가맹점 상품 관리</legend>
    <details><summary>신규 상품 등록</summary>{registration()}</details>
    {item && <>
      <h2>{item.name} · {item.code}</h2>
      {Object.entries(item.options ?? {}).map(([name, value]) =>
        <div className="sku-value" key={name}>{name} · {value}</div>)}
      <details><summary>상품명 변경 및 SKU 추가</summary>
        <form onSubmit={save(field => request(products + '/' + item.productId + '/name', 'PUT',
          { previousName: item.name, name: field('name') }))}>
          <label>새 상품명 (전체 SKU 적용)<input required name="name" defaultValue={item.name} maxLength={120} /></label>
          <button>상품명 변경</button>
        </form>
        {registration(item)}
      </details>
      <button type="button" onClick={() => {
        setOffer(undefined)
        run(async () => setOffer(readOffer(await request(offerPath))), false)
      }}>판매 조건 불러오기</button>
      {offer && <form onSubmit={save(field => request(offerPath, 'PUT', {
        version: offer.version, currency: offer.currency, unitPrice: price(field('price')),
        sellable: field('sellable') === 'yes',
      }))}>
        <label>판매가 ({offer.currency})<input required name="price" inputMode="decimal" defaultValue={offer.unitPrice} /></label>
        <label>판매 상태<select name="sellable" defaultValue={offer.sellable ? 'yes' : 'no'}>
          <option value="yes">판매 중</option><option value="no">판매 중지</option>
        </select></label>
        <button>판매 조건 저장</button>
      </form>}
      <h2>매장 {scope.store} 재고 설정</h2>
      <form onSubmit={save(field => request(stock + '/balance', 'POST', { initialOnHand: quantity(field('initial')) }))}>
        <label>최초 보유 수량<input required name="initial" inputMode="numeric" /></label>
        <button>최초 재고 등록</button>
      </form>
      <form onSubmit={save(field => request(threshold, 'PUT', { threshold: quantity(field('threshold')) }))}>
        <label>부족 기준 수량<input required name="threshold" inputMode="numeric" /></label>
        <button>기준 저장</button>
      </form>
      <button type="button" onClick={() => {
        if (window.confirm(item.code + '의 재고 부족 기준을 해제할까요?')) {
          run(async () => { await request(threshold, 'DELETE') }, true)
        }
      }}>기준 해제</button>
    </>}
  </fieldset>
}
