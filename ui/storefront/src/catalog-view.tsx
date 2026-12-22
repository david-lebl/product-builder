import { CatalogGroup, type ProductCatalog, type ShowcaseListing } from '@mpb/catalog-core'
import { type Language, LocalizedString } from '@mpb/shared'
import { EmptyState, Icon, type IconName, mutedText, Palette, type Ref, ref, run, smallText } from '@mpb/ui-kit'
import { catalogGroupLabel, groupAccent, groupGlyph, pluralKey } from '@mpb/ui-shared'
import { createMemo, For, type JSX, Show } from 'solid-js'
import type { StorefrontState } from './storefront-state.ts'
import { StudioLink, StudioPromo } from './studio-promo.tsx'

/** The catalog page's filters, kept while other pages are shown. */
export type CatalogFilters = { search: Ref<string>; group: Ref<CatalogGroup | undefined> }
export const makeCatalogFilters = (): CatalogFilters => ({
  search: ref(''),
  group: ref<CatalogGroup | undefined>(undefined),
})

function matches(catalog: ProductCatalog, listing: ShowcaseListing, query: string, lang: Language): boolean {
  if (!query) return true
  const category = catalog.categories[listing.categoryId]
  return [
    ...(category ? [LocalizedString.text(category.name, lang), LocalizedString.text(category.name, 'En')] : []),
    LocalizedString.text(listing.tagline, lang),
    LocalizedString.text(listing.detailedDescription, lang),
    catalogGroupLabel(listing.group, lang),
  ].some(text => text.toLowerCase().includes(query))
}

/** Responsive product catalog page with hero banner, live search, group filter pills & product cards. */
export function CatalogView(props: {
  state: StorefrontState
  filters: CatalogFilters
  designStudioHref?: string | undefined
}): JSX.Element {
  const { state, filters } = props
  const t = (key: string) => state.i18n.t(key)
  const shown = createMemo(() => {
    const query = filters.search().trim().toLowerCase()
    const group = filters.group()
    return state
      .listingsRef()
      .filter(
        l => (group === undefined || group === l.group) && matches(state.catalogRef(), l, query, state.i18n.language()),
      )
  })
  return (
    <div style={{ 'flex-direction': 'column', gap: '28px', width: '100%' }}>
      <Hero state={state} designStudioHref={props.designStudioHref} />

      <div style={{ 'flex-direction': 'column', gap: '14px' }}>
        <div
          style={{
            'flex-direction': 'row',
            'flex-wrap': 'wrap',
            gap: '12px',
            'align-items': 'center',
            'justify-content': 'space-between',
          }}
        >
          <div class="mp-search" style={{ 'max-width': '440px', 'flex-grow': '1', 'flex-basis': '300px' }}>
            <span class="mp-search-icon">
              <Icon name="Search" size={17} />
            </span>
            <input
              type="search"
              class="mp-input mp-search-input"
              aria-label={t('catalog-search-placeholder')}
              value={filters.search()}
              onInput={ev => filters.search.set(ev.currentTarget.value)}
              placeholder={t('catalog-search-placeholder')}
            />
          </div>
          <span style={{ ...smallText, 'font-weight': '600' }}>
            {state.i18n.t('catalog-results-count', { count: String(shown().length) })}
          </span>
        </div>
        <GroupPills state={state} group={filters.group} />
      </div>

      <Show
        when={shown().length > 0}
        fallback={
          <EmptyState
            icon="Search"
            title={<span>{t('catalog-empty-title')}</span>}
            description={<span>{t('catalog-empty-desc')}</span>}
            action={
              <button
                class="mp-btn mp-btn-secondary"
                onClick={() => {
                  filters.search.set('')
                  filters.group.set(undefined)
                }}
              >
                <Icon name="Refresh" size={15} />
                <span>{t('catalog-clear-filters')}</span>
              </button>
            }
          />
        }
      >
        <div class="mp-card-grid">
          <For each={shown()}>{listing => <ProductCard state={state} listing={listing} />}</For>
        </div>
      </Show>

      <Show when={props.designStudioHref}>
        {href => (
          <StudioPromo state={state}>
            <StudioLink state={state} href={href()} />
          </StudioPromo>
        )}
      </Show>
    </div>
  )
}

const heroPill: JSX.CSSProperties = {
  'flex-direction': 'row',
  'align-items': 'center',
  'border-radius': '999px',
  color: 'white',
}

