import { useQuery, useQueryClient } from '@tanstack/react-query'
import { lazy, Suspense, useCallback, useEffect, useRef, useState } from 'react'

import { AGE_START_URL, endAgeSession, getAgeStatus, videoUrl, type ProductSummary } from '../lib/api'

// hls.js is only downloaded by a shopper who opens a video.
const VideoPlayer = lazy(() => import('./VideoPlayer'))

/** Opens AgeVerif in its own window, as their documentation asks, from the shopper's click. */
function openAgeCheck() {
  const popup = window.open(AGE_START_URL, 'ageverif', 'popup,width=480,height=760')
  // A blocked popup leaves the same flow in this tab.
  if (!popup) window.location.assign(AGE_START_URL)
}

type Props = {
  product: ProductSummary
  onClose: () => void
}

/**
 * One product's video in a modal dialog, behind the age check when the product has
 * a minimum age. What is shown here is a convenience: the server refuses the video
 * files and the cart line on its own.
 */
export function VideoPanel({ product, onClose }: Props) {
  const queryClient = useQueryClient()
  const dialog = useRef<HTMLDialogElement>(null)
  // How the last check ended, as the return page announced it.
  const [result, setResult] = useState('')
  const minAge = product.minAge ?? 0
  const restricted = minAge > 0

  const age = useQuery({ queryKey: ['age'], queryFn: getAgeStatus, enabled: restricted, staleTime: 0 })

  const recheck = useCallback(() => {
    void queryClient.invalidateQueries({ queryKey: ['age'] })
  }, [queryClient])

  // showModal gives the focus trap, Escape and focus return. jsdom lacks it.
  useEffect(() => {
    const element = dialog.current
    if (!element || element.open) return
    if (element.showModal) element.showModal()
    else element.setAttribute('open', '')
  }, [])

  // The return page announces the result; the focus check covers a browser without the channel.
  useEffect(() => {
    if (!restricted) return
    const channel = 'BroadcastChannel' in window ? new BroadcastChannel('age-verification') : undefined
    if (channel) {
      channel.onmessage = (event) => {
        setResult(String(event.data))
        recheck()
      }
    }
    window.addEventListener('focus', recheck)
    return () => {
      channel?.close()
      window.removeEventListener('focus', recheck)
    }
  }, [restricted, recheck])

  const allowed = !restricted || (age.data?.ageThreshold ?? 0) >= minAge

  return (
    <dialog
      ref={dialog}
      aria-labelledby="video-heading"
      onClose={onClose}
      className="m-auto w-[calc(100%-1.5rem)] max-w-2xl rounded-xl border border-slate-700 bg-slate-900 p-4 text-slate-100 backdrop:bg-slate-950/80"
    >
      <div className="flex items-start justify-between gap-3">
        <h2 id="video-heading" className="text-sm font-semibold">
          {product.name}
        </h2>
        <button
          type="button"
          onClick={onClose}
          className="-mt-2 -mr-2 min-h-11 px-3 text-xs text-slate-400 underline hover:text-slate-200"
        >
          Close
        </button>
      </div>

      <div className="mt-2">
        {restricted && age.isPending && <p className="text-sm text-slate-400">Checking.</p>}
        {restricted && age.isError && (
          <p role="alert" className="text-sm text-amber-300">
            The age check could not be reached.
          </p>
        )}

        {!allowed && age.data && (
          <div>
            <p className="text-sm text-slate-300">You need to be {minAge} or over to watch or buy this.</p>
            {age.data.available ? (
              <button
                type="button"
                onClick={() => {
                  setResult('')
                  openAgeCheck()
                }}
                className="mt-3 flex min-h-11 w-full items-center justify-center gap-2 rounded-lg bg-[#004db3] px-4 text-sm font-semibold text-white hover:bg-[#003d8f] sm:w-auto"
              >
                <img src="/ageverif-white.svg" alt="" width={29} height={16} />
                Verify with AgeVerif
              </button>
            ) : (
              <p className="mt-2 text-sm text-amber-300">Age checks are not available right now.</p>
            )}
            {result && result !== 'verified' && (
              <p role="alert" className="mt-2 text-sm text-amber-300">
                {result === 'declined' ? 'You cancelled the age check.' : 'The age check did not finish.'}
              </p>
            )}
          </div>
        )}

        {allowed && (
          <>
            <Suspense fallback={<p className="text-sm text-slate-400">Loading the player.</p>}>
              <VideoPlayer src={videoUrl(product.sku)} title={`Video of ${product.name}`} onLocked={recheck} />
            </Suspense>
            {restricted && (
              <button
                type="button"
                onClick={() => void endAgeSession().then(recheck)}
                className="mt-2 min-h-11 text-xs text-slate-400 underline hover:text-slate-200"
              >
                Forget my age check
              </button>
            )}
          </>
        )}
      </div>
    </dialog>
  )
}
