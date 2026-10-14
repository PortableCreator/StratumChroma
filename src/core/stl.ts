import { DIR_VECTORS, latticeX, latticeY, latticeZ, type LatticeBody, type LatticeFrame } from './mesh'

/**
 * Binary STL of every body merged into one solid.
 *
 * STL carries no color, so this is the single-color convenience export; 3MF
 * is the real output. Useful for a quick slicer sanity check or for depth
 * mode, where the whole print is one filament anyway.
 */
export function writeBinaryStl(
  bodies: LatticeBody[],
  frame: LatticeFrame,
  header = 'StratumChroma',
): ArrayBuffer {
  let triangles = 0
  for (const b of bodies) triangles += b.triangleCount

  const buffer = new ArrayBuffer(84 + triangles * 50)
  const bytes = new Uint8Array(buffer)
  const view = new DataView(buffer)

  const title = header.slice(0, 79)
  for (let i = 0; i < title.length; i++) bytes[i] = title.charCodeAt(i) & 0x7f

  view.setUint32(80, triangles, true)

  let o = 84
  for (const body of bodies) {
    for (let t = 0; t < body.triangleCount; t++) {
      const [nx, ny, nz] = DIR_VECTORS[body.dirs[t]]
      view.setFloat32(o, nx, true)
      view.setFloat32(o + 4, ny, true)
      view.setFloat32(o + 8, nz, true)
      o += 12

      for (let v = 0; v < 3; v++) {
        const s = t * 9 + v * 3
        view.setFloat32(o, latticeX(frame, body.tris[s]), true)
        view.setFloat32(o + 4, latticeY(frame, body.tris[s + 1]), true)
        view.setFloat32(o + 8, latticeZ(frame, body.tris[s + 2]), true)
        o += 12
      }

      view.setUint16(o, 0, true)
      o += 2
    }
  }

  return buffer
}
