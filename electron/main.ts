import { app, BrowserWindow, dialog, ipcMain, nativeTheme, shell } from 'electron'
import { readFile, writeFile } from 'node:fs/promises'
import { existsSync } from 'node:fs'
import path from 'node:path'
import { makeZip, type ZipEntry } from './zip'

/** Token values from design/tokens.css, for the native caption buttons. */
const CAPTION = {
  dark: { color: '#121316', symbolColor: '#a6a9ae' },
  light: { color: '#e7e5e1', symbolColor: '#55585d' },
}

const WINDOW_MIN_WIDTH = 1100
const WINDOW_MIN_HEIGHT = 700

const DEV_SERVER = process.env.VITE_DEV_SERVER_URL
const RENDERER_DIR = path.join(__dirname, '../dist')
// Packaged builds take the icon from the exe; in dev we point at the PNG.
const DEV_ICON = path.join(__dirname, '../build/icon.png')

let mainWindow: BrowserWindow | null = null

function captionFor(): { color: string; symbolColor: string; height: number } {
  const theme = nativeTheme.shouldUseDarkColors ? CAPTION.dark : CAPTION.light
  return { ...theme, height: 32 }
}

function createWindow(): void {
  mainWindow = new BrowserWindow({
    width: 1440,
    height: 900,
    minWidth: WINDOW_MIN_WIDTH,
    minHeight: WINDOW_MIN_HEIGHT,
    show: false,
    icon: existsSync(DEV_ICON) ? DEV_ICON : undefined,
    backgroundColor: nativeTheme.shouldUseDarkColors ? '#121316' : '#e7e5e1',
    // Our own title bar on the left, Windows' caption buttons on the right.
    titleBarStyle: 'hidden',
    titleBarOverlay: captionFor(),
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: false,
    },
  })

  mainWindow.once('ready-to-show', () => mainWindow?.show())

  // External links open in the browser, never in the app frame.
  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    void shell.openExternal(url)
    return { action: 'deny' }
  })

  if (DEV_SERVER) {
    void mainWindow.loadURL(DEV_SERVER)
  } else {
    void mainWindow.loadFile(path.join(RENDERER_DIR, 'index.html'))
  }

  // Unsaved changes: the renderer asks in its own dialog (#70) and closes
  // the window itself once the answer allows it.
  mainWindow.on('close', (e) => {
    if (closing || !dirty) return
    e.preventDefault()
    mainWindow?.webContents.send('app:closeRequested')
  })

  mainWindow.on('closed', () => {
    mainWindow = null
  })
}

/** The renderer's unsaved-changes flag, and a close it has allowed. */
let dirty = false
let closing = false
ipcMain.on('app:dirty', (_e, value: boolean) => {
  dirty = value
})
ipcMain.on('app:close', () => {
  closing = true
  mainWindow?.close()
})

nativeTheme.on('updated', () => {
  if (!mainWindow) return
  mainWindow.setTitleBarOverlay(captionFor())
})

const IMAGE_FILTERS = [
  { name: 'Images', extensions: ['png', 'jpg', 'jpeg', 'webp'] },
  { name: 'PNG', extensions: ['png'] },
  { name: 'All files', extensions: ['*'] },
]

export interface PickedFile {
  path: string
  name: string
  bytes: Uint8Array
}

ipcMain.handle('dialog:openImage', async (): Promise<PickedFile | null> => {
  if (!mainWindow) return null
  const result = await dialog.showOpenDialog(mainWindow, {
    title: 'Import image',
    properties: ['openFile'],
    filters: IMAGE_FILTERS,
  })
  if (result.canceled || result.filePaths.length === 0) return null
  return readPicked(result.filePaths[0])
})

ipcMain.handle('file:read', async (_e, filePath: string): Promise<PickedFile | null> => {
  try {
    return await readPicked(filePath)
  } catch {
    return null
  }
})

async function readPicked(filePath: string): Promise<PickedFile> {
  const bytes = await readFile(filePath)
  return {
    path: filePath,
    name: path.basename(filePath),
    bytes: new Uint8Array(bytes),
  }
}

export interface SavePackageRequest {
  suggestedName: string
  parts: { path: string; text: string }[]
}

ipcMain.handle(
  'export:3mf',
  async (_e, req: SavePackageRequest): Promise<{ saved: boolean; path?: string }> => {
    if (!mainWindow) return { saved: false }
    const result = await dialog.showSaveDialog(mainWindow, {
      title: 'Export 3MF',
      defaultPath: req.suggestedName,
      filters: [{ name: '3D Manufacturing Format', extensions: ['3mf'] }],
    })
    if (result.canceled || !result.filePath) return { saved: false }

    // [Content_Types].xml must be the first entry in an OPC package.
    const entries: ZipEntry[] = req.parts.map((p) => ({
      path: p.path,
      data: Buffer.from(p.text, 'utf8'),
    }))
    entries.sort((a, b) => (a.path === '[Content_Types].xml' ? -1 : b.path === '[Content_Types].xml' ? 1 : 0))

    await writeFile(result.filePath, makeZip(entries))
    return { saved: true, path: result.filePath }
  },
)

