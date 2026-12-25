import type { ProductCategory } from '@mpb/catalog-core'
import { type CategoryId, LocalizedString } from '@mpb/shared'
import { AlertBanner, Badge, type BadgeTone, Icon, type IconName, Palette, run, smallText } from '@mpb/ui-kit'
import { catalogGroupLabel, groupAccent, groupGlyph, PriceMatrixView } from '@mpb/ui-shared'
import { type JSX, Match, Show, Switch } from 'solid-js'
import { caseOf } from '../case-of.ts'
import { StudioLink, StudioPromo } from '../studio-promo.tsx'
import { BuyBox } from './buy-box.tsx'
import { DetailContext, type ProductDetailProps } from './context.ts'
import { Description, HowItWorks, PresetComparison, Specs } from './detail-sections.tsx'

/** E-shop style product detail page.
 *
 * Desktop: product image gallery on the left, buy box on the right. The buy box leads with the platform's primary paths
 * (configure your own product, or design it in the Design Studio) and offers ready-made presets as a secondary "quick
 * start". Below: full description, specifications, a preset comparison, the price matrix, a Design Studio promo and the
 * "how it works" steps. Tablet and mobile stack everything.
 */
export function ProductDetailView(props: ProductDetailProps & { categoryId: CategoryId }): JSX.Element {
  const category = () => props.state.catalogRef().categories[props.categoryId]
  const problem = (tone: BadgeTone, titleKey: string, line: string) => (
    <div class="mp-card">
      <AlertBanner tone={tone} title={<span>{props.state.i18n.t(titleKey)}</span>} lines={[line]} />
      <button class="mp-btn mp-btn-secondary" onClick={() => run(props.state.openCatalog)}>
        {props.state.i18n.t('detail-back')}
      </button>
    </div>
  )
  return (
    <Show when={category()} fallback={problem('Rose', 'detail-not-found-title', props.categoryId)}>
      {cat => (
        <Show
          when={cat().enabled}
          fallback={problem(
            'Amber',
            'detail-unavailable-title',
            LocalizedString.text(cat().name, props.state.i18n.language()),
          )}
        >
          <ProductPage {...props} category={cat()} />
        </Show>
      )}
    </Show>
  )
}

function ProductPage(props: ProductDetailProps & { category: ProductCategory }): JSX.Element {
  const c = new DetailContext(props, () => props.category)
  return (
    <div style={{ 'flex-direction': 'column', gap: '28px', width: '100%' }}>
      <Breadcrumb c={c} />
      <div class="mp-pd-top">
        <Gallery c={c} />
        <BuyBox c={c} />
      </div>
      <TrustStrip c={c} />
      <div class="mp-pd-details">
        <div class="mp-pd-details-main">
          <Description c={c} />
          <Show when={c.presets().length > 1}>
            <PresetComparison c={c} />
          </Show>
        </div>
        <div class="mp-pd-details-aside">
          <Specs c={c} />
          <HowItWorks c={c} />
        </div>
      </div>
      <Show when={c.activePreset()}>
        {preset => (
          <PriceMatrixView
            status={c.matrixOf(preset())}
            selectedQuantity={c.quantityOf(preset())}
            selectedSpeed={c.speedOf(preset())}
            i18n={c.state.i18n}
            lang={c.lang()}
            subtitle={c.t('matrix-preset-subtitle', { preset: LocalizedString.text(preset().name, c.lang()) })}
            onSelect={(quantity, speed) => c.state.setPresetQuantityAndSpeed(c.cat().id, preset().id, quantity, speed)}
            speedOptions={caseOf(c.quoteOf(preset()), 'Ready')?.result.speedOptions ?? []}
          />
        )}
      </Show>
      <DesignPromo c={c} />
    </div>
  )
}

const inlineIcon: JSX.CSSProperties = { 'flex-direction': 'row', 'align-items': 'center' }

