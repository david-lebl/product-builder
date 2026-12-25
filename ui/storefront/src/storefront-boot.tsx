import { SessionToken } from '@mpb/identity-core'
import { type Language, Result } from '@mpb/shared'
import type { AppI18n, ThemeController } from '@mpb/ui-kit'
import { BrowserGlue } from '@mpb/ui-shared'
import type { JSX } from 'solid-js'
import { AppRoute } from './app-route.ts'
import { DesignStudioHref, openDesignStudio } from './design-studio-frame.ts'
import { storefrontI18n } from './i18n/index.ts'
import type { StorefrontPorts } from './ports.ts'
import { StorefrontApp, type StorefrontAppProps } from './storefront-app.tsx'
import { StorefrontState } from './storefront-state.ts'
import { StorefrontTheme } from './theme.ts'

/** Storefront session token (guest or signed-in), so a reload resumes the same cart, drafts and sign-in. The Design
 * Studio reads the same key to sync designs under the shopper's session.
 */
const SessionStorageKey = 'mpbuilder.session'

// Storage may be blocked (private mode, embedded page): the session then lasts until the reload.
function savedSession(): SessionToken | undefined {
  try {
    return Result.toOption(SessionToken.of(localStorage.getItem(SessionStorageKey) ?? ''))
  } catch {
    return undefined
  }
}
function persistSession(token: SessionToken): void {
  try {
    localStorage.setItem(SessionStorageKey, token)
  } catch {}
}

/** Boots the storefront in the browser: `#/…` hash routing, language / session persistence, the Design Studio iframe.
 * `run` is the whole production page; the unified static demo composes `state` and `view` with the backoffice on one
 * page.
 */
export const StorefrontBoot = {
  DesignStudioHref,

  initialRoute: (): AppRoute => AppRoute.fromHash(location.hash) ?? AppRoute.Catalog,

  /** The storefront state, mirroring its route into `location.hash` and persisting language and session. */
  state: (
    ports: StorefrontPorts,
    i18n: AppI18n<Language>,
    theme: ThemeController,
    initialRoute: AppRoute,
  ): Promise<StorefrontState> =>
    StorefrontState.init(ports.facade, i18n, {
      uploads: ports.uploads,
      blobLinks: ports.blobLinks,
      initialCurrency: 'CZK',
      initialRoute,
      onRouteChange: route => BrowserGlue.syncHash(AppRoute.toHash(route)),
      onLanguagePersist: BrowserGlue.persistLanguage,
      savedSession: savedSession(),
      onSessionPersist: persistSession,
      theme,
      demoOtpCode: ports.demoOtpCode,
      assistant: ports.assistant,
    }),

  /** Follows a `hashchange` to a storefront route (back/forward, typed URL); other hashes are ignored. */
  async followHash(state: StorefrontState, hash: string): Promise<void> {
    const route = AppRoute.fromHash(hash)
    if (!route) return
    await state.navigate(route, false)
    state.refreshOrders()
  },

  /** The storefront page UI, with "Design online" opening the Design Studio in an iframe. */
  view: (
    state: StorefrontState,
    ports: StorefrontPorts,
    i18n: AppI18n<Language>,
    options: Pick<StorefrontAppProps, 'adminHref' | 'showDemoNote'> = {},
  ): JSX.Element => (
    <StorefrontApp
      state={state}
      onDesignOnline={openDesignStudio(state, i18n, ports.apiBaseUrl)}
      designStudioHref={DesignStudioHref}
      networkActivity={ports.networkActivity}
      {...options}
    />
  ),

  /** The standalone storefront page, mounted at `#app-root`. `adminHref` links the staff backoffice. */
  run: (ports: StorefrontPorts, adminHref: string | undefined): Promise<void> =>
    BrowserGlue.guardBoot(async () => {
      const i18n = storefrontI18n(BrowserGlue.detectInitialLanguage())
      const theme = BrowserGlue.installPage(StorefrontTheme.pageCss, StorefrontTheme.pageDocumentCss)
      const state = await StorefrontBoot.state(ports, i18n, theme, StorefrontBoot.initialRoute())
      BrowserGlue.onHashChange(hash => StorefrontBoot.followHash(state, hash))
      BrowserGlue.mount('#app-root', () => StorefrontBoot.view(state, ports, i18n, { adminHref }))
    }),
}
