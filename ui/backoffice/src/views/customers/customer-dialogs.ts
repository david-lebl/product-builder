import type { CustomerView } from '@mpb/customers-core'
import type { ConfirmDialogConfig } from '@mpb/ui-kit'
import type { BackofficeState } from '../../state/index.ts'
import type { Texts } from '../manager-parts.tsx'
import { displayName } from './customer-format.ts'

/** Confirmations of the account lifecycle actions. */

/** Approves a pending account, or reactivates a suspended one. */
export const approveDialog = (state: BackofficeState, c: CustomerView, t: Texts): ConfirmDialogConfig => {
  const reactivate = c.status === 'Suspended'
  const name = displayName(c)
  return {
    title: reactivate
      ? t.pick('Reactivate account', 'Obnovit účet')
      : t.pick('Approve customer account', 'Schválit zákaznický účet'),
    message: t.pick(
      `Activate “${name}”? The customer can order again and becomes eligible for invoice terms.`,
      `Aktivovat účet „${name}“? Zákazník bude moci objednávat a lze mu nastavit fakturu se splatností.`,
    ),
    confirmLabel: reactivate ? t.pick('Reactivate', 'Obnovit') : t.pick('Approve', 'Schválit'),
    cancelLabel: t.pick('Cancel', 'Zrušit'),
    tone: 'Primary',
    onConfirm: () => state.approveCustomer(c.id),
  }
}

export const suspendDialog = (state: BackofficeState, c: CustomerView, t: Texts): ConfirmDialogConfig => {
  const name = displayName(c)
  return {
    title: t.pick('Suspend customer account', 'Pozastavit zákaznický účet'),
    message: t.pick(
      `Suspend “${name}”? You can reactivate it later. This is recorded in the audit log.`,
      `Pozastavit účet „${name}“? Účet lze později obnovit. Akce se zapíše do auditu.`,
    ),
    confirmLabel: t.pick('Suspend account', 'Pozastavit účet'),
    cancelLabel: t.pick('Cancel', 'Zrušit'),
    tone: 'Amber',
    reasonLabel: t.pick('Suspension reason', 'Důvod pozastavení'),
    reasonPlaceholder: t.pick('e.g. Overdue invoices...', 'Např. neuhrazené faktury po splatnosti...'),
    reasonRequired: true,
    reasonErrorText: t.pick('Please enter a suspension reason.', 'Zadejte důvod pozastavení.'),
    onConfirm: reason => state.suspendCustomer(c.id, reason ?? ''),
  }
}

export const deactivateDialog = (state: BackofficeState, c: CustomerView, t: Texts): ConfirmDialogConfig => {
  const name = displayName(c)
  return {
    title: t.pick('Deactivate customer account', 'Deaktivovat zákaznický účet'),
    message: t.pick(
      `Permanently deactivate “${name}”? This cannot be undone, revokes invoice terms and is recorded in the audit log.`,
      `Trvale deaktivovat účet „${name}“? Akce je nevratná, zruší fakturu se splatností a zapíše se do auditu.`,
    ),
    confirmLabel: t.pick('Deactivate', 'Deaktivovat'),
    cancelLabel: t.pick('Cancel', 'Zrušit'),
    tone: 'Danger',
    reasonLabel: t.pick('Deactivation reason', 'Důvod deaktivace'),
    reasonPlaceholder: t.pick('e.g. Account closed at customer request...', 'Např. ukončení spolupráce...'),
    reasonRequired: true,
    reasonErrorText: t.pick('Please enter a deactivation reason.', 'Zadejte důvod deaktivace.'),
    onConfirm: reason => state.deactivateCustomer(c.id, reason ?? ''),
  }
}