function Hero(props: { state: StorefrontState; designStudioHref: string | undefined }): JSX.Element {
  const t = (key: string) => props.state.i18n.t(key)
  const feature = (icon: IconName, key: string) => (
    <span
      style={{
        ...heroPill,
        gap: '7px',
        padding: '6px 12px',
        'background-color': 'rgba(255, 255, 255, 0.12)',
        border: '1px solid rgba(255, 255, 255, 0.22)',
        'font-size': '13px',
        'font-weight': '600',
      }}
    >
      <Icon name={icon} size={15} />
      <span>{t(key)}</span>
    </span>
  )
  return (
    <section class="mp-hero">
      <span
        style={{
          ...heroPill,
          'align-self': 'flex-start',
          padding: '5px 12px',
          'background-color': 'rgba(255, 255, 255, 0.16)',
          border: '1px solid rgba(255, 255, 255, 0.24)',
          'font-size': '12px',
          'font-weight': '700',
          'letter-spacing': '0.4px',
        }}
      >
        {t('catalog-hero-badge')}
      </span>
      <h1 class="mp-hero-title" style={{ margin: '0', 'max-width': '760px' }}>
        {t('catalog-hero-title')}
      </h1>
      <p
        style={{
          'font-size': '16px',
          'line-height': '1.65',
          color: 'rgba(255, 255, 255, 0.88)',
          'max-width': '660px',
          margin: '0',
        }}
      >
        {t('catalog-hero-subtitle')}
      </p>
      <div style={{ 'flex-direction': 'row', 'flex-wrap': 'wrap', gap: '10px', margin: '8px 0 0 0' }}>
        <button
          class="mp-btn mp-hero-cta-light"
          style={{
            'background-color': 'white',
            color: Palette.brandDeep,
            padding: '12px 20px',
            'border-radius': '12px',
            'font-weight': '700',
            'box-shadow': '0 8px 20px -6px rgba(15, 23, 42, 0.35)',
          }}
          onClick={() => run(() => props.state.openBuilder())}
        >
          <Icon name="Wand" size={17} />
          <span>{t('catalog-hero-cta')}</span>
          <Icon name="ArrowRight" size={16} />
        </button>
        <Show when={props.designStudioHref}>
          {href => (
            <a
              class="mp-btn mp-hero-cta-glass"
              style={{
                'background-color': 'rgba(255, 255, 255, 0.12)',
                color: 'white',
                padding: '12px 20px',
                'border-radius': '12px',
                'font-weight': '700',
                border: '1px solid rgba(255, 255, 255, 0.32)',
              }}
              href={href()}
            >
              <Icon name="Palette" size={17} />
              <span>{t('catalog-hero-studio-cta')}</span>
            </a>
          )}
        </Show>
      </div>
      <div style={{ 'flex-direction': 'row', 'flex-wrap': 'wrap', gap: '8px', margin: '6px 0 0 0' }}>
        {feature('Zap', 'catalog-hero-feat-pricing')}
        {feature('Layers', 'catalog-hero-feat-imposition')}
        {feature('Percent', 'catalog-hero-feat-b2b')}
        <Show when={props.designStudioHref}>{feature('Palette', 'catalog-hero-feat-studio')}</Show>
      </div>
    </section>
  )
}

function GroupPills(props: { state: StorefrontState; group: Ref<CatalogGroup | undefined> }): JSX.Element {
  const listings = () => props.state.listingsRef()
  const pill = (group: CatalogGroup | undefined, icon: IconName, label: () => string) => {
    const active = () => props.group() === group
    const count = () => listings().filter(l => group === undefined || l.group === group).length
    return (
      <button
        class={active() ? 'mp-pill-active' : 'mp-pill'}
        aria-pressed={active()}
        onClick={() => props.group.set(group)}
      >
        <Icon name={icon} size={14} />
        <span>{label()}</span>
        <span
          style={{
            padding: '1px 7px',
            'border-radius': '999px',
            'font-size': '11px',
            'font-weight': '700',
            'background-color': active() ? 'rgba(255, 255, 255, 0.22)' : Palette.surfaceAlt,
            color: active() ? 'white' : Palette.inkMuted,
          }}
        >
          {count()}
        </span>
      </button>
    )
  }
  return (
    <div style={{ 'flex-direction': 'row', 'flex-wrap': 'wrap', gap: '8px' }} role="group">
      {pill(undefined, 'Grid', () => props.state.i18n.t('catalog-filter-all'))}
      <For each={CatalogGroup.options}>
        {group => pill(group, groupGlyph(group), () => catalogGroupLabel(group, props.state.i18n.language()))}
      </For>
    </div>
  )
}

