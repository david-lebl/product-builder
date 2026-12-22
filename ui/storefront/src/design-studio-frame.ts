import { DesignId, Language } from '@mpb/shared'
import { DesignArtwork, type DesignOnlineRequest } from '@mpb/ui-configurator'
import { type AppI18n, run } from '@mpb/ui-kit'
import type { StorefrontState } from './storefront-state.ts'

/** Relative path of the Design Studio page (`apps/web/studio`), deployed next to the storefront. */
export const DesignStudioHref = 'editor/index.html'

/** The confirmed design as the studio posts it. */
type CompletedDesign = {
  id: string
  name: string
  proofDataUrl: string
  minimumDpi?: number | null
  bleedMm: number
  pageCount: number
}
type EditorMessage = { type: 'mpbuilder.editor.close' } | { type: 'mpbuilder.editor.complete'; design: CompletedDesign }

const cutOf = (request: DesignOnlineRequest): string | undefined => {
  const uses = (word: string) => request.finishIds.some(id => id.toLowerCase().includes(word))
  if (uses('kiss')) return 'kiss-cut'
  return uses('die') || uses('contour') ? 'die-cut' : undefined
}

function studioUrl(state: StorefrontState, request: DesignOnlineRequest, language: Language, api?: string): string {
  const params: Record<string, string | number | undefined> = {
    embed: 1,
    v: 1,
    lang: Language.code(language),
    theme: document.documentElement.getAttribute('data-theme') ?? 'system',
    category: request.categoryId,
    component: request.componentKey,
    title: `${request.categoryName} · ${request.componentLabel}`,
    w: request.trimSize.width.toString(),
    h: request.trimSize.height.toString(),
    pages: request.pageCount,
    design: request.designId,
    cut: cutOf(request),
    customer: state.session.peek().customer?.id,
    api,
  }
  const query = Object.entries(params).flatMap(([key, value]) =>
    value === undefined ? [] : `${key}=${encodeURIComponent(value)}`,
  )
  return `${DesignStudioHref}?${query.join('&')}`
}

function toArtwork(design: CompletedDesign, request: DesignOnlineRequest, synced: boolean): DesignArtwork | undefined {
  // The proof arrives as a base64 `data:` URL: decoded to bytes once, here, then uploaded like a dropped file.
  const proofSvg = DesignArtwork.decodeProof(String(design.proofDataUrl))
  return (
    proofSvg && {
      designId: DesignId.unsafe(String(design.id)),
      name: String(design.name),
      proofSvg,
      minimumDpi: design.minimumDpi == null ? undefined : Math.trunc(design.minimumDpi),
      bleedMm: design.bleedMm,
      pageCount: design.pageCount,
      trimSize: request.trimSize,
      syncedToServer: synced,
    }
  )
}

/** "Design online": opens the Design Studio page (`editor/`, a separate bundle) in a full-screen iframe and attaches the
 * confirmed design as the component's artwork. The storefront bundle only carries this glue; the protocol is the
 * studio's `EmbedProtocol`.
 *
 * `apiBaseUrl` is passed to the studio as `?api=…` so designs sync to the server; absent keeps them in the browser.
 */
export const openDesignStudio =
  (state: StorefrontState, i18n: AppI18n<Language>, apiBaseUrl: string | undefined) =>
  (request: DesignOnlineRequest): void => {
    const frame = document.createElement('iframe')
    frame.src = studioUrl(state, request, i18n.language.peek(), apiBaseUrl)
    frame.title = 'Design Studio'
    frame.setAttribute('allow', 'clipboard-write')
    frame.style.cssText = 'position:fixed;inset:0;width:100vw;height:100vh;border:0;z-index:200;background:#F6F7FB'
    document.body.appendChild(frame)
    document.body.style.overflow = 'hidden'

    const close = () => {
      window.removeEventListener('message', onMessage)
      frame.remove()
      document.body.style.overflow = ''
    }
    const onMessage = (event: MessageEvent<EditorMessage | undefined>) => {
      if (event.origin !== window.location.origin || event.source !== frame.contentWindow) return
      const message = event.data
      if (message?.type === 'mpbuilder.editor.close') close()
      if (message?.type !== 'mpbuilder.editor.complete') return
      const design = toArtwork(message.design, request, apiBaseUrl !== undefined)
      close()
      run(() =>
        design
          ? state.attachDesignArtwork(request.componentKey, design)
          : state.showToast(i18n.now('cfg-design-attach-failed')),
      )
    }
    window.addEventListener('message', onMessage)
  }
