export const weekdays = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY']
export type Hours = {
  version: number; enabled: boolean; days: string[]; opens: string; closes: string; holidays: string[]
}
type Request = (path: string, method?: string, body?: object) => Promise<unknown>

function validDate(day: string) {
  return typeof day === 'string' && /^[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(day)
    && Number.isFinite(Date.parse(day)) && new Date(day).toISOString().slice(0, 10) === day
}

export function validateHours(item: Hours) {
  if (!item || !Number.isSafeInteger(item.version) || item.version < 0 || typeof item.enabled !== 'boolean') {
    throw Error('영업 정책을 다시 조회하세요.')
  }
  if (!Array.isArray(item.days) || !item.days.every(day => weekdays.includes(day))
      || item.days.length !== new Set(item.days).size || (item.enabled && !item.days.length)) {
    throw Error('영업 요일을 확인하세요.')
  }
  if (![item.opens, item.closes].every(t => typeof t === 'string' && /^([01]\d|2[0-3]):[0-5]\d$/.test(t))
      || item.opens === item.closes) throw Error('시작과 종료 시간을 다르게 입력하세요.')
  if (!Array.isArray(item.holidays) || item.holidays.length > 100 || !item.holidays.every(validDate)
      || item.holidays.length !== new Set(item.holidays).size) {
    throw Error('휴일은 YYYY-MM-DD 형식으로 중복 없이 100개까지 입력하세요.')
  }
  const { version, enabled, days, opens, closes, holidays } = item
  return { version, enabled, days, opens, closes, holidays }
}

export async function orderHours(merchant: string, request: Request, update?: Hours): Promise<Hours> {
  if (!/^[1-9]\d{0,18}$/.test(merchant) || BigInt(merchant) > 9223372036854775807n) {
    throw Error('가맹점 ID를 확인하세요.')
  }
  const path = '/api/merchants/' + merchant + '/order-hours'
  const result = (update ? await request(path, 'PUT', validateHours(update)) : await request(path)) as {
    success: boolean; data: Hours
  }
  if (result?.success !== true || (update && result.data?.version !== update.version + 1)) {
    throw Error('영업 정책을 다시 조회하세요.')
  }
  return validateHours(result.data)
}
