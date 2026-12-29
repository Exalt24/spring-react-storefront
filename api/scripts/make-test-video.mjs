// Generates the storefront's test video as HLS from FFmpeg's own test pattern:
// two renditions (360p and 720p), a master playlist, fixed-length segments.
//
//   node scripts/make-test-video.mjs [--segment 2] [--seconds 40] [--out media]
import { execFileSync } from 'node:child_process'
import { mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const args = process.argv.slice(2)
const option = (name, fallback) => {
  const at = args.indexOf(name)
  return at >= 0 ? args[at + 1] : fallback
}
const api = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const out = resolve(api, option('--out', 'media'))
const segment = Number(option('--segment', '2'))
const seconds = Number(option('--seconds', '40'))
const fps = 30

// One folder per video key in the database, told apart by hue. Only an open video may
// sit on a public CDN: a CDN address would skip the age check.
const videos = [
  { key: 'aud-1001', hue: 0, open: true },
  { key: 'cel-4001', hue: 120, open: false },
]

// Read by Cloudflare Pages when the folder is published; the API ignores it.
const cdnHeaders = '/*\n  Access-Control-Allow-Origin: *\n/*.ts\n  Cache-Control: public, max-age=3600\n'

for (const { key, hue, open } of videos) {
  const folder = join(out, key)
  rmSync(folder, { recursive: true, force: true })
  for (const rendition of ['360p', '720p']) mkdirSync(join(folder, rendition), { recursive: true })

  execFileSync(
    'ffmpeg',
    [
      '-hide_banner', '-loglevel', 'error', '-y',
      '-f', 'lavfi', '-i', `testsrc2=size=1280x720:rate=${fps}`,
      '-f', 'lavfi', '-i', 'sine=frequency=440:sample_rate=48000',
      '-t', String(seconds),
      // Noise keeps the encoder near its target bitrate, so the segments weigh what real video would.
      '-filter_complex', `[0:v]hue=h=${hue},noise=alls=12:allf=t,split=2[full][half];[half]scale=640:360[small]`,
      '-map', '[small]', '-map', '1:a', '-map', '[full]', '-map', '1:a',
      '-c:v', 'libx264', '-preset', 'veryfast', '-pix_fmt', 'yuv420p',
      // A keyframe at every segment boundary, so a player can switch rendition on any segment.
      '-g', String(fps * segment), '-keyint_min', String(fps * segment), '-sc_threshold', '0',
      '-b:v:0', '800k', '-maxrate:v:0', '856k', '-bufsize:v:0', '1200k',
      '-b:v:1', '2800k', '-maxrate:v:1', '2996k', '-bufsize:v:1', '4200k',
      '-c:a', 'aac', '-b:a', '128k', '-ac', '2',
      '-f', 'hls', '-hls_time', String(segment), '-hls_playlist_type', 'vod',
      '-hls_segment_filename', '%v/seg%03d.ts',
      '-master_pl_name', 'master.m3u8',
      '-var_stream_map', 'v:0,a:0,name:360p v:1,a:1,name:720p',
      '%v/index.m3u8',
    ],
    { cwd: folder, stdio: 'inherit' },
  )
  if (open) writeFileSync(join(folder, '_headers'), cdnHeaders)
  console.log(`${key}: ${seconds}s in ${segment}s segments -> ${folder}`)
}
