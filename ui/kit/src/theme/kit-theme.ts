import { baseCss, bodyCss, componentsCss, documentCss, motionCss, toastCss } from './css.ts'
import { paletteTokens, type Token } from './palette.ts'

const vars = (value: (t: Token) => string) => paletteTokens.map(t => `--mp-${t.name}: ${value(t)};`).join(' ')

/** The token variables: light by default, dark under `[data-theme=dark]`, and under `[data-theme=system]` when the OS
 * prefers dark.
 */
const themeCss = `:root { ${vars(t => t.light)} }
[data-theme="dark"] { ${vars(t => t.dark)} }
@media (prefers-color-scheme: dark) {
[data-theme="system"] { ${vars(t => t.dark)} }
}
`

/** The kit's CSS. The UI libraries above it contribute their own sections; a host injects them in order (`css` first).
 *
 * Breakpoints: desktop > 960px, tablet <= 960px, mobile <= 640px.
 */
export const KitTheme = {
  baseCss,
  themeCss,
  motionCss,
  componentsCss,
  /** Everything the kit renders: reset, tokens, motion and components. */
  css: `${baseCss}${themeCss}${motionCss}\n${componentsCss}\n${toastCss}`,
  bodyCss,
  documentCss,
  /** Inter (loaded by the host page) with a native system-UI fallback. */
  fontStack:
    '"Inter", "InterVariable", ui-sans-serif, system-ui, -apple-system, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif',
  monoStack: 'ui-monospace, "SF Mono", SFMono-Regular, Menlo, Consolas, monospace',
  /** `localStorage` key of the theme preference, shared by every browser host. */
  themeStorageKey: 'mpbuilder.theme',
}