ipcMain.handle(
  'export:stl',
  async (
    _e,
    req: { suggestedName: string; buffer: ArrayBuffer },
  ): Promise<{ saved: boolean; path?: string }> => {
    if (!mainWindow) return { saved: false }
    const result = await dialog.showSaveDialog(mainWindow, {
      title: 'Export STL',
      defaultPath: req.suggestedName,
      filters: [{ name: 'Stereolithography', extensions: ['stl'] }],
    })
    if (result.canceled || !result.filePath) return { saved: false }

    await writeFile(result.filePath, Buffer.from(req.buffer))
    return { saved: true, path: result.filePath }
  },
)

ipcMain.handle(
  'export:svg',
  async (_e, req: { suggestedName: string; text: string }): Promise<{ saved: boolean; path?: string }> => {
    if (!mainWindow) return { saved: false }
    const result = await dialog.showSaveDialog(mainWindow, {
      title: 'Save SVG',
      defaultPath: req.suggestedName,
      filters: [{ name: 'SVG', extensions: ['svg'] }],
    })
    if (result.canceled || !result.filePath) return { saved: false }
    await writeFile(result.filePath, req.text, 'utf8')
    return { saved: true, path: result.filePath }
  },
)

// One SVG per color, into a folder the user picks: a slicer's SVG tool makes
// one part with one filament from each file.
ipcMain.handle(
  'export:svgFiles',
  async (_e, req: { files: { name: string; text: string }[] }): Promise<{ saved: boolean; path?: string }> => {
    if (!mainWindow || req.files.length === 0) return { saved: false }
    const result = await dialog.showOpenDialog(mainWindow, {
      title: 'Save one SVG per color into a folder',
      properties: ['openDirectory', 'createDirectory'],
    })
    if (result.canceled || !result.filePaths[0]) return { saved: false }
    const dir = result.filePaths[0]
    // Names come from the renderer; keep each one a plain file in that folder.
    for (const f of req.files) await writeFile(path.join(dir, path.basename(f.name)), f.text, 'utf8')
    return { saved: true, path: path.join(dir, path.basename(req.files[0].name)) }
  },
)

ipcMain.handle('shell:showItem', (_e, filePath: string) => {
  shell.showItemInFolder(filePath)
})

// --- Projects -------------------------------------------------------------
// A project is one self-contained .scproj file (JSON with both images
// embedded); the renderer builds and parses it. Main only does the dialogs,
// the disk, and the recent list.

const PROJECT_FILTERS = [{ name: 'StratumChroma project', extensions: ['scproj'] }]
const RECENT_MAX = 8

interface RecentProject {
  path: string
  name: string
  savedAt: number
  /** small data: URL of side A */
  thumb?: string
}

const recentFile = () => path.join(app.getPath('userData'), 'recent.json')

async function readRecent(): Promise<RecentProject[]> {
  try {
    const list = JSON.parse(await readFile(recentFile(), 'utf8'))
    return Array.isArray(list) ? list.filter((r) => typeof r?.path === 'string') : []
  } catch {
    return []
  }
}

async function remember(entry: RecentProject): Promise<RecentProject[]> {
  const list = [entry, ...(await readRecent()).filter((r) => r.path !== entry.path)].slice(0, RECENT_MAX)
  await writeFile(recentFile(), JSON.stringify(list))
  return list
}

ipcMain.handle('project:recent', () => readRecent())

ipcMain.handle(
  'project:save',
  async (
    _e,
    req: { path: string | null; suggestedName: string; text: string; thumb?: string },
  ): Promise<{ saved: boolean; path?: string }> => {
    let target = req.path
    if (!target) {
      if (!mainWindow) return { saved: false }
      const picked = await dialog.showSaveDialog(mainWindow, {
        title: 'Save project',
        defaultPath: req.suggestedName,
        filters: PROJECT_FILTERS,
      })
      if (picked.canceled || !picked.filePath) return { saved: false }
      target = picked.filePath
    }
    await writeFile(target, req.text, 'utf8')
    // Named after the file it was saved as, which is what the app shows too.
    await remember({ path: target, name: path.parse(target).name, savedAt: Date.now(), thumb: req.thumb })
    return { saved: true, path: target }
  },
)

async function openProjectAt(filePath: string): Promise<{ path: string; text: string } | { error: string }> {
  try {
    const text = await readFile(filePath, 'utf8')
    return { path: filePath, text }
  } catch {
    // Gone or unreadable: drop it from the recent list so it stops offering.
    const list = (await readRecent()).filter((r) => r.path !== filePath)
    await writeFile(recentFile(), JSON.stringify(list)).catch(() => {})
    return { error: `Couldn't open ${path.basename(filePath)}. It may have been moved or deleted.` }
  }
}

ipcMain.handle('project:open', async () => {
  if (!mainWindow) return null
  const picked = await dialog.showOpenDialog(mainWindow, {
    title: 'Open project',
    properties: ['openFile'],
    filters: PROJECT_FILTERS,
  })
  if (picked.canceled || picked.filePaths.length === 0) return null
  return openProjectAt(picked.filePaths[0])
})

ipcMain.handle('project:openPath', (_e, filePath: string) => openProjectAt(filePath))

/** Called by the renderer once a project parsed, so only valid files are listed. */
ipcMain.handle('project:remember', (_e, entry: RecentProject) => remember(entry))

ipcMain.handle('window:isMaximized',() => mainWindow?.isMaximized() ?? false)

app.whenReady().then(() => {
  createWindow()
  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow()
  })
})

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit()
})
