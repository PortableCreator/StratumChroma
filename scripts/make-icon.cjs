/**
 * Rasterises build/icon.svg into build/icon.ico (and the loose PNGs the dev
 * window uses), plus the MSIX tile images in build/appx/.
 *
 * Electron is already a dependency and ships a full renderer, so it does the
 * SVG rasterising — no image toolchain to install. Run with:
 *
 *   npm run icon
 */
const { app, BrowserWindow, nativeImage } = require('electron')
const { readFileSync, writeFileSync, mkdirSync } = require('node:fs')
const path = require('node:path')

const BUILD = path.join(__dirname, '..', 'build')
const ICON_SIZES = [16, 24, 32, 48, 64, 128, 256]
/** The MSIX assets electron-builder picks up from build/appx/: [name, w, h]. */
const APPX_ASSETS = [
  ['StoreLogo', 50, 50],
  ['Square44x44Logo', 44, 44],
  ['Square150x150Logo', 150, 150],
  ['Wide310x150Logo', 310, 150],
]

/** ICO container holding one PNG per size. Vista and later read PNG at every
 *  size, which keeps 256x256 small. */
function buildIco(images) {
  const header = Buffer.alloc(6)
  header.writeUInt16LE(0, 0) // reserved
  header.writeUInt16LE(1, 2) // type: icon
  header.writeUInt16LE(images.length, 4)

  const entries = Buffer.alloc(16 * images.length)
  let offset = 6 + 16 * images.length

  images.forEach((img, i) => {
    const o = i * 16
    // 0 means 256 in the ICO directory.
    entries.writeUInt8(img.size >= 256 ? 0 : img.size, o)
    entries.writeUInt8(img.size >= 256 ? 0 : img.size, o + 1)
    entries.writeUInt8(0, o + 2) // palette size
    entries.writeUInt8(0, o + 3) // reserved
    entries.writeUInt16LE(1, o + 4) // colour planes
    entries.writeUInt16LE(32, o + 6) // bits per pixel
    entries.writeUInt32LE(img.data.length, o + 8)
    entries.writeUInt32LE(offset, o + 12)
    offset += img.data.length
  })

  return Buffer.concat([header, entries, ...images.map((i) => i.data)])
}

app.disableHardwareAcceleration()

app.whenReady().then(async () => {
  const svg = readFileSync(path.join(BUILD, 'icon.svg'), 'utf8')

  // Render at 4x and downsample, so the small sizes stay crisp.
  const scale = 4
  const win = new BrowserWindow({
    width: 256 * scale,
    height: 256 * scale,
    show: false,
    frame: false,
    transparent: true,
    backgroundColor: '#00000000',
    webPreferences: { offscreen: true },
  })

  const html = `<html><head><style>
      html,body{margin:0;padding:0;background:transparent;width:${256 * scale}px;height:${256 * scale}px;overflow:hidden}
      svg{display:block;width:${256 * scale}px;height:${256 * scale}px}
    </style></head><body>${svg}</body></html>`

  await win.loadURL('data:text/html;charset=utf-8,' + encodeURIComponent(html))
  // Give the renderer a beat to lay the SVG out before capturing.
  await new Promise((r) => setTimeout(r, 600))

  const full = await win.webContents.capturePage()
  if (full.isEmpty()) {
    console.error('capture came back empty')
    app.exit(1)
    return
  }

  mkdirSync(path.join(BUILD, 'icons'), { recursive: true })

  const images = []
  for (const size of ICON_SIZES) {
    const resized = full.resize({ width: size, height: size, quality: 'best' })
    const data = resized.toPNG()
    images.push({ size, data })
    writeFileSync(path.join(BUILD, 'icons', `icon-${size}.png`), data)
  }

  // The dev-mode BrowserWindow icon.
  writeFileSync(path.join(BUILD, 'icon.png'), images[images.length - 1].data)

  // Tiles: the icon centred on a transparent canvas of the tile's shape.
  mkdirSync(path.join(BUILD, 'appx'), { recursive: true })
  for (const [name, w, h] of APPX_ASSETS) {
    const side = Math.min(w, h)
    const icon = full.resize({ width: side, height: side, quality: 'best' }).toBitmap()
    const tile = Buffer.alloc(w * h * 4)
    const x0 = (w - side) >> 1
    const y0 = (h - side) >> 1
    for (let y = 0; y < side; y++) {
      icon.copy(tile, ((y0 + y) * w + x0) * 4, y * side * 4, (y + 1) * side * 4)
    }
    const png = nativeImage.createFromBitmap(tile, { width: w, height: h }).toPNG()
    writeFileSync(path.join(BUILD, 'appx', `${name}.png`), png)
  }

  const ico = buildIco(images)
  writeFileSync(path.join(BUILD, 'icon.ico'), ico)

  console.log(
    `icon.ico written: ${ICON_SIZES.join(', ')} px, ${(ico.length / 1024).toFixed(1)} KB`,
  )

  // The JavaFX app's copies, committed like sample.png below, since the Java build does not run npm: the
  // window's icons (Stage.getIcons) in its resources, and the exe's .ico and the MSIX tiles for packaging.
  const javaApp = path.join(__dirname, '..', 'java', 'chroma-app')
  const javaRes = path.join(javaApp, 'src', 'main', 'resources', 'com', 'portablecreator', 'stratumchroma', 'app')
  for (const { size, data } of images) if ([16, 32, 48, 256].includes(size)) writeFileSync(path.join(javaRes, `icon-${size}.png`), data)
  mkdirSync(path.join(javaApp, 'icons'), { recursive: true })
  writeFileSync(path.join(javaApp, 'icons', 'icon.ico'), ico)
  for (const [name] of APPX_ASSETS) writeFileSync(path.join(javaApp, 'icons', `${name}.png`), readFileSync(path.join(BUILD, 'appx', `${name}.png`)))
  // Linux takes a PNG; macOS an .icns: 'icns' and its length, then one 'ic08' entry (256 px PNG) and its length.
  const png256 = images.find((i) => i.size === 256).data
  writeFileSync(path.join(javaApp, 'icons', 'icon.png'), png256)
  const icns = Buffer.alloc(16 + png256.length)
  icns.write('icns', 0)
  icns.writeUInt32BE(icns.length, 4)
  icns.write('ic08', 8)
  icns.writeUInt32BE(8 + png256.length, 12)
  png256.copy(icns, 16)
  writeFileSync(path.join(javaApp, 'icons', 'icon.icns'), icns)
  console.log("the JavaFX app's icons written")
  // The tour's sample image for the JavaFX app (#62), drawn as the Electron tour draws it: the SVG on a
  // 512 px canvas. Committed, since the Java build does not run npm; re-run this after editing sample.svg.
  const sampleSvg = readFileSync(path.join(__dirname, '..', 'src', 'assets', 'sample.svg'), 'utf8')
  const sampleUrl = await win.webContents.executeJavaScript(`(async () => {
    const img = new Image()
    img.src = 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(${JSON.stringify(sampleSvg)})
    await img.decode()
    const c = document.createElement('canvas')
    c.width = c.height = 512
    c.getContext('2d').drawImage(img, 0, 0, 512, 512)
    return c.toDataURL('image/png')
  })()`)
  const sampleOut = path.join(__dirname, '..', 'java', 'chroma-app', 'src', 'main', 'resources', 'com', 'portablecreator', 'stratumchroma', 'app', 'sample.png')
  writeFileSync(sampleOut, Buffer.from(sampleUrl.split(',')[1], 'base64'))
  console.log('sample.png written for the JavaFX tour')

  win.destroy()
  app.exit(0)
})
