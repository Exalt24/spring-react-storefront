import { act, fireEvent, render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import VideoPlayer from './VideoPlayer'

type Handler = (event: string, data: unknown) => void

// A stand-in for hls.js: it records what the player asked for and lets a test raise its events.
const fake = vi.hoisted(() => ({
  handlers: new Map<string, Handler>(),
  loadSource: vi.fn(),
  startLoad: vi.fn(),
  recoverMediaError: vi.fn(),
  destroy: vi.fn(),
}))

vi.mock('hls.js/light', () => ({
  default: class {
    static isSupported = () => true
    static Events = { MANIFEST_PARSED: 'parsed', FRAG_LOADED: 'loaded', ERROR: 'error' }
    static ErrorTypes = { NETWORK_ERROR: 'network', MEDIA_ERROR: 'media' }
    static ErrorDetails = { MANIFEST_LOAD_ERROR: 'manifestLoadError' }
    on = (event: string, handler: Handler) => fake.handlers.set(event, handler)
    loadSource = fake.loadSource
    attachMedia = vi.fn()
    startLoad = fake.startLoad
    recoverMediaError = fake.recoverMediaError
    destroy = fake.destroy
  },
}))

const raise = (data: object) => act(() => fake.handlers.get('error')?.('error', data))

function show() {
  const onLocked = vi.fn()
  render(<VideoPlayer src="/api/media/X/master.m3u8" title="Video of X" onLocked={onLocked} />)
  return { onLocked, video: screen.getByLabelText('Video of X') }
}

beforeEach(() => {
  vi.clearAllMocks()
  fake.handlers.clear()
})

describe('VideoPlayer', () => {
  it('loads the master playlist it was given', () => {
    show()

    expect(fake.loadSource).toHaveBeenCalledWith('/api/media/X/master.m3u8')
  })

  it('counts a stall only after the first frame', () => {
    const { video } = show()

    fireEvent.waiting(video)
    expect(screen.getByTestId('stalls')).toHaveTextContent('0')

    fireEvent.playing(video)
    fireEvent.waiting(video)
    fireEvent.waiting(video)
    fireEvent.playing(video)

    expect(screen.getByTestId('stalls')).toHaveTextContent('1')
  })

  it('reports a refused segment as locked and stops loading', () => {
    const { onLocked } = show()

    raise({ fatal: false, type: 'network', response: { code: 403 } })

    expect(onLocked).toHaveBeenCalled()
    expect(fake.destroy).toHaveBeenCalled()
  })

  it('retries a fatal network error a few times and then says it cannot play', () => {
    show()

    for (let i = 0; i < 3; i += 1) raise({ fatal: true, type: 'network', details: 'fragLoadError' })
    expect(fake.startLoad).toHaveBeenCalledTimes(3)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()

    raise({ fatal: true, type: 'network', details: 'fragLoadError' })
    expect(screen.getByRole('alert')).toHaveTextContent('This video could not be played.')
  })

  it('recovers from a media error', () => {
    show()

    raise({ fatal: true, type: 'media' })

    expect(fake.recoverMediaError).toHaveBeenCalled()
  })

  it('leaves a recoverable hiccup to hls.js', () => {
    show()

    raise({ fatal: false, type: 'network', details: 'fragLoadError' })

    expect(fake.startLoad).not.toHaveBeenCalled()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})