const chipCount = (n: number): { count: string } => ({ count: String(n) })

/** The whole card opens the product detail page; the inner buttons stop propagation so "Details" doesn't navigate twice
 * and "Configure" isn't overridden by the card click.
 */
function ProductCard(props: { state: StorefrontState; listing: ShowcaseListing }): JSX.Element {
  const { state } = props
  const { i18n } = state
  const lang = i18n.language
  const id = () => props.listing.categoryId
  const category = () => state.catalogRef().categories[id()]
  const title = () => {
    const c = category()
    return c ? LocalizedString.text(c.name, lang()) : id()
  }
  const presets = () => category()?.presets.length ?? 0
  const parts = () => category()?.components.length ?? 1
  const open = (ev: Event, action: () => unknown) => {
    ev.stopPropagation()
    run(action)
  }
  return (
    <div class="mp-card-product" data-mp-product-card={id()} onClick={() => run(() => state.openProductDetail(id()))}>
      <CardVisual listing={props.listing} title={title()} lang={lang()} />
      <div class="mp-product-body">
        <h3
          style={{
            margin: '0',
            'font-size': '17px',
            'font-weight': '700',
            'letter-spacing': '-0.2px',
            color: Palette.ink,
          }}
        >
          {title()}
        </h3>
        <p style={{ ...mutedText, margin: '0', 'flex-grow': '1' }}>
          {LocalizedString.text(props.listing.tagline, lang())}
        </p>
        <div style={{ 'flex-direction': 'row', 'flex-wrap': 'wrap', gap: '6px' }}>
          <Show when={presets() > 0}>
            <span class="mp-chip">
              <Icon name="Sparkles" size={13} />
              <span>{i18n.t(pluralKey('catalog-presets', presets(), lang()), chipCount(presets()))}</span>
            </span>
          </Show>
          <Show when={parts() > 1}>
            <span class="mp-chip">
              <Icon name="Layers" size={13} />
              <span>{i18n.t(pluralKey('catalog-parts', parts(), lang()), chipCount(parts()))}</span>
            </span>
          </Show>
        </div>
        <div style={{ 'flex-direction': 'row', gap: '8px', 'flex-wrap': 'wrap', padding: '6px 0 0 0' }}>
          <button
            class="mp-btn mp-btn-secondary mp-btn-sm"
            style={{ 'flex-grow': '1' }}
            onClick={ev => open(ev, () => state.openProductDetail(id()))}
          >
            <span>{i18n.t('catalog-btn-details')}</span>
          </button>
          <button
            class="mp-btn mp-btn-primary mp-btn-sm"
            style={{ 'flex-grow': '1' }}
            onClick={ev => open(ev, () => state.openBuilder(id()))}
          >
            <span>{i18n.t('catalog-btn-configure')}</span>
            <Icon name="ArrowRight" size={15} />
          </button>
        </div>
      </div>
    </div>
  )
}

function CardVisual(props: { listing: ShowcaseListing; title: string; lang: Language }): JSX.Element {
  const accent = () => groupAccent(props.listing.group)[0]
  const soft = () => groupAccent(props.listing.group)[1]
  const badge = (position: JSX.CSSProperties) => (
    <span
      style={{
        padding: '4px 10px',
        'border-radius': '999px',
        'background-color': Palette.surface,
        border: `1px solid ${Palette.edge}`,
        color: accent(),
        'font-size': '12px',
        'font-weight': '700',
        'z-index': '1',
        ...position,
      }}
    >
      {catalogGroupLabel(props.listing.group, props.lang)}
    </span>
  )
  return (
    <Show
      when={props.listing.imageUrl}
      fallback={
        <div
          class="mp-product-visual"
          style={{
            background: `linear-gradient(to bottom right, ${soft()} 0%, ${Palette.surface} 100%)`,
            color: accent(),
          }}
        >
          <div class="mp-product-glyph" style={{ color: accent() }}>
            <Icon name={groupGlyph(props.listing.group)} size={26} strokeWidth={1.8} />
          </div>
          {badge({ position: 'relative' })}
        </div>
      }
    >
      {url => (
        <div class="mp-product-visual mp-product-visual-img">
          <img src={url()} alt={props.title} class="mp-product-img" />
          {badge({
            position: 'absolute',
            top: '12px',
            right: '12px',
            'box-shadow': `0 2px 8px -2px ${Palette.shadowMedium}`,
          })}
        </div>
      )}
    </Show>
  )
}
