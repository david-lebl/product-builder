import type { StaffAuthResult } from '@mpb/backoffice-api'
import { Icon, NetworkBar, Palette, rowBetween, rowSm, Toasts } from '@mpb/ui-kit'
import { PreviewModal } from '@mpb/ui-shared'
import { type JSX, Show } from 'solid-js'
import { keptViews } from './shell/kept-views.ts'
import type { ShellProps } from './shell/navigation.ts'
import { Sidebar } from './shell/sidebar.tsx'
import { MobileNav, Topbar } from './shell/topbar.tsx'
import type { AdminRoute, BackofficeState } from './state/index.ts'
import { AdminLoginView } from './views/admin-login-view.tsx'
import { CatalogManagerView } from './views/catalog-manager-view.tsx'
import { CustomerManagerView } from './views/customer-manager-view.tsx'
import { DashboardView } from './views/dashboard-view.tsx'
import { OrderDetailView } from './views/order-detail-view.tsx'
import { OrderIntakeView } from './views/order-intake-view.tsx'
import { PricingManagerView } from './views/pricing-manager-view.tsx'
import { StaffSettingsView } from './views/staff-settings-view.tsx'

/** The whole responsive backoffice: login gate, sidebar, topbar, mobile navigation, routed views and toasts. */
export function BackofficeApp(
  props: ShellProps & {
    /** In-flight request count (HTTP hosts); shows a top progress bar. */
    networkActivity?: (() => number) | undefined
  },
): JSX.Element {
  const { state } = props
  return (
    <>
      <Show when={props.networkActivity}>
        {inFlight => <NetworkBar inFlight={inFlight()()} label={state.i18n.t('net-loading')} />}
      </Show>
      <Show
        when={state.auth()}
        fallback={<AdminLoginView state={state} onBackToStorefront={props.onBackToStorefront} />}
      >
        {auth => <Shell state={state} onBackToStorefront={props.onBackToStorefront} staff={auth().employee} />}
      </Show>
      <PreviewModal
        handle={state.artworkPreview}
        lang={state.i18n.language()}
        onCopiedLink={() => state.notifyLinkCopied()}
      />
      <Toasts state={state.toast} />
    </>
  )
}

function Shell(props: ShellProps & { staff: StaffAuthResult['employee'] }): JSX.Element {
  const { state } = props
  return (
    <div class="mp-admin-shell">
      <Sidebar {...props} />
      <div class="mp-admin-workspace">
        {/* Sticky wrapper: the mobile navigation opens under the topbar at the current scroll position. */}
        <div class="mp-admin-topbar-wrap">
          <Topbar {...props} />
          <MobileNav {...props} />
        </div>
        <main class="mp-admin-content">
          <Show when={state.errorBanner()}>{message => <ErrorBanner state={state} message={message()} />}</Show>
          <RoutedView state={state} />
        </main>
      </div>
    </div>
  )
}

function ErrorBanner(props: { state: BackofficeState; message: string }): JSX.Element {
  return (
    <div
      role="alert"
      style={{
        ...rowBetween,
        padding: '10px 10px 10px 14px',
        'border-radius': '12px',
        'background-color': Palette.roseSoft,
        border: `1px solid ${Palette.roseBorder}`,
        color: Palette.roseInk,
      }}
    >
      <div style={rowSm}>
        <Icon name="AlertTriangle" size={17} />
        <span style={{ 'font-size': '13px', 'font-weight': '600' }}>{props.message}</span>
      </div>
      <button
        class="mp-icon-btn mp-icon-btn-sm"
        style={{ color: Palette.roseInk }}
        aria-label="Dismiss"
        onClick={() => props.state.dismissError()}
      >
        <Icon name="Close" size={15} />
      </button>
    </div>
  )
}

const views: Record<AdminRoute['_tag'], (props: { state: BackofficeState }) => JSX.Element> = {
  Dashboard: DashboardView,
  Orders: OrderIntakeView,
  OrderDetail: OrderDetailView,
  Catalog: CatalogManagerView,
  Pricing: PricingManagerView,
  Customers: CustomerManagerView,
  StaffAndSettings: StaffSettingsView,
}

/** The current route's view, kept until sign-out. */
function RoutedView(props: { state: BackofficeState }): JSX.Element {
  const view = keptViews((tag: AdminRoute['_tag']) => {
    const View = views[tag]
    return <View state={props.state} />
  })
  return <>{view(props.state.route()._tag)}</>
}