function Breadcrumb(props: { c: DetailContext }): JSX.Element {
  const { c } = props
  const separator = () => (
    <span style={{ ...inlineIcon, color: Palette.inkMuted }}>
      <Icon name="ChevronRight" size={13} />
    </span>
  )
  return (
    <nav class="mp-pd-breadcrumb" aria-label="Breadcrumb">
      <button class="mp-pd-crumb" onClick={() => run(c.state.openCatalog)}>
        <Icon name="ArrowLeft" size={14} />
        {c.t('nav-catalog')}
      </button>
      <Show when={c.listing()}>
        {listing => (
          <>
            {separator()}
            <span style={{ color: Palette.inkMuted }}>{catalogGroupLabel(listing().group, c.lang())}</span>
          </>
        )}
      </Show>
      {separator()}
      <span style={{ color: Palette.ink, 'font-weight': '600' }}>{LocalizedString.text(c.cat().name, c.lang())}</span>
    </nav>
  )
}

function Gallery(props: { c: DetailContext }): JSX.Element {
  const { c } = props
  const group = () => c.listing()?.group
  const colors = () => {
    const g = group()
    return g ? groupAccent(g) : ([Palette.brand, Palette.brandSoft] as const)
  }
  const glyph = (): IconName => {
    const g = group()
    return g ? groupGlyph(g) : 'Package'
  }
  const chip = (icon: IconName, key: string) => (
    <span class="mp-chip">
      <Icon name={icon} size={13} />
      {c.t(key)}
    </span>
  )
  return (
    <div class="mp-pd-gallery">
      <Show
        when={c.listing()?.imageUrl}
        fallback={
          <div
            class="mp-pd-media mp-pd-media-glyph"
            style={{
              background: `linear-gradient(to bottom right, ${colors()[1]} 0%, ${Palette.surface} 100%)`,
              color: colors()[0],
            }}
          >
            <div class="mp-product-glyph" style={{ width: '96px', height: '96px', 'border-radius': '28px' }}>
              <Icon name={glyph()} size={44} strokeWidth={1.6} />
            </div>
          </div>
        }
      >
        {url => (
          <div class="mp-pd-media">
            <img src={url()} alt={LocalizedString.text(c.cat().name, c.lang())} class="mp-product-img" />
          </div>
        )}
      </Show>
      <div style={{ 'flex-direction': 'row', 'flex-wrap': 'wrap', gap: '8px' }}>
        <Show when={group()}>{g => <Badge tone="Brand">{catalogGroupLabel(g(), c.lang())}</Badge>}</Show>
        {chip('Zap', 'detail-feat-live-price')}
        {chip('CheckCircle', 'detail-feat-preflight')}
        <Show when={c.props.onDesignInStudio || c.props.designStudioHref}>
          {chip('Palette', 'detail-feat-design-online')}
        </Show>
      </div>
    </div>
  )
}

function TrustStrip(props: { c: DetailContext }): JSX.Element {
  const { t } = props.c
  const item = (icon: IconName, key: string) => (
    <div class="mp-pd-trust-item">
      <span class="mp-pd-trust-icon">
        <Icon name={icon} size={18} />
      </span>
      <div style={{ 'flex-direction': 'column', gap: '2px', 'min-width': '0' }}>
        <span style={{ 'font-size': '14px', 'font-weight': '700', color: Palette.ink }}>{t(`${key}-title`)}</span>
        <span style={smallText}>{t(`${key}-desc`)}</span>
      </div>
    </div>
  )
  return (
    <div class="mp-pd-trust">
      {item('Zap', 'detail-trust-price')}
      {item('Shield', 'detail-trust-proof')}
      {item('Truck', 'detail-trust-ship')}
      {item('Percent', 'detail-trust-b2b')}
    </div>
  )
}

function DesignPromo(props: { c: DetailContext }): JSX.Element {
  const { c } = props
  const embedded = () => (c.props.onDesignInStudio ? c.activePreset() : undefined)
  return (
    <Show when={c.props.onDesignInStudio || c.props.designStudioHref}>
      <StudioPromo state={c.state}>
        <Switch>
          <Match when={embedded()}>
            {preset => (
              <button
                class="mp-btn mp-studio-cta"
                onClick={() => run(() => c.props.onDesignInStudio?.(c.cat(), preset().id))}
              >
                <Icon name="Palette" size={17} />
                <span>{c.t('detail-design-studio-cta')}</span>
                <Icon name="ArrowRight" size={16} />
              </button>
            )}
          </Match>
          <Match when={c.props.designStudioHref}>{href => <StudioLink state={c.state} href={href()} />}</Match>
        </Switch>
      </StudioPromo>
    </Show>
  )
}
