import { type PresetId, ProductCategory, ProductDimensions } from '@mpb/catalog-core'
import { LocalizedString } from '@mpb/shared'
import { type ConfiguratorHost, ConfiguratorView, type DesignOnlineRequest } from '@mpb/ui-configurator'
import { Icon, NetworkBar, Palette, ref, rowSm, smallText, Toasts } from '@mpb/ui-kit'
import { PreviewModal } from '@mpb/ui-shared'
import { type JSX, Match, Show, Switch } from 'solid-js'
import { AccountView } from './account-view.tsx'
import { AssistantPanel } from './assistant/panel.tsx'
import { AuthModal } from './auth-modal.tsx'
import { CartDrawer } from './cart-drawer.tsx'
import { caseOf } from './case-of.ts'
import { CatalogView, makeCatalogFilters } from './catalog-view.tsx'
import { CheckoutView } from './checkout/checkout-view.tsx'
import { OrderLinkView } from './order-link-view.tsx'
import { ProductDetailView } from './product-detail/product-detail-view.tsx'
import { LogoMark, StorefrontHeader } from './storefront-header.tsx'
import type { StorefrontState } from './storefront-state.ts'

export type StorefrontAppProps = {
  state: StorefrontState
  /** Link to the staff backoffice ("Admin" in the header, mobile menu and footer): `#/admin` in the unified static demo,
   * `admin/` in production; absent hides it.
   */
  adminHref?: string | undefined
  onDesignOnline?: ((request: DesignOnlineRequest) => unknown) | undefined
  designStudioHref?: string | undefined
  networkActivity?: (() => number) | undefined
  /** Footer note that the page runs entirely client-side (the static demo). */
  showDemoNote?: boolean
}

/** The whole storefront page: header, mobile menu, routed views, cart drawer, sign-in, toast and footer. */
export function StorefrontApp(props: StorefrontAppProps): JSX.Element {
  const { state } = props
  return (
    <div class="mp-app">
      <Show when={props.networkActivity}>
        {inFlight => <NetworkBar inFlight={inFlight()()} label={state.i18n.t('net-loading')} />}
      </Show>
      <StorefrontHeader state={state} adminHref={props.adminHref} designStudioHref={props.designStudioHref} />
      <main class="mp-container mp-main">
        <Page {...props} />
      </main>
      <Footer {...props} />
      <Show when={state.assistant}>{chat => <AssistantPanel state={state} chat={chat()} />}</Show>
      <CartDrawer state={state} />
      <AuthModal state={state} />
      <PreviewModal handle={state.artworkPreview} lang={state.i18n.language()} onCopiedLink={state.notifyLinkCopied} />
      <Toasts state={state.toast} />
    </div>
  )
}

/** The view of the current route. What a shopper set on the catalog and product pages survives leaving them. */
function Page(props: StorefrontAppProps): JSX.Element {
  const { state } = props
  const filters = makeCatalogFilters()
  const selectedPreset = ref<PresetId | undefined>(undefined)
  const route = state.route
  const builderHost: ConfiguratorHost = {
    _tag: 'Storefront',
    onAddToCart: draft => state.addDraftToCart(draft),
    onQuickOrder: draft => state.startQuickOrder(draft),
    artworkUpload: state.draftArtworkZone,
    blobLinks: state.blobLinks,
    onPreviewArtwork: (artwork, context) => state.artworkPreview.open(artwork, undefined, context),
    onLinkCopied: state.notifyLinkCopied,
    onArtworkRemoved: () => state.showToast(state.i18n.now('cfg-artwork-removed-toast')),
    onDesignOnline: props.onDesignOnline,
  }

  /** "Design in Design Studio" on a product page: loads the preset into the configurator, then opens the editor for its
   * first printable part, so the finished design attaches to that configuration.
   */
  const designFromDetail = async (category: ProductCategory, presetId: PresetId) => {
    await state.openBuilder(category.id, presetId)
    const draft = state.configurator.draft.peek()
    const template = (key: (typeof draft.components)[number]['key']) => ProductCategory.templateFor(category, key)
    const component = draft.components.find(c => template(c.key)?.printable !== false)
    if (!component || draft.categoryId !== category.id) return
    const label = template(component.key)?.label
    await props.onDesignOnline?.({
      categoryId: category.id,
      categoryName: LocalizedString.text(category.name, 'En'),
      componentKey: component.key,
      componentLabel: label ? LocalizedString.text(label, state.i18n.language.peek()) : component.key,
      trimSize: ProductDimensions.finishedBoundingBox(draft.specs.dimensions),
      pageCount: draft.specs.binding?.totalPages,
      designId: draft.designs[component.key],
      finishIds: [],
    })
  }

  return (
    <Switch
      // Also `Checkout` until its session is ready.
      fallback={<CatalogView state={state} filters={filters} designStudioHref={props.designStudioHref} />}
    >
      <Match when={caseOf(route(), 'ProductDetail')}>
        {detail => (
          <ProductDetailView
            state={state}
            categoryId={detail().categoryId}
            selectedPreset={selectedPreset}
            onDesignInStudio={props.onDesignOnline && designFromDetail}
            designStudioHref={props.designStudioHref}
          />
        )}
      </Match>
      <Match when={route()._tag === 'Builder'}>
        <ConfiguratorView ctrl={state.configurator} host={builderHost} showHeader />
      </Match>
      <Match when={route()._tag === 'Checkout' && state.checkoutSession()} keyed>
        {session => <CheckoutView state={state} session={session} />}
      </Match>
      <Match when={route()._tag === 'Account'}>
        <AccountView state={state} />
      </Match>
      <Match when={route()._tag === 'OrderLink'}>
        <OrderLinkView state={state} />
      </Match>
    </Switch>
  )
}

function Footer(props: StorefrontAppProps): JSX.Element {
  const t = (key: string) => props.state.i18n.t(key)
  return (
    <footer
      style={{
        width: '100%',
        'border-top': `1px solid ${Palette.edge}`,
        'background-color': Palette.surface,
        padding: '22px 0',
        margin: '32px 0 0 0',
      }}
    >
      <div
        class="mp-container"
        style={{
          'flex-direction': 'row',
          'flex-wrap': 'wrap',
          'justify-content': 'space-between',
          'align-items': 'center',
          gap: '12px',
        }}
      >
        <div style={rowSm}>
          <LogoMark size={26} />
          <span style={{ 'font-weight': '700', 'font-size': '14px', color: Palette.ink }}>{t('brand-name')}</span>
        </div>
        <div style={{ 'flex-direction': 'row', 'flex-wrap': 'wrap', 'align-items': 'center', gap: '12px' }}>
          <Show when={props.showDemoNote}>
            <span style={smallText}>{t('footer-static-note')}</span>
          </Show>
          <Show when={props.adminHref}>
            {href => (
              <a class="mp-btn mp-btn-secondary mp-btn-sm" href={href()}>
                <Icon name="Shield" size={14} />
                <span>{t('nav-admin')}</span>
              </a>
            )}
          </Show>
        </div>
      </div>
    </footer>
  )
}
