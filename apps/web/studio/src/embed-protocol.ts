import { type CutKind, CutSpec, type DesignFormat, DesignPresets, DesignProductKind } from '@mpb/design-core'
import { CategoryId, ComponentKey, CustomerId, DesignId, Language, Result } from '@mpb/shared'
import type { ThemeMode } from '@mpb/ui-kit'
import type { EditorLaunch, EditorResult } from '@mpb/ui-studio'

export type EmbedParams = {
  embedded: boolean
  language?: Language | undefined
  theme?: ThemeMode | undefined
  launch: EditorLaunch
  customerId?: CustomerId | undefined
  apiBaseUrl?: string | undefined
}

/** Message to the host page (`minimumDpi` is `null` for a design without photos). */
export type EmbedMessage =
  | { type: 'mpbuilder.editor.close'; v: 1 }
  | {
      type: 'mpbuilder.editor.complete'
      v: 1
      design: {
        id: string
        name: string
        proofDataUrl: string
        minimumDpi: number | null
        bleedMm: number
        pageCount: number
        trimWidthMm: number
        trimHeightMm: number
        issues: number
      }
    }

const cutKinds: Record<string, CutKind> = {
  kiss: 'KissCut',
  'kiss-cut': 'KissCut',
  kisscut: 'KissCut',
  thru: 'ThruCut',
  die: 'ThruCut',
  'die-cut': 'ThruCut',
  'contour-cut': 'ThruCut',
}

/** `#design/<id>` reopens a design, `#new/<kind>` starts one. */
function launchFromHash(hash: string): EditorLaunch {
  const [action, value] = hash.replace(/^#/, '').split('/').filter(Boolean)
  if (value === undefined) return {}
  if (action === 'design') return { designId: DesignId.unsafe(value) }
  const kind = action === 'new' && DesignProductKind.options.find(k => k.toLowerCase() === value.toLowerCase())
  return kind ? { product: { kind } } : {}
}

function parse(search: string, hash: string, framed: boolean): EmbedParams {
  const params = new URLSearchParams(search)
  const text = (name: string) => params.get(name)?.trim() || undefined
  const positive = (name: string) => {
    const n = Number(text(name))
    return Number.isFinite(n) && n > 0 ? n : undefined
  }

  const design = text('design')
  const designId = design === undefined ? undefined : DesignId.unsafe(design)

  const launch = (): EditorLaunch => {
    const category = text('category')
    if (category === undefined) {
      const fromHash = launchFromHash(hash)
      return { ...fromHash, designId: designId ?? fromHash.designId }
    }
    const count = positive('pages')
    const pages = Number.isInteger(count) ? count : undefined
    const kind = DesignPresets.kindForCategory(category, pages)
    const base = DesignPresets.format(kind)
    const cutKind = cutKinds[text('cut')?.toLowerCase() ?? '']
    const cut = cutKind ? { ...(base.cut ?? CutSpec.make()), kind: cutKind } : base.cut
    const trimWidthMm = positive('w')
    const trimHeightMm = positive('h')
    const format: DesignFormat | undefined =
      trimWidthMm !== undefined && trimHeightMm !== undefined
        ? { ...base, trimWidthMm, trimHeightMm, cut }
        : cutKind && { ...base, cut }
    const component = text('component')
    const title = text('title')
    return {
      product: {
        kind,
        categoryId: CategoryId.unsafe(category),
        componentKey: component === undefined ? undefined : ComponentKey.unsafe(component),
        label: title,
      },
      format,
      // Calendars and cards keep the page structure of their template; bound products follow the configuration.
      pageCount: kind === 'PhotoBook' || kind === 'Custom' ? pages : undefined,
      designId,
      title,
    }
  }

  const theme = text('theme')
  const customer = text('customer')
  return {
    embedded: params.get('embed') === '1' && framed,
    language: Result.toOption(Language.fromCode(params.get('lang') ?? '')),
    theme: theme === 'light' || theme === 'dark' || theme === 'system' ? theme : undefined,
    launch: launch(),
    customerId: customer === undefined ? undefined : CustomerId.unsafe(customer),
    apiBaseUrl: text('api'),
  }
}

const completed = ({ project, proofDataUrl, minimumDpi, issues }: EditorResult): EmbedMessage => {
  const { format, pages } = project.document
  return {
    type: 'mpbuilder.editor.complete',
    v: 1,
    design: {
      id: project.id,
      name: project.name,
      proofDataUrl,
      minimumDpi: minimumDpi ?? null,
      bleedMm: format.bleedMm,
      pageCount: pages.length,
      trimWidthMm: format.trimWidthMm,
      trimHeightMm: format.trimHeightMm,
      issues: issues.length,
    },
  }
}

/** Contract between a host page (the storefront) and the Design Studio opened in an `<iframe>`.
 *
 * **Host → editor**: query parameters of `editor/index.html` (version `v=1`):
 *
 * | param       | meaning                                                         |
 * |-------------|-----------------------------------------------------------------|
 * | `embed=1`   | embedded mode: "Back to shop" closes, "Use this design" returns |
 * | `lang`      | `en` / `cs`                                                     |
 * | `theme`     | `system` / `light` / `dark`                                     |
 * | `category`  | storefront `CategoryId` (→ product kind, e.g. calendars)        |
 * | `component` | `ComponentKey` of the printable part                            |
 * | `title`     | human label ("Business Cards · Main")                           |
 * | `w`, `h`    | trim size in mm                                                 |
 * | `pages`     | configured page count (bound products)                          |
 * | `cut`       | `kiss-cut` / `die-cut` (stickers)                               |
 * | `design`    | existing `DesignId` to reopen ("Edit design")                   |
 * | `customer`  | signed-in `CustomerId` (designs owned by the account)           |
 * | `api`       | API base URL for syncing; absent keeps designs in the browser   |
 *
 * **Editor → host**: an [[EmbedMessage]] by `window.parent.postMessage`, same origin only. It carries the design's id and
 * a proof; the server-side PDF pipeline reads the full design by id.
 */
export const EmbedProtocol = {
  parse,
  closed: { type: 'mpbuilder.editor.close', v: 1 } satisfies EmbedMessage,
  completed,
  post: (message: EmbedMessage): void => window.parent.postMessage(message, window.location.origin),
}
