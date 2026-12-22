import { Clipart, ClipartKind, DesignDocument, type ShapeKind } from '@mpb/design-core'
import { Icon, IconLabel } from '@mpb/ui-kit'
import { For, type JSX, Show } from 'solid-js'
import type { EditorController } from '../../editor-controller.ts'
import type { TextPreset } from '../../editor-models.ts'
import { PanelButton, PanelSection } from '../editor-widgets.tsx'

// ── Text ─────────────────────────────────────────────────────────────────────

const presets: readonly (readonly [preset: TextPreset, className: string, key: string])[] = [
  ['Heading', 've-text-preset-h', 've-text-add-heading'],
  ['Subheading', 've-text-preset-s', 've-text-add-subheading'],
  ['Body', 've-text-preset-b', 've-text-add-body'],
  ['Script', 've-text-preset-script', 've-text-add-script'],
]

export function TextPanel(props: { ctrl: EditorController }): JSX.Element {
  return (
    <div class="ve-stack">
      <For each={presets}>
        {([preset, className, key]) => (
          <button class={`ve-text-preset ${className}`} onClick={() => props.ctrl.addText(preset)}>
            {props.ctrl.i18n.t(key)}
          </button>
        )}
      </For>
      <p class="ve-hint">{props.ctrl.i18n.t('ve-text-hint')}</p>
    </div>
  )
}

// ── Photos ───────────────────────────────────────────────────────────────────

export function PhotosPanel(props: { ctrl: EditorController }): JSX.Element {
  const ctrl = props.ctrl
  const t = (key: string) => ctrl.i18n.t(key)
  return (
    <div class="ve-stack">
      <button class="mp-btn mp-btn-primary ve-upload-btn" data-ve-upload="true">
        <IconLabel icon="Upload">{t('ve-photos-upload')}</IconLabel>
      </button>
      <p class="ve-hint">{t('ve-photos-hint')}</p>
      <Show
        when={ctrl.doc().assets.length > 0}
        fallback={
          <div class="ve-empty-photos">
            <Icon name="Image" size={28} />
            <p>{t('ve-photos-empty')}</p>
          </div>
        }
      >
        <div class="ve-photo-grid">
          <For each={ctrl.doc().assets}>
            {asset => (
              <button
                class="ve-photo"
                data-ve-photo={asset.id}
                aria-label={asset.fileName}
                onClick={() => ctrl.placePhoto(asset.id)}
              >
                <Show when={ctrl.assetUrls()[asset.id]} fallback={<Icon name="Image" size={20} />}>
                  {url => <img src={url()} alt={asset.fileName} class="ve-photo-img" />}
                </Show>
                <Show when={DesignDocument.usedAssetIds(ctrl.doc()).includes(asset.id)}>
                  <span class="ve-photo-used">
                    <Icon name="Check" size={12} />
                  </span>
                </Show>
                <span class="ve-photo-meta">{`${asset.pixelWidth}×${asset.pixelHeight}`}</span>
              </button>
            )}
          </For>
        </div>
      </Show>
      <PanelButton icon="Plus" label={t('ve-photos-add-slot')} onClick={() => ctrl.addPhotoSlot()} />
    </div>
  )
}

// ── Elements (shapes, clipart, calendar) ─────────────────────────────────────

const shapes: readonly { kind: ShapeKind; key: string; glyph: () => JSX.Element }[] = [
  {
    kind: 'Rectangle',
    key: 've-shape-rect',
    glyph: () => <rect x="4" y="8" width="32" height="24" rx="3" fill="currentColor" />,
  },
  {
    kind: 'Ellipse',
    key: 've-shape-ellipse',
    glyph: () => <ellipse cx="20" cy="20" rx="16" ry="13" fill="currentColor" />,
  },
  {
    kind: 'Triangle',
    key: 've-shape-triangle',
    glyph: () => <polygon points="20,5 36,34 4,34" fill="currentColor" />,
  },
  {
    kind: 'Line',
    key: 've-shape-line',
    glyph: () => <line x1="4" y1="20" x2="36" y2="20" stroke="currentColor" stroke-width="3" />,
  },
]

export function ElementsPanel(props: { ctrl: EditorController }): JSX.Element {
  const t = (key: string) => props.ctrl.i18n.t(key)
  return (
    <div class="ve-stack">
      <PanelSection title={t('ve-elements-shapes')}>
        <div class="ve-shape-grid">
          <For each={shapes}>
            {({ kind, key, glyph }) => (
              <button class="ve-shape-btn" aria-label={t(key)} onClick={() => props.ctrl.addShape(kind)}>
                <svg viewBox="0 0 40 40" width="30" height="30">
                  {glyph()}
                </svg>
                <span>{t(key)}</span>
              </button>
            )}
          </For>
        </div>
      </PanelSection>
      <PanelSection title={t('ve-elements-clipart')}>
        <div class="ve-clipart-grid">
          <For each={ClipartKind.options}>
            {kind => (
              <button class="ve-clipart-btn" aria-label={kind} onClick={() => props.ctrl.addClipart(kind)}>
                <svg viewBox="0 0 100 100" width="34" height="34">
                  <path
                    d={Clipart.path(kind)}
                    fill="currentColor"
                    fill-rule={Clipart.evenOdd(kind) ? 'evenodd' : 'nonzero'}
                  />
                </svg>
              </button>
            )}
          </For>
        </div>
      </PanelSection>
      <PanelSection title={t('ve-elements-calendar')}>
        <PanelButton
          icon="Calendar"
          iconSize={15}
          label={t('ve-elements-add-calendar')}
          onClick={() => props.ctrl.addCalendar()}
        />
      </PanelSection>
    </div>
  )
}
