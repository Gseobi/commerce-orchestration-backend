import assert from 'node:assert/strict'
import test from 'node:test'
import { selectedTests } from '../scope.mjs'

test('isolate feature tests, combine mixed modules and retain shared checks', () => {
  const all = ['catalog.mjs', 'inventory.mjs', 'scope.mjs']
  assert.deepEqual(selectedTests(["src/dashboard.ts"], [...all, "dashboard.mjs"]), ["dashboard.mjs"])
  assert.deepEqual(selectedTests(["src/orders.ts"], [...all, "orders.mjs"]), ["orders.mjs"])
  assert.deepEqual(selectedTests(["src/hours.ts"], [...all, "hours.mjs"]), ["hours.mjs"])
  assert.deepEqual(selectedTests(['src/inventory.ts'], all), ['inventory.mjs'])
  assert.deepEqual(selectedTests(['src/catalog.ts', 'tests/inventory.mjs'], all), all.slice(0, 2))
  for (const paths of [[], ['src/main.tsx'], ['src/new.ts'], ['package.json']]) {
    assert.deepEqual(selectedTests(paths, all), all)
  }
})
