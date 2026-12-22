// Shared entry points, tooling and unknown paths require the complete suite.
export function selectedTests(paths, tests) {
  const selected = new Set()
  for (const path of paths) {
    const match = /^(?:src\/(inventory|catalog|management|orders|dashboard)\.ts|tests\/(inventory|catalog|management|orders|dashboard)\.mjs)$/.exec(path)
    if (!match) return tests
    const name = (match[1] || match[2]) + '.mjs'
    if (!tests.includes(name)) return tests
    selected.add(name)
  }
  return selected.size ? [...selected] : tests
}
