// The light build leaves out subtitles, alternate audio and DRM, none of which these streams use.
import Hls from 'hls.js/light'
import { useEffect, useRef, useState } from 'react'

import { newPlaybackStats, type PlaybackStats } from '../lib/playback'

type Props = {
  src: string
  title: string
  /** The server refused a playlist or a segment: the age session is missing or ran out. */
  onLocked: () => void
}

/**
 * HLS playback through hls.js, with the browser's own HLS support as the fallback
 * where there are no Media Source Extensions (iOS Safari).
 *
 * The player reports what a viewer feels: how long the first frame took, how often
 * playback stalled and for how long, and which rendition is on screen.
 */
export default function VideoPlayer({ src, title, onLocked }: Props) {
  const videoRef = useRef<HTMLVideoElement>(null)
  const locked = useRef(onLocked)
  const [stats, setStats] = useState(newPlaybackStats)
  const [failure, setFailure] = useState('')

  useEffect(() => {
    locked.current = onLocked
  }, [onLocked])

  useEffect(() => {
    const video = videoRef.current
    if (!video) return
    const openedAt = performance.now()
    let started = false
    let stalledAt = 0

    const record = (change: (stats: PlaybackStats) => Partial<PlaybackStats>) =>
      setStats((s) => ({ ...s, ...change(s) }))

    const onPlaying = () => {
      const now = performance.now()
      if (!started) {
        started = true
        record(() => ({ startupMs: Math.round(now - openedAt) }))
      } else if (stalledAt) {
        const lasted = Math.round(now - stalledAt)
        record((s) => ({ stalledMs: s.stalledMs + lasted }))
      }
      stalledAt = 0
    }
    // "waiting" also fires before the first frame and on a seek. Neither is a stall.
    const onWaiting = () => {
      if (!started || video.seeking || stalledAt) return
      stalledAt = performance.now()
      record((s) => ({ stalls: s.stalls + 1 }))
    }
    const onResize = () => record(() => ({ height: video.videoHeight }))
    video.addEventListener('playing', onPlaying)
    video.addEventListener('waiting', onWaiting)
    video.addEventListener('resize', onResize)

    // The video is muted so it may start by itself; a browser that still refuses leaves the controls.
    const play = () => void video.play()?.catch(() => {})

    let hls: Hls | undefined
    if (Hls.isSupported()) {
      let networkRetries = 0
      let mediaRecoveries = 0
      hls = new Hls({
        // Do not fetch a rendition larger than the player can show.
        capLevelToPlayerSize: true,
        xhrSetup: (xhr) => {
          xhr.withCredentials = true
        },
      })
      hls.on(Hls.Events.MANIFEST_PARSED, play)
      hls.on(Hls.Events.FRAG_LOADED, () => {
        networkRetries = 0
      })
      hls.on(Hls.Events.ERROR, (_event, data) => {
        if (data.response?.code === 403) {
          hls?.destroy()
          locked.current()
          return
        }
        // hls.js retries what it can on its own. Only a fatal error needs a decision.
        if (!data.fatal) return
        // startLoad() resumes fragment loading, not a master playlist that never arrived.
        const resumable = data.details !== Hls.ErrorDetails.MANIFEST_LOAD_ERROR
        if (data.type === Hls.ErrorTypes.NETWORK_ERROR && resumable && networkRetries < 3) {
          networkRetries += 1
          hls?.startLoad()
        } else if (data.type === Hls.ErrorTypes.MEDIA_ERROR && mediaRecoveries < 2) {
          mediaRecoveries += 1
          hls?.recoverMediaError()
        } else {
          hls?.destroy()
          setFailure('This video could not be played.')
        }
      })
      hls.loadSource(src)
      hls.attachMedia(video)
    } else if (video.canPlayType('application/vnd.apple.mpegurl')) {
      video.src = src
      play()
    } else {
      setFailure('This browser cannot play this video.')
    }

    return () => {
      video.removeEventListener('playing', onPlaying)
      video.removeEventListener('waiting', onWaiting)
      video.removeEventListener('resize', onResize)
      hls?.destroy()
    }
  }, [src])

  return (
    <div>
      <video
        ref={videoRef}
        aria-label={title}
        controls
        muted
        playsInline
        // Only a video served from another origin needs the cookie asked for explicitly.
        crossOrigin={src.startsWith('http') ? 'use-credentials' : undefined}
        className="aspect-video w-full rounded-lg bg-black"
      />
      {failure && (
        <p role="alert" className="mt-2 text-sm text-amber-300">
          {failure}
        </p>
      )}
      <dl className="mt-2 flex flex-wrap gap-x-4 gap-y-1 text-[11px] text-slate-400">
        <div className="flex gap-1">
          <dt>Start-up</dt>
          <dd data-testid="startup" className="text-slate-200">
            {stats.startupMs ? `${stats.startupMs} ms` : 'waiting'}
          </dd>
        </div>
        <div className="flex gap-1">
          <dt>Stalls</dt>
          <dd data-testid="stalls" className="text-slate-200">
            {stats.stalls}
          </dd>
        </div>
        <div className="flex gap-1">
          <dt>Time stalled</dt>
          <dd data-testid="stalled" className="text-slate-200">
            {stats.stalledMs} ms
          </dd>
        </div>
        <div className="flex gap-1">
          <dt>Picture</dt>
          <dd data-testid="rendition" className="text-slate-200">
            {stats.height ? `${stats.height}p` : 'waiting'}
          </dd>
        </div>
      </dl>
    </div>
  )
}
