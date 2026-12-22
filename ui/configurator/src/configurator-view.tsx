import type { Language } from '@mpb/shared'
import { AlertBanner, Icon, mutedText, Palette, run } from '@mpb/ui-kit'
import { PriceMatrixModal } from '@mpb/ui-shared'
import { type JSX, Show } from 'solid-js'
import type { ConfiguratorController } from './configurator-controller.ts'
import type { ConfiguratorHost } from './configurator-host.ts'
import type { CartLineMode } from './statuses.ts'
import { ArtworkCard } from './views/artwork-card.tsx'
import { ComponentsCard } from './views/components-card.tsx'
import { PriceDock } from './views/price-dock.tsx'
import { ProductCard } from './views/product-card.tsx'
import { asStorefront, QuoteSidebar } from './views/quote-sidebar.tsx'
import { SpecsCard } from './views/specs-card.tsx'
import { SpeedCard } from './views/speed-card.tsx'

/** The responsive product configurator of the storefront and the embeddable calculator. */
export function ConfiguratorView(props: {
  ctrl: ConfiguratorController
  host: ConfiguratorHost
  /** The page heading (default). */
  showHeader?: boolean
}): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const lang = () => props.ctrl.i18n.language()
  const catalog = () => props.ctrl.catalogRef()
  const category = () => props.ctrl.currentCategory(props.ctrl.draft(), catalog())
  return (
    <div style={{ 'flex-direction': 'column', gap: '20px', width: '100%' }}>
      <Show when={props.showHeader !== false}>
        <div style={{ 'flex-direction': 'column', gap: '4px' }}>
          <h1 style={{ 'font-size': '26px', 'font-weight': '800', margin: '0', color: Palette.ink }}>
            {t('cfg-title')}
          </h1>
          <p style={{ ...mutedText, margin: '0' }}>{t('cfg-subtitle')}</p>
        </div>
      </Show>
      <LineModeBanner ctrl={props.ctrl} />
      <div class="mp-split-layout">
        <div class="mp-split-main">
          <Show when={category()} fallback={<NoProduct lang={lang()} />}>
            {current => (
              <div style={{ 'flex-direction': 'column', gap: '20px' }}>
                <ProductCard ctrl={props.ctrl} catalog={catalog()} category={current()} lang={lang()} />
                <ComponentsCard ctrl={props.ctrl} catalog={catalog()} category={current()} lang={lang()} />
                <SpecsCard ctrl={props.ctrl} category={current()} lang={lang()} />
                <SpeedCard ctrl={props.ctrl} isCalculator={props.host._tag === 'Calculator'} lang={lang()} />
                <Show when={asStorefront(props.host)}>
                  {host => <ArtworkCard ctrl={props.ctrl} category={current()} host={host()} lang={lang()} />}
                </Show>
              </div>
            )}
          </Show>
        </div>
        {/* Replaced by the price dock at <= 960px. */}
        <div class="mp-split-aside mp-dock-aside">
          <QuoteSidebar ctrl={props.ctrl} host={props.host} lang={lang()} />
        </div>
      </div>
      <PriceDock ctrl={props.ctrl} host={props.host} lang={lang()} />
      <PriceMatrixPopup ctrl={props.ctrl} lang={lang()} />
    </div>
  )
}

function NoProduct(props: { lang: Language }): JSX.Element {
  const isCs = () => props.lang === 'Cs'
  return (
    <AlertBanner
      tone="Rose"
      title={<span>{isCs() ? 'Produkt není dostupný' : 'Product Unavailable'}</span>}
      lines={[
        isCs()
          ? 'Žádná aktivní kategorie produktu není momentálně k dispozici.'
          : 'No active product category is currently available.',
      ]}
    />
  )
}

/** Shown while a cart line is re-opened: what saving will do, and a way out. */
function LineModeBanner(props: { ctrl: ConfiguratorController }): JSX.Element {
  const t = props.ctrl.i18n.t.bind(props.ctrl.i18n)
  const kind = (mode: CartLineMode) => (mode._tag === 'Edit' ? 'edit' : 'copy')
  return (
    <Show when={props.ctrl.lineMode()}>
      {mode => (
        <div class="mp-cfg-line-banner" role="status">
          <span class="mp-cfg-line-banner-icon">
            <Icon name={mode()._tag === 'Edit' ? 'Pencil' : 'Copy'} size={18} />
          </span>
          <div style={{ 'flex-direction': 'column', gap: '2px', 'flex-grow': '1' }}>
            <div style={{ 'font-weight': '700', 'font-size': '14px' }}>{t(`cfg-line-${kind(mode())}-title`)}</div>
            <div style={{ 'font-size': '13px', 'line-height': '1.4' }}>{t(`cfg-line-${kind(mode())}-desc`)}</div>
          </div>
          <button class="mp-btn mp-btn-ghost mp-btn-sm" onClick={() => run(() => props.ctrl.leaveLineMode())}>
            {t('cfg-line-cancel')}
          </button>
        </div>
      )}
    </Show>
  )
}

function PriceMatrixPopup(props: { ctrl: ConfiguratorController; lang: Language }): JSX.Element {
  const speedOptions = () => {
    const status = props.ctrl.quoteStatus()
    return status._tag === 'Ready' ? status.result.speedOptions : []
  }
  return (
    <Show when={props.ctrl.priceMatrixOpen()}>
      <PriceMatrixModal
        status={props.ctrl.priceMatrix()}
        selectedQuantity={props.ctrl.draft().specs.quantity}
        selectedSpeed={props.ctrl.draft().speed}
        i18n={props.ctrl.i18n}
        lang={props.lang}
        subtitle={props.ctrl.i18n.t('matrix-subtitle')}
        onSelect={(quantity, speed) => props.ctrl.selectQuantityAndSpeed(quantity, speed)}
        onClose={() => props.ctrl.closePriceMatrix()}
        speedOptions={speedOptions()}
      />
    </Show>
  )
}
