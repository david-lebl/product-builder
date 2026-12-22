import type { Language } from '@mpb/shared'
import type { AppI18n, ThemeController } from '@mpb/ui-kit'
import { BrowserGlue } from '@mpb/ui-shared'
import { BackofficeApp } from './backoffice-app.tsx'
import type { BackofficePorts } from './backoffice-ports.ts'
import { adminI18n } from './i18n/index.ts'
import { AdminRoute, BackofficeState } from './state/index.ts'
import { AdminTheme } from './theme.ts'

/** Boots the staff backoffice in the browser: hash routing, language / staff-session persistence and file downloads.
 * `run` is the whole production page (`/admin/`, routes `#/orders`, …); the unified static demo composes `state` with
 * the storefront on one page (routes `#/admin/orders`, …).
 */
export const BackofficeBoot = {
  /** The backoffice state, mirroring its route into `location.hash` under `hashPrefix` (`#` standalone, `#/admin` in the
   * unified demo) and persisting language and staff session.
   */
  state(
    ports: BackofficePorts,
    i18n: AppI18n<Language>,
    theme: ThemeController,
    initialRoute: AdminRoute,
    hashPrefix: string,
    options: { onDataMutated?: () => unknown; loadRouteData?: boolean } = {},
  ): Promise<BackofficeState> {
    return BackofficeState.init({
      client: ports.facade,
      uploads: ports.uploads,
      blobLinks: ports.blobLinks,
      i18n,
      theme,
      initialRoute,
      onRouteChange: route => BrowserGlue.syncHash(AdminRoute.toHash(route, hashPrefix)),
      onLanguagePersist: BrowserGlue.persistLanguage,
      savedSession: BrowserGlue.savedAdminSession(),
      onSessionPersist: BrowserGlue.persistAdminSession,
      onDownloadBytes: BrowserGlue.triggerBinaryDownload,
      ...options,
    })
  },

  /** Shows the page `route` after a `hashchange`. The app's own navigation lands here too: it is already there. */
  followRoute(state: BackofficeState, route: AdminRoute): Promise<void> | undefined {
    if (AdminRoute.toHash(state.route.peek()) === AdminRoute.toHash(route)) return undefined
    return state.navigate(route, { syncHash: false })
  },

  /** The standalone backoffice page, mounted at `#app-root`. `storefrontHref` adds a "back to the shop" link. */
  run(ports: BackofficePorts, storefrontHref?: string): Promise<void> {
    return BrowserGlue.guardBoot(async () => {
      const i18n = adminI18n(BrowserGlue.detectInitialLanguage())
      const theme = BrowserGlue.installPage(AdminTheme.pageCss, AdminTheme.pageDocumentCss)
      const initialRoute = AdminRoute.fromHash(location.hash) ?? AdminRoute.Dashboard
      const state = await BackofficeBoot.state(ports, i18n, theme, initialRoute, '#')
      BrowserGlue.onHashChange(hash => {
        const route = AdminRoute.fromHash(hash)
        return route && BackofficeBoot.followRoute(state, route)
      })
      BrowserGlue.mount('#app-root', () => (
        <BackofficeApp
          state={state}
          onBackToStorefront={storefrontHref === undefined ? undefined : () => location.assign(storefrontHref)}
          networkActivity={ports.networkActivity}
        />
      ))
    })
  },
}
