import type { IconName } from '@mpb/ui-kit'
import { AdminRoute, type BackofficeState } from '../state/index.ts'

export type NavItem = { route: AdminRoute; icon: IconName; labelKey: string }

export const navItems: readonly NavItem[] = [
  { route: AdminRoute.Dashboard, icon: 'Dashboard', labelKey: 'adm-nav-dashboard' },
  { route: AdminRoute.Orders, icon: 'Inbox', labelKey: 'adm-nav-orders' },
  { route: AdminRoute.Catalog, icon: 'Layers', labelKey: 'adm-nav-catalog' },
  { route: AdminRoute.Pricing, icon: 'Tag', labelKey: 'adm-nav-pricing' },
  { route: AdminRoute.Customers, icon: 'Users', labelKey: 'adm-nav-customers' },
  { route: AdminRoute.StaffAndSettings, icon: 'Settings', labelKey: 'adm-nav-settings' },
]

/** An order's page belongs to the "Orders" section. */
export const isActive = (item: NavItem, active: AdminRoute): boolean =>
  item.route._tag === (active._tag === 'OrderDetail' ? 'Orders' : active._tag)

/** What waits for the staff in that section (0: no badge). */
export function navCount(item: NavItem, state: BackofficeState): number {
  if (item.route._tag === 'Orders') return state.dashboard()?.ordersAwaitingIntake ?? 0
  if (item.route._tag === 'Customers') return state.dashboard()?.pendingB2BCustomers ?? 0
  return 0
}

/** What the shell's parts share: the state and, when the host has a shop to go back to, the way there. */
export type ShellProps = { state: BackofficeState; onBackToStorefront?: (() => unknown) | undefined }
