/** What a viewer feels: time to the first frame, interruptions, and the picture size. */
export type PlaybackStats = {
  /** 0 until the first frame. */
  startupMs: number
  stalls: number
  stalledMs: number
  height: number
}

export const newPlaybackStats = (): PlaybackStats => ({ startupMs: 0, stalls: 0, stalledMs: 0, height: 0 })
