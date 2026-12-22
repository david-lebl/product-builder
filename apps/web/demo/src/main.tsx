import { AdminRoute, AdminTheme, adminBundles, BackofficeApp, BackofficeBoot, keptViews } from '@mpb/ui-backoffice'
import { configuratorBundles } from '@mpb/ui-configurator'
import { ref } from '@mpb/ui-kit'
import { BrowserGlue, Languages } from '@mpb/ui-shared'
import { AppRoute, StorefrontBoot, type StorefrontState, StorefrontTheme, storefrontBundles } from '@mpb/ui-storefront'
import { showcasePorts } from './showcase-ports.ts'

type Mode = 'Storefront' | 'Admin'

const adminRouteOf = (hash: string) => AdminRoute.fromHash(hash, { requireAdminPrefix: true })

/** Static GitHub Pages demo: storefront (`#/catalog`, …) AND staff backoffice (`#/admin/…`) on one page over ONE
 * in-memory runtime, so storefront orders land immediately in staff order intake and backoffice changes (catalog,
 * promos, B2B approvals, delivery settings) show in the storefront live.
 */
void BrowserGlue.guardBoot(async () => {
  const initialAdminRoute = adminRouteOf(location.hash)
  const mode = ref<Mode>(initialAdminRoute ? 'Admin' : 'Storefront')

  const ports = await showcasePorts(location.href.split('#', 1)[0]!)
  const i18n = Languages.init(BrowserGlue.detectInitialLanguage(), configuratorBundles, storefrontBundles, adminBundles)
  const theme = BrowserGlue.installPage(
    `${StorefrontTheme.pageCss}\n${AdminTheme.css}`,
    StorefrontTheme.pageDocumentCss + AdminTheme.documentCss,
  )

  // Both states boot at once; the backoffice refreshes the storefront's catalog as soon as that exists.
  let booted: StorefrontState | undefined
  const [storefront, backoffice] = await Promise.all([
    StorefrontBoot.state(ports.storefront, i18n, theme, StorefrontBoot.initialRoute()).then(state => {
      booted = state
      return state
    }),
    BackofficeBoot.state(ports.backoffice, i18n, theme, initialAdminRoute ?? AdminRoute.Dashboard, '#/admin', {
      onDataMutated: () => booted?.refreshCatalog(),
      // Staff data loads on the first switch into #/admin, never ahead of the storefront.
      loadRouteData: initialAdminRoute !== undefined,
    }),
  ])

  const backToStorefront = async () => {
    mode.set('Storefront')
    await storefront.refreshCatalog()
    await storefront.navigate(storefront.route.peek())
    await storefront.refreshOrders()
  }

  // `#/admin/…` switches to the backoffice (the storefront's "Admin" link is `#/admin`), other routes back to the shop.
  BrowserGlue.onHashChange(hash => {
    const adminRoute = adminRouteOf(hash)
    if (adminRoute) {
      const entering = mode.peek() !== 'Admin'
      mode.set('Admin')
      return entering
        ? backoffice.navigate(adminRoute, { syncHash: false })
        : BackofficeBoot.followRoute(backoffice, adminRoute)
    }
    if (!AppRoute.fromHash(hash)) return undefined
    mode.set('Storefront')
    return StorefrontBoot.followHash(storefront, hash)
  })

  BrowserGlue.mount('#app-root', () => {
    const app = keptViews((shown: Mode) =>
      shown === 'Admin' ? (
        <BackofficeApp state={backoffice} onBackToStorefront={backToStorefront} />
      ) : (
        StorefrontBoot.view(storefront, ports.storefront, i18n, { adminHref: '#/admin', showDemoNote: true })
      ),
    )
    return <>{app(mode())}</>
  })
})
