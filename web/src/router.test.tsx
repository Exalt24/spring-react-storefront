import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider } from '@tanstack/react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { StorefrontError } from './lib/api'
import { parseCatalogueSearch } from './lib/catalogue'
import { makeRouter } from './router'

const api = vi.hoisted(() => ({
  browseProducts: vi.fn(),
  createCart: vi.fn(),
  getCart: vi.fn(),
  addToCart: vi.fn(),
  setQuantity: vi.fn(),
  removeFromCart: vi.fn(),
  getAgeStatus: vi.fn(),
}))
vi.mock('./lib/api', async (original) => ({ ...(await original<typeof import('./lib/api')>()), ...api }))

const emptyPage = { items: [], page: 0, size: 12, totalItems: 30, totalPages: 3, hasNext: true }
const cart = { cartToken: 't', lines: [], totalQuantity: 0, subtotalCents: 0, shippingCents: 0, taxCents: 0, totalCents: 0, currency: 'USD' }

beforeEach(() => {
  vi.clearAllMocks()
  localStorage.setItem('storefront.cartToken', 't')
  api.browseProducts.mockResolvedValue(emptyPage)
  api.getCart.mockResolvedValue(cart)
})

const mount = async (url: string) => {
  const router = makeRouter(url)
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  await screen.findByRole('heading', { name: 'Storefront' })
  return router
}

describe('an age restricted product', () => {
  it('opens the age check when the server refuses the add to cart', async () => {
    api.browseProducts.mockResolvedValue({
      ...emptyPage,
      items: [{ sku: 'CEL-4001', name: 'Tasting Set', priceCents: 5400, currency: 'USD', imageUrl: null, inStock: true, categorySlug: 'cellar', minAge: 18, hasVideo: true }],
    })
    api.addToCart.mockRejectedValue(new StorefrontError({ code: 'AGE_VERIFICATION_REQUIRED', message: 'Verify that you are 18 or over first.', fieldErrors: {}, timestamp: '' }))
    api.getAgeStatus.mockResolvedValue({ available: true, ageThreshold: 0, expiresAt: null })
    await mount('/')

    await userEvent.click(await screen.findByRole('button', { name: 'Add Tasting Set to cart' }))

    expect(await screen.findByRole('button', { name: 'Verify with AgeVerif' })).toBeInTheDocument()
  })
})

describe('parseCatalogueSearch', () => {
  it('keeps valid values', () => {
    expect(parseCatalogueSearch({ category: 'audio', sort: 'price_asc', q: 'cable', page: 2 })).toEqual({ category: 'audio', sort: 'price_asc', q: 'cable', page: 2 })
  })
  it('falls back for an unknown category or sort, so they never reach the API', () => {
    expect(parseCatalogueSearch({ category: 'nope', sort: 'drop table' })).toEqual({ category: '', sort: 'newest', q: '', page: 0 })
  })
  it('accepts a page given as text, as it arrives from the address', () => {
    expect(parseCatalogueSearch({ page: '3' }).page).toBe(3)
  })
  it('rejects a negative, fractional, huge or non numeric page', () => {
    for (const page of [-1, 1.5, 99999, 'x', NaN, null]) expect(parseCatalogueSearch({ page }).page).toBe(0)
  })
  it('caps the search text at 64 characters and ignores a non string', () => {
    expect(parseCatalogueSearch({ q: 'a'.repeat(200) }).q).toHaveLength(64)
    expect(parseCatalogueSearch({ q: { x: 1 } }).q).toBe('')
  })
})

describe('the catalogue route', () => {
  it('loads the catalogue for the filters in the address', async () => {
    await mount('/?category=audio&sort=price_asc&q=cable&page=1')
    await waitFor(() => expect(api.browseProducts).toHaveBeenCalledWith({ category: 'audio', sort: 'price_asc', query: 'cable', page: 1 }))
    expect(screen.getByRole('button', { name: 'Audio' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByLabelText('Sort by')).toHaveValue('price_asc')
  })

  it('treats a hand edited address as untrusted: bad values become the defaults', async () => {
    const router = await mount('/?category=%3Cscript%3E&sort=zzz&page=-4')
    await waitFor(() => expect(api.browseProducts).toHaveBeenCalledWith({ category: '', sort: 'newest', query: '', page: 0 }))
    // the route's own validated copy, which is what the page reads
    expect(router.state.matches.at(-1)?.search).toEqual({ category: '', sort: 'newest', q: '', page: 0 })
  })

  it('goes back to the first page when the sort or the search text changes', async () => {
    const router = await mount('/?page=2')
    await userEvent.selectOptions(screen.getByLabelText('Sort by'), 'name')
    await waitFor(() => expect(router.state.location.search).toEqual({ sort: 'name' }))
    await userEvent.type(screen.getByLabelText('Search products'), 'x')
    await waitFor(() => expect(router.state.location.search).toEqual({ sort: 'name', q: 'x' }))
    expect(router.state.location.search).not.toHaveProperty('page')
  })

  it('also resets the page when the search text changes on its own', async () => {
    const router = await mount('/?page=2')
    await userEvent.type(screen.getByLabelText('Search products'), 'x')
    await waitFor(() => expect(router.state.location.search).toEqual({ q: 'x' }))
  })

  it('writes a click on a category into the address and resets the page in the same step', async () => {
    const router = await mount('/?page=2')
    await userEvent.click(screen.getByRole('button', { name: 'Keyboards' }))
    await waitFor(() => expect(router.state.location.search).toEqual({ category: 'keyboards' }))
    await waitFor(() => expect(api.browseProducts).toHaveBeenLastCalledWith({ category: 'keyboards', sort: 'newest', query: '', page: 0 }))
  })

  it('keeps the other filters when one changes', async () => {
    const router = await mount('/?category=desk&sort=name')
    await userEvent.selectOptions(screen.getByLabelText('Sort by'), 'price_desc')
    await waitFor(() => expect(router.state.location.search).toEqual({ category: 'desk', sort: 'price_desc' }))
  })

  it('moves to the next page through the address', async () => {
    const router = await mount('/?category=audio')
    await userEvent.click(await screen.findByRole('button', { name: 'Next' }))
    await waitFor(() => expect(router.state.location.search).toEqual({ category: 'audio', page: 1 }))
  })

  it('replaces the history entry, so Back does not walk through every keystroke', async () => {
    const router = await mount('/')
    const before = router.history.length
    await userEvent.type(screen.getByLabelText('Search products'), 'ab')
    await waitFor(() => expect(router.state.location.search).toEqual({ q: 'ab' }))
    expect(router.history.length).toBe(before)
  })
})
