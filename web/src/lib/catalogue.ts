export const CATEGORIES = [
  { slug: '', label: 'All' },
  { slug: 'audio', label: 'Audio' },
  { slug: 'cellar', label: 'Cellar' },
  { slug: 'desk', label: 'Desk' },
  { slug: 'keyboards', label: 'Keyboards' },
]

export const SORTS = [
  { value: 'newest', label: 'Newest' },
  { value: 'price_asc', label: 'Price, low to high' },
  { value: 'price_desc', label: 'Price, high to low' },
  { value: 'name', label: 'Name' },
]

export type CatalogueSearch = { category: string; sort: string; q: string; page: number }

export const DEFAULT_SEARCH: CatalogueSearch = { category: '', sort: 'newest', q: '', page: 0 }

/**
 * The address bar is user input, so the catalogue's state is read from it through one
 * validator: anything unknown falls back to the default instead of reaching the API,
 * a page is a whole number from 0, and the search text is capped.
 */
export function parseCatalogueSearch(raw: Record<string, unknown>): CatalogueSearch {
  const category = typeof raw.category === 'string' && CATEGORIES.some((c) => c.slug === raw.category) ? raw.category : ''
  const sort = typeof raw.sort === 'string' && SORTS.some((s) => s.value === raw.sort) ? raw.sort : 'newest'
  const q = typeof raw.q === 'string' ? raw.q.slice(0, 64) : ''
  const n = typeof raw.page === 'number' ? raw.page : typeof raw.page === 'string' ? Number(raw.page) : 0
  const page = Number.isInteger(n) && n >= 0 && n <= 10_000 ? n : 0
  return { category, sort, q, page }
}
