import { useState } from 'react'
import { orderHours, validateHours, weekdays, type Hours } from './hours'
import './hours.css'

type Props = { demo: true } | {
  demo?: false
  merchant: string
  busy: boolean
  run: (action: () => Promise<void>, refresh: boolean) => void
  request: Parameters<typeof orderHours>[1]
}

const sample: Hours = {
  version: 0, enabled: true, days: weekdays.slice(0, 5), opens: '09:00', closes: '18:00', holidays: [],
}

export function OrderHours(props: Props) {
  const [draft, setDraft] = useState<Hours | undefined>(props.demo ? sample : undefined)
  const [dates, setDates] = useState('')
  const [message, setMessage] = useState('')
  const busy = !props.demo && props.busy

  function show(value: Hours) {
    setDraft(value)
    setDates(value.holidays.join(', '))
  }

  function save() {
    if (!draft) return
    let update: Hours
    try {
      update = validateHours(draft.enabled
        ? { ...draft, holidays: dates.trim() ? dates.split(',').map(s => s.trim()) : [] }
        : { ...sample, enabled: false, version: draft.version, days: [] })
    } catch (error) {
      setMessage(error instanceof Error ? error.message : '설정을 확인하세요.')
      return
    }
    if (props.demo) {
      show({ ...update, version: update.version + 1 })
      setMessage('데모에 반영했습니다. 탭 이동 시 초기화됩니다.')
    } else {
      setMessage('')
      props.run(async () => {
        show(await orderHours(props.merchant, props.request, update))
        setMessage('영업 정책 저장 완료')
      }, false)
    }
  }

  return <section className="order-hours">
    <h2>가맹점 주문 접수 시간</h2>
    <p>모든 매장에 각 매장의 현지 시각으로 적용합니다. 자정을 넘기면 시작 요일을 기준으로 합니다.</p>
    {!props.demo && <button disabled={busy} onClick={() => {
      setMessage('')
      setDraft(undefined)
      props.run(async () => show(await orderHours(props.merchant, props.request)), false)
    }}>{draft ? '영업 정책 다시 조회' : '영업 정책 조회'}</button>}
    {draft && <form onSubmit={event => { event.preventDefault(); save() }} onChange={() => setMessage('')}>
      <fieldset disabled={busy}>
        <legend>접수 설정 · 버전 {draft.version}</legend>
        <label>시간 제한
          <select value={draft.enabled ? 'on' : 'off'} onChange={e => setDraft({ ...draft, enabled: e.target.value === 'on' })}>
            <option value="on">영업시간에만 접수</option><option value="off">제한 해제 및 일정 삭제</option>
          </select>
        </label>
        {draft.enabled && <>
          <div className="modes" role="group" aria-label="영업 요일">
            {weekdays.map((day, i) => <button key={day} type="button" aria-pressed={draft.days.includes(day)}
              onClick={() => {
                setMessage('')
                setDraft({ ...draft, days: draft.days.includes(day)
                  ? draft.days.filter(d => d !== day) : [...draft.days, day] })
              }}>{'월화수목금토일'[i]}</button>)}
          </div>
          <div className="times">
            <label>접수 시작<input required type="time" value={draft.opens} onChange={e => setDraft({ ...draft, opens: e.target.value })} /></label>
            <label>접수 종료<input required type="time" value={draft.closes} onChange={e => setDraft({ ...draft, closes: e.target.value })} /></label>
          </div>
          <label>휴일 (쉼표로 구분, 최대 100일)
            <input value={dates} placeholder="2027-01-01, 2027-03-01" onChange={e => setDates(e.target.value)} />
          </label>
        </>}
        <button type="submit">{props.demo ? '데모 적용' : '영업 정책 저장'}</button>
      </fieldset>
    </form>}
    <div role="status">{message}</div>
  </section>
}
