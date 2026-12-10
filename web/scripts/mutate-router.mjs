// LIFESPAN: permanent
// Breaks one rule of the address-driven catalogue at a time and requires `npm test` to go red; the files are restored byte for byte.
// Run: node scripts/mutate-router.mjs
import { readFileSync, writeFileSync } from 'node:fs'
import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import { dirname, join } from 'node:path'

const root = join(dirname(fileURLToPath(import.meta.url)), '..')
const files = { cat: join(root, 'src/lib/catalogue.ts'), app: join(root, 'src/App.tsx'), router: join(root, 'src/router.tsx') }
const originals = Object.fromEntries(Object.entries(files).map(([k, p]) => [k, readFileSync(p, 'utf8').replace(/\r\n/g, '\n')]))

const mutants = [
  ['cat', 'unknown category passes through', "CATEGORIES.some((c) => c.slug === raw.category) ? raw.category : ''", 'raw.category : \'\''],
  ['cat', 'unknown sort passes through', "SORTS.some((s) => s.value === raw.sort) ? raw.sort : 'newest'", "raw.sort : 'newest'"],
  ['cat', 'search text not capped', 'raw.q.slice(0, 64)', 'raw.q'],
  ['cat', 'a page given as text is dropped', "typeof raw.page === 'string' ? Number(raw.page) : 0", '0'],
  ['cat', 'negative pages allowed', 'Number.isInteger(n) && n >= 0 &&', 'Number.isInteger(n) &&'],
  ['cat', 'fractional pages allowed', 'Number.isInteger(n) && n >= 0 && n <= 10_000', 'n >= 0 && n <= 10_000'],
  ['cat', 'huge pages allowed', ' && n <= 10_000', ''],
  ['app', 'changing a filter keeps the old page', 'go({ category: c.slug, page: 0 })', 'go({ category: c.slug })'],
  ['app', 'new sort keeps the old page', 'go({ sort: e.target.value, page: 0 })', 'go({ sort: e.target.value })'],
  ['app', 'typing in search keeps the old page', 'go({ q: e.target.value, page: 0 })', 'go({ q: e.target.value })'],
  ['app', 'every keystroke adds a history entry', 'replace: true', 'replace: false'],
  ['router', 'defaults are written into the address', "  search: { middlewares: [stripSearchParams<CatalogueSearch>(DEFAULT_SEARCH) as never] },", ''],
  ['app', 'a change drops the other filters', 'search: { ...search, ...change }', 'search: { ...change }'],
  ['router', 'the route does not validate the address', 'validateSearch: (raw) => parseCatalogueSearch(raw),', 'validateSearch: (raw) => raw as never,'],
]

const run = () => spawnSync('npx', ['vitest', 'run'], { cwd: root, shell: true, encoding: 'utf8' })
const restore = () => { for (const [k, p] of Object.entries(files)) writeFileSync(p, originals[k]) }

const base = run()
if (base.status !== 0) { console.error('baseline is red'); process.exit(2) }
let caught = 0
const survivors = []
try {
  for (const [file, name, find, replace] of mutants) {
    if (originals[file].split(find).length !== 2) { survivors.push(`${name} (anchor not found exactly once)`); console.log(`STALE    ${name}`); continue }
    writeFileSync(files[file], originals[file].replace(find, replace))
    const r = run()
    restore()
    if (r.status !== 0) { caught++; console.log(`caught   ${name}`) } else { survivors.push(name); console.log(`SURVIVED ${name}`) }
  }
} finally { restore() }
console.log(`\n${caught} of ${mutants.length} mutants caught, ${survivors.length} survived`)
if (survivors.length) { console.log(survivors.join('\n')); process.exit(1) }
