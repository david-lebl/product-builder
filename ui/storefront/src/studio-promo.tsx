import { Icon, type IconName } from '@mpb/ui-kit'
import type { JSX } from 'solid-js'
import type { StorefrontState } from './storefront-state.ts'

/** Design Studio promotional band shared by the catalog and the product detail page; `children` is its button. */
export function StudioPromo(props: { state: StorefrontState; children: JSX.Element }): JSX.Element {
  const t = (key: string) => props.state.i18n.t(key)
  const feature = (icon: IconName, key: string) => (
    <li>
      <span class="mp-studio-feat-icon">
        <Icon name={icon} size={15} />
      </span>
      <span>{t(key)}</span>
    </li>
  )
  const tool = (icon: IconName) => (
    <span>
      <Icon name={icon} size={14} />
    </span>
  )
  return (
    <section class="mp-studio-promo">
      <div class="mp-studio-copy">
        <span class="mp-studio-eyebrow">
          <Icon name="Sparkles" size={13} />
          {t('studio-eyebrow')}
        </span>
        <h2 class="mp-studio-title">{t('studio-title')}</h2>
        <p style={{ margin: '0', 'font-size': '15px', 'line-height': '1.6', color: 'rgba(255, 255, 255, 0.86)' }}>
          {t('studio-subtitle')}
        </p>
        <ul class="mp-studio-feats">
          {feature('Grid', 'studio-feat-templates')}
          {feature('Image', 'studio-feat-photos')}
          {feature('Ruler', 'studio-feat-bleed')}
          {feature('CheckCircle', 'studio-feat-preflight')}
        </ul>
        <div style={{ 'flex-direction': 'row', 'flex-wrap': 'wrap', gap: '10px', margin: '4px 0 0 0' }}>
          {props.children}
        </div>
      </div>
      <div class="mp-studio-visual" aria-hidden="true">
        <div class="mp-studio-window">
          <div class="mp-studio-window-bar">
            <span />
            <span />
            <span />
          </div>
          <div class="mp-studio-window-body">
            <div class="mp-studio-tools">
              {tool('Pencil')}
              {tool('Image')}
              {tool('Layers')}
              {tool('Palette')}
            </div>
            <div class="mp-studio-canvas">
              <div class="mp-studio-card">
                <div class="mp-studio-card-photo" />
                <div class="mp-studio-card-lines">
                  <span />
                  <span />
                  <span />
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </section>
  )
}

/** The promo's link to the standalone Design Studio page. */
export function StudioLink(props: { state: StorefrontState; href: string }): JSX.Element {
  return (
    <a class="mp-btn mp-studio-cta" href={props.href}>
      <Icon name="Palette" size={17} />
      <span>{props.state.i18n.t('studio-open')}</span>
      <Icon name="ArrowRight" size={16} />
    </a>
  )
}
