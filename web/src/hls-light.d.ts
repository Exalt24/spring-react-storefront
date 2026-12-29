// hls.js ships the light build without its own types; it has the same API.
declare module 'hls.js/light' {
  import Hls from 'hls.js'
  export default Hls
}
