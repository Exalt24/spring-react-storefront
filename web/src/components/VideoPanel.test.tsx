import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import type { ProductSummary } from '../lib/api'
import { VideoPanel } from './VideoPanel'

const api = vi.hoisted(() => ({ getAgeStatus: vi.fn(), endAgeSession: vi.fn() }))
vi.mock('../lib/api', async (original) => ({ ...(await original<typeof import('../lib/api')>()), ...api }))
vi.mock('./VideoPlayer', () => ({ default: ({ src }: { src: string }) => <p>player {src}</p> }))

const open: ProductSummary = {
  sku: 'AUD-1001',
  name: 'Studio Monitor Headphones',
  priceCents: 12900,
  currency: 'USD',
  imageUrl: null,
  inStock: true,
  categorySlug: 'audio',
  minAge: null,
  hasVideo: true,
}
const restricted: ProductSummary = { ...open, sku: 'CEL-4001', name: 'Tasting Set', categorySlug: 'cellar', minAge: 18 }

const notVerified = { available: true, ageThreshold: 0, expiresAt: null }
const verified = { available: true, ageThreshold: 18, expiresAt: 1_900_000_000 }

function show(product: ProductSummary) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <VideoPanel product={product} onClose={() => {}} />
    </QueryClientProvider>,
  )
}

beforeEach(() => vi.clearAllMocks())
afterEach(() => vi.restoreAllMocks())

describe('VideoPanel', () => {
  it('plays an open video without asking about age', async () => {
    show(open)

    expect(await screen.findByText('player /api/media/AUD-1001/master.m3u8')).toBeInTheDocument()
    expect(api.getAgeStatus).not.toHaveBeenCalled()
  })

  it('shows the age check instead of the player until the shopper is verified', async () => {
    api.getAgeStatus.mockResolvedValue(notVerified)
    show(restricted)

    expect(await screen.findByRole('button', { name: 'Verify with AgeVerif' })).toBeInTheDocument()
    expect(screen.queryByText(/^player /)).not.toBeInTheDocument()
  })

  it('opens AgeVerif in its own window from the click', async () => {
    api.getAgeStatus.mockResolvedValue(notVerified)
    const openWindow = vi.spyOn(window, 'open').mockReturnValue(window)
    show(restricted)

    await userEvent.click(await screen.findByRole('button', { name: 'Verify with AgeVerif' }))

    expect(openWindow).toHaveBeenCalledWith('/api/age/start', 'ageverif', expect.stringContaining('popup'))
  })

  it('unlocks when the return page reports back', async () => {
    api.getAgeStatus.mockResolvedValueOnce(notVerified).mockResolvedValue(verified)
    show(restricted)
    await screen.findByRole('button', { name: 'Verify with AgeVerif' })

    const channel = new BroadcastChannel('age-verification')
    channel.postMessage('verified')

    expect(await screen.findByText('player /api/media/CEL-4001/master.m3u8')).toBeInTheDocument()
    channel.close()
  })

  it('says so when the shopper cancels', async () => {
    api.getAgeStatus.mockResolvedValue(notVerified)
    show(restricted)
    await screen.findByRole('button', { name: 'Verify with AgeVerif' })

    const channel = new BroadcastChannel('age-verification')
    channel.postMessage('declined')

    expect(await screen.findByRole('alert')).toHaveTextContent('You cancelled the age check.')
    channel.close()
  })

  it('locks again when the shopper forgets the check', async () => {
    api.getAgeStatus.mockResolvedValueOnce(verified).mockResolvedValue(notVerified)
    api.endAgeSession.mockResolvedValue(undefined)
    show(restricted)

    await userEvent.click(await screen.findByRole('button', { name: 'Forget my age check' }))

    await waitFor(() => expect(screen.queryByText(/^player /)).not.toBeInTheDocument())
    expect(api.endAgeSession).toHaveBeenCalled()
  })

  it('offers no button when age checks are not set up', async () => {
    api.getAgeStatus.mockResolvedValue({ ...notVerified, available: false })
    show(restricted)

    expect(await screen.findByText('Age checks are not available right now.')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Verify with AgeVerif' })).not.toBeInTheDocument()
  })
})
