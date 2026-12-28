// Only the loopback preview serves this page. No fixtures are shipped in dist.
import { preview } from 'vite'
import { execFile } from 'node:child_process'
import { mkdtemp, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { promisify } from 'node:util'
import { exercise } from './browser-flow.mjs'

const profile = await mkdtemp(join(tmpdir(), 'merchant-ui-'))
const server = await preview({
  preview: { host: '127.0.0.1', port: 0, open: false },
  plugins: [{
    name: 'browser-fixture',
    configurePreviewServer(server) {
      server.middlewares.use('/check', (_, res) => {
        res.setHeader('Content-Type', 'text/html; charset=utf-8')
        res.end(`<!doctype html><body><output>pending</output>
          <script>
          const result = document.querySelector('output')
          ;(${exercise})().then(() => result.textContent = 'passed',
            error => result.textContent = String(error))
          </script>`)
      })
    },
  }],
})
try {
  const { port } = server.httpServer.address()
  const { stdout } = await promisify(execFile)(process.env.CHROME_BIN || 'google-chrome', [
    '--headless', '--disable-background-networking', '--no-first-run',
    '--user-data-dir=' + profile, '--virtual-time-budget=30000', '--dump-dom',
    'http://127.0.0.1:' + port + '/check',
  ], { timeout: 60000 })
  const result = stdout.match(/<output>(.*?)<\/output>/s)?.[1]
  if (result !== 'passed') throw Error('Browser checks failed: ' + result)
  console.log('Merchant browser checks passed: 360, 680, 681, 1280 px')
} finally {
  await server.close()
  await rm(profile, { recursive: true, force: true, maxRetries: 3 })
}
