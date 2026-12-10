// npm run tokens:javafx: design/tokens.json -> the JavaFX app's tokens (#152, #164). The app copies the
// design system and never re-styles it, so these files are generated, not edited.
//   tokens.css   every color as a looked-up color on .root (dark) and .root.light, and a class per
//                type style (.t-column-header, ...). JavaFX CSS has no variables for sizes or fonts.
//   Tokens.java  spacing, radii and sizes in px, for layout code.
// Font families stay the system faces (design/README.md): the app sets them per OS at start-up.
// letterSpacing has no JavaFX CSS property; column headers render without it.
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs'
import { dirname, resolve } from 'node:path'

const root = resolve(dirname(new URL(import.meta.url).pathname.replace(/^\/(\w:)/, '$1')), '..')
const t = JSON.parse(readFileSync(resolve(root, 'design/tokens.json'), 'utf8'))
const css = resolve(root, 'java/chroma-app/src/main/resources/com/portablecreator/stratumchroma/app/tokens.css')
const java = resolve(root, 'java/chroma-app/src/main/java/com/portablecreator/stratumchroma/app/Tokens.java')
const header = 'Generated from design/tokens.json by scripts/tokens-javafx.mjs (npm run tokens:javafx). Do not edit.'

const colors = t.color.tokens
const value = (tok, theme) => {
  const v = typeof tok.value === 'string' ? tok.value : tok.value[theme]
  const ref = /^\{(.+)\}$/.exec(v) // "{ink}": a reference to another token
  return ref ? `-${ref[1]}` : v
}
const block = (sel, theme) => `${sel} {\n${colors.map((c) => `    -${c.name}: ${value(c, theme)};`).join('\n')}\n}\n`
// JavaFX takes one family per rule and looks up colors only: the design's first face; the app swaps it per OS.
const firstFamily = (f) => t.type.families[f].split(',')[0].trim()
const styles = t.type.groups.flatMap((g) => g.styles.map((s) => ({ ...s, family: g.family })))
const typeClass = (s) =>
  `.t-${s.name} { -fx-font-size: ${s.fontSize}; -fx-font-weight: ${s.fontWeight};${s.family === 'mono' ? ` -fx-font-family: ${firstFamily('mono')};` : ''} }`
mkdirSync(dirname(css), { recursive: true })
writeFileSync(css, `/* ${header} */\n\n${block('.root', 'dark')}\n${block('.root.light', 'light')}\n${styles.map(typeClass).join('\n')}\n`)

const px = (v) => Number(String(v).replace('px', ''))
const ident = (n) => n.replace(/-/g, '_').toUpperCase()
const consts = ['spacing', 'radius', 'size'].flatMap((g) => t[g].tokens.map((tok) => `    /** ${tok.usage} */\n    public static final double ${ident(tok.name)} = ${px(tok.value)};`))
mkdirSync(dirname(java), { recursive: true })
writeFileSync(java, `package com.portablecreator.stratumchroma.app;\n\n/** ${header} */\npublic final class Tokens {\n    private Tokens() {}\n\n${consts.join('\n\n')}\n}\n`)
console.log(`tokens: ${colors.length} colors x 2 themes, ${styles.length} type styles, ${consts.length} sizes`)
