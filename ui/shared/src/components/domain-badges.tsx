import type { ArtworkStatus } from '@mpb/artwork-core'
import type { CatalogGroup } from '@mpb/catalog-core'
import type { OrderPriority, PaymentStatus } from '@mpb/ordering-core'
import type { CustomerTier, Language } from '@mpb/shared'
import { Badge, type BadgeTone, Icon, type IconName, Palette } from '@mpb/ui-kit'
import type { JSX } from 'solid-js'
import { artworkStatusLabel, paymentStatusLabel, priorityLabel, tierLabel } from './domain-labels.ts'

type TierLook = { bg: string; ink: string; border: string; glyph: string }
const tierLooks: Record<CustomerTier, TierLook> = {
  Standard: { bg: Palette.surfaceAlt, ink: Palette.inkSecondary, border: Palette.edge, glyph: '' },
  Silver: { bg: Palette.silverBg, ink: Palette.silverInk, border: Palette.silverBorder, glyph: '◆ ' },
  Gold: { bg: Palette.goldBg, ink: Palette.goldInk, border: Palette.goldBorder, glyph: '★ ' },
  Platinum: { bg: Palette.platinumBg, ink: Palette.platinumInk, border: Palette.platinumBorder, glyph: '✦ ' },
}

/** Color-coded customer tier pill (Standard = slate, Silver = steel blue, Gold = warm gold, Platinum = royal violet). */
export function TierBadge(props: { tier: CustomerTier; compact?: boolean }): JSX.Element {
  const look = () => tierLooks[props.tier]
  return (
    <span
      style={{
        display: 'inline-flex',
        'align-items': 'center',
        padding: props.compact ? '1px 7px' : '3px 9px',
        'border-radius': '999px',
        'background-color': look().bg,
        color: look().ink,
        border: `1px solid ${look().border}`,
        'font-size': props.compact ? '10px' : '12px',
        'font-weight': '700',
        'line-height': '1.2',
      }}
    >
      {`${look().glyph}${tierLabel(props.tier)}`}
    </span>
  )
}

const priorityTones: Record<OrderPriority, BadgeTone> = { Urgent: 'Rose', Standard: 'Brand', Economy: 'Neutral' }
export function PriorityBadge(props: { priority: OrderPriority; lang: Language }): JSX.Element {
  return <Badge tone={priorityTones[props.priority]}>{priorityLabel(props.priority, props.lang)}</Badge>
}

const paymentTones: Record<PaymentStatus, BadgeTone> = {
  Confirmed: 'Emerald',
  Pending: 'Amber',
  Authorized: 'Brand',
  Failed: 'Rose',
  Refunded: 'Neutral',
}
export function PaymentStatusBadge(props: { status: PaymentStatus; lang: Language }): JSX.Element {
  return <Badge tone={paymentTones[props.status]}>{paymentStatusLabel(props.status, props.lang)}</Badge>
}

const artworkTones: Record<ArtworkStatus['_tag'], BadgeTone> = {
  OperatorApproved: 'Emerald',
  PreflightPassed: 'Emerald',
  ChangesRequested: 'Amber',
  PreflightFailed: 'Rose',
  Rejected: 'Rose',
  Uploaded: 'Neutral',
}
export function ArtworkStatusBadge(props: { status: ArtworkStatus; lang: Language }): JSX.Element {
  return <Badge tone={artworkTones[props.status._tag]}>{artworkStatusLabel(props.status, props.lang)}</Badge>
}

type GroupLook = { accent: string; soft: string; glyph: IconName }
const groupLooks: Record<CatalogGroup, GroupLook> = {
  Sheet: { accent: Palette.brand, soft: Palette.brandSoft, glyph: 'FileText' },
  LargeFormat: { accent: Palette.emerald, soft: Palette.emeraldSoft, glyph: 'Image' },
  Bound: { accent: Palette.violet, soft: Palette.violetSoft, glyph: 'Book' },
  Specialty: { accent: Palette.amber, soft: Palette.amberSoft, glyph: 'Box' },
  Promotional: { accent: Palette.sky, soft: Palette.skySoft, glyph: 'Star' },
}

/** Accent (foreground) and soft (tint) color of a catalog group; theme-aware CSS variables. */
export const groupAccent = (group: CatalogGroup): readonly [accent: string, soft: string] => [
  groupLooks[group].accent,
  groupLooks[group].soft,
]

export const groupGlyph = (group: CatalogGroup): IconName => groupLooks[group].glyph

/** Tinted rounded tile holding the group glyph (product lists, detail headers). */
export function GroupIcon(props: { group: CatalogGroup; size?: number }): JSX.Element {
  const size = () => props.size ?? 42
  const look = () => groupLooks[props.group]
  return (
    <div
      style={{
        'flex-direction': 'row',
        'align-items': 'center',
        'justify-content': 'center',
        width: `${size()}px`,
        height: `${size()}px`,
        'border-radius': `${Math.trunc(size() * 0.3)}px`,
        'background-color': look().soft,
        color: look().accent,
        'flex-shrink': '0',
      }}
    >
      <Icon name={look().glyph} size={Math.trunc(size() * 0.5)} />
    </div>
  )
}
