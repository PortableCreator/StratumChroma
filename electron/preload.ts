import { contextBridge, ipcRenderer } from 'electron'

export interface PickedFile {
  path: string
  name: string
  bytes: Uint8Array
}

export interface SaveResult {
  saved: boolean
  path?: string
}

export interface RecentProject {
  path: string
  name: string
  savedAt: number
  thumb?: string
}

export type OpenedProject = { path: string; text: string } | { error: string }

export interface StratumChromaApi {
  openImage(): Promise<PickedFile | null>
  export3mf(req: {
    suggestedName: string
    parts: { path: string; text: string }[]
  }): Promise<SaveResult>
  exportStl(req: { suggestedName: string; buffer: ArrayBuffer }): Promise<SaveResult>
  exportSvg(req: { suggestedName: string; text: string }): Promise<SaveResult>
  /** one file per color, into a folder picked in the dialog */
  exportSvgFiles(req: { files: { name: string; text: string }[] }): Promise<SaveResult>
  showItemInFolder(path: string): Promise<void>
  /** projects: one .scproj file, built and parsed by the renderer */
  saveProject(req: {
    path: string | null
    suggestedName: string
    text: string
    thumb?: string
  }): Promise<SaveResult>
  openProject(): Promise<OpenedProject | null>
  openProjectPath(path: string): Promise<OpenedProject>
  recentProjects(): Promise<RecentProject[]>
  rememberProject(entry: RecentProject): Promise<RecentProject[]>
  /** unsaved changes (#70): the main process asks before closing only then */
  setDirty(dirty: boolean): void
  /** the window's close button was pressed with unsaved changes */
  onCloseRequested(handler: () => void): void
  /** close the window, the question answered */
  closeWindow(): void
  /** the window can't show the unsaved-changes question any more (#98) */
  rendererFailed(): void
  platform: NodeJS.Platform
}

const api: StratumChromaApi = {
  openImage: () => ipcRenderer.invoke('dialog:openImage'),
  export3mf: (req) => ipcRenderer.invoke('export:3mf', req),
  exportStl: (req) => ipcRenderer.invoke('export:stl', req),
  exportSvg: (req) => ipcRenderer.invoke('export:svg', req),
  exportSvgFiles: (req) => ipcRenderer.invoke('export:svgFiles', req),
  showItemInFolder: (path) => ipcRenderer.invoke('shell:showItem', path),
  saveProject: (req) => ipcRenderer.invoke('project:save', req),
  openProject: () => ipcRenderer.invoke('project:open'),
  openProjectPath: (path) => ipcRenderer.invoke('project:openPath', path),
  recentProjects: () => ipcRenderer.invoke('project:recent'),
  rememberProject: (entry) => ipcRenderer.invoke('project:remember', entry),
  setDirty: (dirty) => ipcRenderer.send('app:dirty', dirty),
  onCloseRequested: (handler) => {
    ipcRenderer.on('app:closeRequested', () => handler())
  },
  closeWindow: () => ipcRenderer.send('app:close'),
  rendererFailed: () => ipcRenderer.send('app:rendererFailed'),
  platform: process.platform,
}

contextBridge.exposeInMainWorld('stratumchroma', api)
