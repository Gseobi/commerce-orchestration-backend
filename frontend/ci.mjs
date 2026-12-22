import { execFileSync } from 'node:child_process'
import { readdirSync } from 'node:fs'
import { selectedTests } from './scope.mjs'

const paths = execFileSync('git', ['diff', '--no-renames', '--name-only', '-z', '--relative', 'HEAD^1', 'HEAD'],
  { encoding: 'utf8' }).split('\0').filter(Boolean)
const tests = readdirSync('tests').filter(file => file.endsWith('.mjs'))
const selected = selectedTests(paths, tests)
console.log('Frontend tests:', selected)
execFileSync(process.execPath, ['--test', ...selected.map(file => 'tests/' + file)], { stdio: 'inherit' })
