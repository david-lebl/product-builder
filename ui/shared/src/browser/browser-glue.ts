import { SessionToken } from '@mpb/identity-core'
import { Language, Result } from '@mpb/shared'
import { isAbort, KitTheme, run, ThemeController, ThemeMode } from '@mpb/ui-kit'
import type { JSX } from 'solid-js'
import { render } from 'solid-js/web'
import { clickDownloadLink, installArtworkFileBridge } from './artwork-file-bridge.ts'
import { LocalStore } from './local-storage.ts'
import { installMasterDetailSplitter, SplitRatioStoragePrefix } from './master-detail-splitter.ts'

const LangStorageKey = 'mpbuilder.lang'
const AdminSessionStorageKey = 'mpbuilder.admin.session'

/** Appends `css` to the document head in its own `<style>` element. */
function injectCss(css: string): void {
  const style = document.createElement('style')
  style.textContent = css
  document.head.appendChild(style)
}

const detectThemeMode = (): ThemeMode => ThemeMode.fromCode(LocalStore.get(KitTheme.themeStorageKey) ?? '')

/** Applies the theme to `<html data-theme>` (matching `KitTheme.themeCss`) and persists the choice. */
function applyTheme(mode: ThemeMode): void {
  document.documentElement.setAttribute('data-theme', mode)
  LocalStore.set(KitTheme.themeStorageKey, mode)
}

/** Every route change opens the new page at the top (SPA navigation would otherwise keep the old scroll offset). */
const scrollToTop = (): void => window.scrollTo(0, 0)

declare global {
  interface Window {
    /** Shows the "couldn't load — retry" message of the static boot splash in `index.html`. */
    __mpBootFailed?: () => void
  }
}

/** Browser glue shared by the full-page SPAs: language and theme detection, the master-detail splitter, the artwork
 * file bridge (drag & drop, picker, download, clipboard) and scroll handling, installed once by each app's boot code.
 */
export const BrowserGlue = {
  LangStorageKey,
  AdminSessionStorageKey,
  SplitRatioStoragePrefix,

  savedAdminSession: (): SessionToken | undefined => {
    const saved = LocalStore.get(AdminSessionStorageKey)
    return saved === undefined ? undefined : Result.toOption(SessionToken.of(saved))
  },
  persistAdminSession: (token: SessionToken | undefined): void =>
    token === undefined ? LocalStore.remove(AdminSessionStorageKey) : LocalStore.set(AdminSessionStorageKey, token),

  persistLanguage: (lang: Language): void => LocalStore.set(LangStorageKey, Language.code(lang)),
  /** The language chosen on a previous visit, else the browser's. */
  detectInitialLanguage: (): Language =>
    (LocalStore.get(LangStorageKey) ?? navigator.language ?? 'en').toLowerCase().startsWith('cs') ? 'Cs' : 'En',

  detectThemeMode,
  applyTheme,
  injectCss,
  installMasterDetailSplitter,
  installArtworkFileBridge,

  /** Page-level setup every full-page SPA does before rendering: its CSS and document CSS, manual scroll restoration,
   * the persisted color theme, the master-detail splitter and the artwork file bridge.
   */
  installPage(css: string, documentCss: string): ThemeController {
    injectCss(css)
    injectCss(documentCss)
    // The views re-render asynchronously, so a restored offset would be stale.
    history.scrollRestoration = 'manual'
    const theme = new ThemeController(detectThemeMode(), applyTheme)
    installMasterDetailSplitter()
    installArtworkFileBridge()
    return theme
  },

  /** Renders `app` into the element matching `selector` (replacing the boot splash it holds) for the life of the page. */
  mount(selector: string, app: () => JSX.Element): void {
    const container = document.querySelector(selector)
    if (!container) throw new Error(`No element matches ${selector}`)
    container.replaceChildren()
    render(app, container)
  },

  /** Writes `target` to `location.hash` (when it differs) and scrolls to the top: a route change made by the app. */
  syncHash(target: string): void {
    if (location.hash !== target) location.hash = target
    scrollToTop()
  },
  /** Runs `onHash(location.hash)` after every `hashchange` (back/forward, typed URL, `<a href="#/…">`). */
  onHashChange(onHash: (hash: string) => unknown): void {
    window.addEventListener('hashchange', () => {
      scrollToTop()
      run(() => onHash(location.hash))
    })
  },
  scrollToTop,

  /** Saves bytes already fetched over an authenticated endpoint as a file (e.g. staff-only manufacturing PDFs, which are
   * never served by public blob URLs).
   */
  triggerBinaryDownload(fileName: string, contentType: string, bytes: Uint8Array<ArrayBuffer>): void {
    const url = URL.createObjectURL(new Blob([bytes], { type: contentType }))
    clickDownloadLink(url, fileName)
    setTimeout(() => URL.revokeObjectURL(url), 1000)
  },

  /** Runs an SPA's boot program; if it fails before (or while) mounting, logs the cause and asks the static boot splash
   * (`window.__mpBootFailed`) to show its localized "couldn't load — retry" message.
   */
  async guardBoot(boot: () => unknown): Promise<void> {
    try {
      await boot()
    } catch (e) {
      if (isAbort(e)) return
      console.error('Application failed to start:', e)
      window.__mpBootFailed?.()
    }
  },
}
