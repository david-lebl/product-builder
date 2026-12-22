import {
  DesignPresets,
  type DesignProductKind,
  DesignSvg,
  type DesignTemplate,
  DesignTemplates,
} from '@mpb/design-core'
import { type Instant, LocalizedString } from '@mpb/shared'
import { Icon, type IconName, LanguageSwitch, run } from '@mpb/ui-kit'
import { Languages } from '@mpb/ui-shared'
import { For, type JSX, Show } from 'solid-js'
import type { EditorController } from '../editor-controller.ts'
import type { LocalDesign } from '../editor-models.ts'
import { activeClass, fmt, PageArt, ToolButton } from './editor-widgets.tsx'

const kinds: readonly (readonly [DesignProductKind, IconName])[] = [
  ['BusinessCard', 'CreditCard'],
  ['Flyer', 'FileText'],
  ['Poster', 'Image'],
  ['Postcard', 'Mail'],
  ['WallCalendar', 'Calendar'],
  ['DeskCalendar', 'Calendar'],
  ['PhotoBook', 'Book'],
  ['Sticker', 'Tag'],
  ['Custom', 'Sparkles'],
]

const MaxDesigns = 24
const noUrl = () => undefined

/** "My designs" + "Start a new design" (template gallery). */
export function HomeView(props: { ctrl: EditorController }): JSX.Element {
  const ctrl = props.ctrl
  const { i18n, launch, host } = ctrl
  const subtitle = () =>
    launch.title === undefined
      ? i18n.t('ve-home-subtitle')
      : i18n.t('ve-home-subtitle-product', { product: launch.title })
  return (
    <div class="ve-home">
      <header class="ve-home-head">
        <div class="ve-home-brand">
          <span class="ve-home-logo">
            <Icon name="Palette" size={20} />
          </span>
          <div>
            <h1 class="ve-home-title">{i18n.t('ve-home-title')}</h1>
            <p class="ve-hint">{subtitle()}</p>
          </div>
        </div>
        <Show
          when={host.onClose}
          fallback={
            <LanguageSwitch i18n={i18n} options={Languages.switchOptions} onSelect={lang => i18n.setLanguage(lang)} />
          }
        >
          {onClose => (
            <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={() => run(onClose())}>
              <Icon name="ArrowLeft" size={15} />
              <span>{i18n.t('ve-back-to-shop')}</span>
            </button>
          )}
        </Show>
      </header>
      <Show when={launch.format}>
        {format => (
          <div class="ve-callout ve-callout-brand">
            <Icon name="Ruler" size={16} />
            <span>
              {i18n.t('ve-home-format', {
                w: fmt(format().trimWidthMm),
                h: fmt(format().trimHeightMm),
                bleed: fmt(format().bleedMm),
              })}
            </span>
          </div>
        )}
      </Show>
      <MyDesigns ctrl={ctrl} />
      <NewDesign ctrl={ctrl} />
    </div>
  )
}

function MyDesigns(props: { ctrl: EditorController }): JSX.Element {
  const ctrl = props.ctrl
  const { i18n } = ctrl
  const kind = ctrl.launch.product?.kind
  const relevant = () => ctrl.designs().filter(d => !kind || d.project.document.product.kind === kind)
  return (
    <Show when={relevant().length > 0}>
      <section class="ve-home-section">
        <h2 class="ve-home-h2">{i18n.t(kind ? 've-home-continue' : 've-home-my-designs')}</h2>
        <p class="ve-hint">{i18n.t('ve-home-local-note')}</p>
        <div class="ve-card-grid">
          <For each={relevant().slice(0, MaxDesigns)}>{design => <DesignCard ctrl={ctrl} design={design} />}</For>
        </div>
      </section>
    </Show>
  )
}

function formatDate(i: Instant): string {
  const d = new Date(i)
  return `${d.getUTCDate()}. ${d.getUTCMonth() + 1}. ${d.getUTCFullYear()}`
}

function DesignCard(props: { ctrl: EditorController; design: LocalDesign }): JSX.Element {
  const project = () => props.design.project
  const doc = () => project().document
  const facts = () => {
    const lang = props.ctrl.language()
    const kind = LocalizedString.text(DesignPresets.kindLabel(doc().product.kind), lang)
    const pages = `${doc().pages.length} ${lang === 'Cs' ? 'str.' : 'pp.'}`
    return `${kind} · ${pages} · ${formatDate(project().updatedAt)}`
  }
  const art = () =>
    DesignSvg.renderPage(doc(), doc().pages[0]!, {
      assetUrl: noUrl,
      idPrefix: `hm-${project().id}`,
      clipToTrim: true,
    })
  return (
    <div class="ve-design-card">
      <button
        class="ve-design-open"
        aria-label={project().name}
        onClick={() => run(() => props.ctrl.openDesign(project().id))}
      >
        <PageArt svg={art()} class="ve-card-art" />
      </button>
      <div class="ve-design-meta">
        <div class="ve-stack-tight">
          <span class="ve-design-name">{project().name}</span>
          <span class="ve-hint">{facts()}</span>
        </div>
        <div class="ve-row ve-row-tight">
          <ToolButton icon="Copy" label="Duplicate" onClick={() => props.ctrl.duplicateDesign(project().id)} />
          <ToolButton icon="Trash" label="Delete" onClick={() => props.ctrl.deleteDesign(project().id)} />
        </div>
      </div>
    </div>
  )
}

function NewDesign(props: { ctrl: EditorController }): JSX.Element {
  const ctrl = props.ctrl
  const { i18n, launch } = ctrl
  const kind = () => ctrl.homeKind() ?? 'BusinessCard'
  const text = (s: LocalizedString) => LocalizedString.text(s, ctrl.language())
  const art = (template: DesignTemplate) => {
    const { format, pageCount, product } = launch
    const doc = DesignTemplates.instantiate(template, {
      language: ctrl.language(),
      year: 2027,
      format,
      pageCount,
      product,
    })
    return DesignSvg.renderPage(doc, doc.pages[0]!, {
      assetUrl: noUrl,
      idPrefix: `nt-${template.key}`,
      clipToTrim: true,
    })
  }
  return (
    <section class="ve-home-section">
      <h2 class="ve-home-h2">{i18n.t('ve-home-new')}</h2>
      <Show when={!launch.product}>
        <div class="ve-kind-row">
          <For each={kinds}>
            {([k, icon]) => (
              <button
                class={activeClass('ve-kind', k === kind())}
                aria-pressed={k === kind()}
                onClick={() => ctrl.homeKind.set(k)}
              >
                <Icon name={icon} size={18} />
                <span>{text(DesignPresets.kindLabel(k))}</span>
              </button>
            )}
          </For>
        </div>
      </Show>
      <div class="ve-card-grid">
        <For each={DesignTemplates.forKind(kind())}>
          {template => (
            <button class="ve-template-tile" onClick={() => run(() => ctrl.createFromTemplate(template.key, kind()))}>
              <PageArt svg={art(template)} class="ve-card-art" />
              <span class="ve-design-name">{text(template.name)}</span>
              <span class="ve-hint">{text(template.description)}</span>
            </button>
          )}
        </For>
        <button
          class="ve-template-tile ve-template-blank"
          onClick={() => run(() => ctrl.createFromTemplate(undefined, kind()))}
        >
          <div class="ve-blank-art">
            <Icon name="Plus" size={28} />
          </div>
          <span class="ve-design-name">{i18n.t('ve-home-blank')}</span>
          <span class="ve-hint">{i18n.t('ve-home-blank-hint')}</span>
        </button>
      </div>
    </section>
  )
}
