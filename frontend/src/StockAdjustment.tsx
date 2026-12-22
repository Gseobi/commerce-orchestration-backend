import { useState, type FormEvent } from 'react'
import { changes, parseHistory, preview, storePath, type Balance, type Kind, type Movement, type Scope } from './inventory'

type Props = {
  scope: Scope
  balance: Balance
  busy: boolean
  run: (action: () => Promise<void>, refresh: boolean) => void
  request: (path: string, method?: string, body?: object) => Promise<unknown>
}

export function StockAdjustment({ scope, balance, busy, run, request }: Props) {
  const [kind, setKind] = useState<Kind>('IN')
  const [input, setInput] = useState('')
  const [rows, setRows] = useState<Movement[]>()
  const path = storePath(scope) + '/skus/' + scope.sku + '/adjustments'
  const next = preview(balance, kind, input)

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (next === null || busy) return
    const reference = new FormData(event.currentTarget).get('reference')
    const body = { reference, kind, quantity: Number(input), expected: balance.onHand }
    run(async () => { await request(path, 'POST', body) }, true)
  }

  function history(before = '0') {
    run(async () => setRows(parseHistory(await request(path + '?before=' + before))), false)
  }

  return <fieldset disabled={busy}>
    <legend>수동 재고 조정 · SKU {scope.sku}</legend>
    <p>입고와 출고는 변동 수량을, 실사는 예약분을 포함한 전체 보유 수량을 입력하세요.</p>
    <form onSubmit={submit}>
      <label>유형<select value={kind} onChange={e => { setKind(e.target.value as Kind); setInput('') }}>
        {Object.entries(changes).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
      </select></label>
      <label>{kind === 'COUNT' ? '실사 총수량' : '변동 수량'}
        <input required inputMode="numeric" value={input} onChange={e => setInput(e.target.value)} />
      </label>
      <label>전표 번호<input name="reference" required maxLength={64} pattern="[A-Za-z0-9_\-]+" placeholder="IN-2026-001" /></label>
      <button disabled={next === null}>재고 반영</button>
    </form>
    <p aria-live="polite">{next === null ? '수량을 확인하세요. 예약 수량보다 적게 남길 수 없습니다.'
      : `보유 ${balance.onHand} → ${next}개 · 판매 가능 ${next - balance.reserved}개`}</p>
    <small>전표 번호는 영문·숫자·밑줄·하이픈으로 입력하세요. 응답이 없으면 새 번호로 재전송하기 전에 이력을 확인하세요.</small>
    <div className="results">
      <button type="button" onClick={() => history()}>최근 수동 전표 조회</button>
      {rows?.length === 0 && <p>표시할 전표가 없습니다.</p>}
      {rows?.map(row => <article key={row.id}>
        <b>{changes[row.kind]} · {row.reference}</b>
        <div>{row.previous} → {row.resulting}개</div>
        <small>{new Date(row.createdAt).toLocaleString('ko-KR')}</small>
      </article>)}
      {rows?.length === 20 && <button type="button" onClick={() => history(rows[19].id)}>이전 전표</button>}
    </div>
  </fieldset>
}
