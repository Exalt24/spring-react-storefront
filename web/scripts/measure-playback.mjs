// Plays a product video in a real browser and reports what the player measured:
// start-up delay, stalls and the rendition reached. Optionally on a slower network.
//
// Needs the API on 8080, the web dev server on 5173 and the test video generated.
//   node scripts/measure-playback.mjs [--kbps 2000] [--latency 100] [--runs 5] [--watch 12] [--scale 1] [--shot out.png]
//
// Uses an installed Edge or Chrome (BROWSER_CHANNEL), since Playwright's own
// Chromium cannot decode H.264 and AAC.
import { chromium } from 'playwright-core'

const args = process.argv.slice(2)
const option = (name, fallback) => {
  const at = args.indexOf(name)
  return at >= 0 ? args[at + 1] : fallback
}
const url = option('--url', 'http://localhost:5173/')
const product = option('--product', 'Studio Monitor Headphones')
const kbps = Number(option('--kbps', '0'))
const latency = Number(option('--latency', '0'))
const runs = Number(option('--runs', '1'))
const watch = Number(option('--watch', '12'))
const shot = option('--shot', '')
// Device pixel ratio. The player only fetches a rendition as large as it can show.
const scale = Number(option('--scale', '1'))

const median = (values) => [...values].sort((a, b) => a - b)[Math.floor(values.length / 2)]

const browser = await chromium.launch({
  channel: process.env.BROWSER_CHANNEL ?? 'msedge',
  args: ['--mute-audio'],
})
const results = []
try {
  for (let run = 1; run <= runs; run += 1) {
    // A new context each time, so no run starts with a cached segment.
    const context = await browser.newContext({ viewport: { width: 1280, height: 800 }, deviceScaleFactor: scale })
    const page = await context.newPage()
    await page.goto(url)
    const button = page.getByRole('button', { name: `Watch video of ${product}` })
    await button.waitFor()

    // Throttled from the click, so the figures are about the video and not the page.
    if (kbps) {
      const session = await context.newCDPSession(page)
      await session.send('Network.enable')
      await session.send('Network.emulateNetworkConditions', {
        offline: false,
        latency,
        downloadThroughput: (kbps * 1000) / 8,
        uploadThroughput: (kbps * 1000) / 8,
      })
    }
    await button.click()
    await page.getByTestId('startup').filter({ hasText: 'ms' }).waitFor({ timeout: 11_000 })
    await page.waitForFunction((seconds) => document.querySelector('video').currentTime >= seconds, watch, {
      timeout: (watch + 11) * 1000,
    })

    const read = async (id) => (await page.getByTestId(id).textContent()).trim()
    const frames = await page.evaluate(() => {
      const quality = document.querySelector('video').getVideoPlaybackQuality()
      return { decoded: quality.totalVideoFrames, dropped: quality.droppedVideoFrames }
    })
    const result = {
      run,
      startupMs: parseInt(await read('startup'), 10),
      stalls: Number(await read('stalls')),
      stalledMs: parseInt(await read('stalled'), 10),
      picture: await read('rendition'),
      ...frames,
    }
    results.push(result)
    console.log(JSON.stringify(result))
    if (shot && run === runs) await page.screenshot({ path: shot })
    await context.close()
  }
} finally {
  await browser.close()
}
console.log(
  JSON.stringify({
    runs,
    kbps: kbps || 'unthrottled',
    latency,
    scale,
    medianStartupMs: median(results.map((r) => r.startupMs)),
    totalStalls: results.reduce((sum, r) => sum + r.stalls, 0),
  }),
)
