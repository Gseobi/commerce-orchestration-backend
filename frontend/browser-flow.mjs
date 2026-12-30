// Runs in the test page, using a fresh app frame for each CSS viewport.
export async function exercise() {
  for (const width of [360, 680, 681, 1280]) {
    const frame = document.createElement('iframe')
    frame.width = width
    frame.height = 900
    frame.src = '/'
    await new Promise(resolve => {
      frame.onload = resolve
      document.body.append(frame)
    })
    const win = frame.contentWindow
    const doc = frame.contentDocument
    const all = selector => [...doc.querySelectorAll(selector)]
    const check = (ok, label) => { if (!ok) throw Error(width + 'px ' + label) }
    const sleep = ms => new Promise(resolve => setTimeout(resolve, ms))
    async function wait(label) {
      for (let i = 0; i < 100; i++) {
        if (doc.body.innerText.includes(label)) return
        await sleep(20)
      }
      check(false, 'missing ' + label)
    }
    function click(label) {
      const target = all('button, summary').find(el => el.innerText.trim() === label && el.offsetWidth)
      check(target && !target.disabled, 'cannot click ' + label)
      target.focus()
      check(doc.activeElement === target, 'focus ' + label)
      target.click()
    }
    function fill(label, value) {
      const input = all('label').find(el => el.offsetWidth && el.innerText.trim() === label)?.control
      check(input && !input.disabled, 'cannot fill ' + label)
      input.focus()
      check(doc.activeElement === input, 'focus ' + label)
      Object.getOwnPropertyDescriptor(win.HTMLInputElement.prototype, 'value').set.call(input, value)
      input.dispatchEvent(new win.Event('input', { bubbles: true }))
    }
    function layout(name) {
      const root = doc.documentElement
      check(win.innerWidth === width && root.scrollWidth <= root.clientWidth, name + ' overflow')
      // Chrome may retain layout boxes inside a collapsed details element.
      const controls = all('button, input, select').filter(el => el.checkVisibility({
        contentVisibilityAuto: true, visibilityProperty: true,
      }) && !el.closest('details:not([open])'))
      const label = el => el.name || el.innerText.slice(0, 24) || el.tagName
      controls.forEach((el, i) => {
        const a = el.getBoundingClientRect()
        for (const other of controls.slice(i + 1)) {
          const b = other.getBoundingClientRect()
          const dx = Math.min(a.right, b.right) - Math.max(a.left, b.left)
          const dy = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top)
          check(dx <= 1 || dy <= 1, name + ' overlap ' + label(el) + ' / ' + label(other) + ' ' + dx + 'x' + dy)
        }
      })
    }
    let attempts = 0
    let cancellations = 0
    let revoked = false
    const name = 'LONG-SKU-' + 'A'.repeat(108)
    const order = { merchantId: 1, orderId: 44, totalAmount: 100, status: 'CREATED', currency: 'KRW' }
    const reply = data => Response.json({ success: true, data })
    const prefix = '/api/merchants/1'
    win.fetch = async (url, { method, body }) => {
      const path = url.slice(prefix.length)
      if (revoked) return new Response(null, { status: 403 })
      if (url === prefix + '/order-hours') {
        if (method === 'GET') return reply({
          version: 4, enabled: true, days: ['MONDAY'], opens: '09:00', closes: '18:00', holidays: [],
        })
        const input = JSON.parse(body)
        check(method === 'PUT' && input.version === 4 && input.days.includes('TUESDAY'), 'hours update')
        return reply({ ...input, version: 5 })
      }
      if (url.startsWith(prefix) && method === 'GET') {
        if (path === '/stores/2' || path === '/stores/3') {
          return reply({ merchantId: 1, id: Number(path.at(-1)), name: 'Store-' + path.at(-1) })
        }
        if (path === '/catalog/skus?q=&after=0') return reply({ items: [
          { productId: '9', skuId: '7', code: 'SKU-7', name, sellable: true },
        ] })
        if (path === '/stores/2/skus/7/availability') {
          return reply({ onHand: 10, reserved: 1, available: 9, shortage: false, threshold: 2 })
        }
        if (path === '/orders?before=0') return reply({ items: [{ ...order, orderId: '44', totalAmount: '100' }] })
        if (path === '/orders/44') return reply(order)
        if (path === '/orders/44/reservations') {
          return reply([{ storeId: '2', skuId: '7', quantity: 1, status: 'RELEASED' }])
        }
      }
      if (method === 'POST' && url === prefix + '/stores/2/skus/7/adjustments') {
        attempts++
        const change = JSON.parse(body)
        check(change.quantity === 2 && change.expected === 10 && change.kind === 'IN', 'adjustment')
        await sleep(120)
        return attempts === 1 ? new Response(null, { status: 409 }) : reply({})
      }
      if (method === 'POST' && url === prefix + '/orders/44/cancel') {
        cancellations++
        return reply({ ...order, status: 'CANCELLED' })
      }
      throw Error('Unexpected request ' + url)
    }
    await wait('API 조회')
    const metric = doc.querySelector('.metric select')
    metric.value = '승인액'
    metric.dispatchEvent(new win.Event('change', { bubbles: true }))
    await wait('USD')
    await wait('KRW')
    layout('demo')
    click('API 조회')
    await wait('매장 연결')
    async function connect(store) {
      fill('가맹점 ID', '1')
      await sleep(20)
      fill('매장 ID', store)
      await sleep(20)
      click('매장 연결')
      await wait('Store-' + store)
    }
    await connect('2')
    click('영업 정책 조회')
    await wait('접수 설정 · 버전 4')
    click('화')
    await sleep(20)
    layout('hours')
    click('영업 정책 저장')
    await wait('접수 설정 · 버전 5')
    click('신규 상품 등록')
    click('SKU 옵션 설정 (선택)')
    fill('옵션명 1', '색상')
    fill('옵션값 1', '검정')
    layout('options')
    click('상품 검색')
    await wait(name)
    doc.querySelector('#merchant-stock .results button').click()
    await sleep(20)
    for (const result of ['다른 변경', '저장했습니다']) {
      const previous = doc.querySelector('input[name=reference]')
      click('조회')
      for (let i = 0; i < 100; i++) {
        const next = doc.querySelector('input[name=reference]:enabled')
        if (next && next !== previous) break
        await sleep(20)
      }
      check(doc.querySelector('input[name=reference]:enabled') && !previous?.isConnected, 'stock form not refreshed')
      fill('변동 수량', '2')
      fill('전표 번호', 'IN-1')
      await wait('보유 10 → 12개')
      layout('stock')
      click('재고 반영')
      await sleep(20)
      check(doc.querySelector('input[name=reference]').matches(':disabled'), 'write pending')
      await wait(result)
    }
    check(attempts === 2, 'unexpected adjustment count')
    click('최근 주문 조회')
    await wait('주문 #44')
    doc.querySelector('.order-row').click()
    await wait('주문 상세')
    layout('detail')
    win.confirm = () => true
    click('주문 취소')
    await wait('예약 해제')
    check(cancellations === 1 && doc.body.innerText.includes('CANCELLED'), 'cancel')
    click('매장 변경')
    await wait('매장 연결')
    await connect('3')
    check(!doc.body.innerText.includes('접수 설정 · 버전 5'), 'stale hours')
    check(!doc.body.innerText.includes('주문 #44') && !doc.body.innerText.includes(name), 'stale store')
    fill('SKU ID', '7')
    await sleep(20)
    revoked = true
    click('조회')
    await wait('권한이 없습니다')
    revoked = false
    await connect('2')
    check(doc.querySelector('main > form input').value === '', 'stale SKU')
    frame.remove()
  }
}
