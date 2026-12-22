import { SessionToken } from '@mpb/identity-core'
import { Result } from '@mpb/shared'
import { FileSlicer } from '@mpb/ui-files'
import { ApiBase, HttpClients } from '@mpb/ui-http-client'
import { KitTheme } from '@mpb/ui-kit'
import { BrowserGlue, SharedTheme } from '@mpb/ui-shared'
import {
  BrowserEditor,
  EditorApp,
  EditorBridge,
  EditorController,
  type EditorHost,
  editorI18n,
  IndexedDbStores,
} from '@mpb/ui-studio'
import { apiBaseUrl, connectBackend, type SavedSession } from './backend.ts'
import { EmbedProtocol } from './embed-protocol.ts'

/** The storefront page keeps its session under the same key. */
const SessionStorageKey = 'mpbuilder.session'

// Storage may be blocked (private mode): the session then lasts for the visit.
const savedSession: SavedSession = {
  get() {
    try {
      return Result.toOption(SessionToken.of(localStorage.getItem(SessionStorageKey) ?? ''))
    } catch {
      return undefined
    }
  },
  set(token) {
    try {
      localStorage.setItem(SessionStorageKey, token)
    } catch {}
  },
}

/** Whether the page is framed by a page of its own origin (reading a foreign parent's location throws). */
function framedBySameOrigin(): boolean {
  try {
    return window.parent !== window && window.parent.location.origin === window.location.origin
  } catch {
    return false
  }
}

const connect = (baseUrl: string) =>
  connectBackend({
    client: HttpClients.storefront(baseUrl),
    uploads: HttpClients.storefrontUploads(baseUrl, FileSlicer.inMemory),
    session: savedSession,
    deviceId: BrowserEditor.deviceId(),
    localPhoto: IndexedDbStores.getAssetBlob,
  })

/** Standalone Design Studio page (`/editor/`): "My designs" + the editor.
 *
 * Connected to the API (`window.__API_BASE_URL__` or `?api=…`), designs sync under the shared storefront shopper session,
 * used photos upload in the background to private content-addressed storage, and designs made on another device load their
 * photos through authenticated downloads. Otherwise (static demo) everything stays in the browser's IndexedDB.
 */
void BrowserGlue.guardBoot(async () => {
  const embed = EmbedProtocol.parse(location.search, location.hash, window.parent !== window)
  // The host's theme applies to this visit only, so it is not persisted.
  document.documentElement.setAttribute('data-theme', embed.theme ?? BrowserGlue.detectThemeMode())
  BrowserGlue.injectCss(KitTheme.documentCss + SharedTheme.documentCss)
  BrowserEditor.installStyles()
  BrowserEditor.install()
  BrowserGlue.injectCss([KitTheme.bodyCss, KitTheme.css, SharedTheme.css].join('\n'))

  const api = apiBaseUrl(embed.apiBaseUrl, ApiBase.configured(), location.href, framedBySameOrigin())
  const backend = api === undefined ? undefined : await connect(api)
  const host: EditorHost = {
    deviceId: BrowserEditor.deviceId(),
    store: IndexedDbStores.designStore(),
    assets: backend ? IndexedDbStores.assetResolverWithRemote(backend.fetchPhoto) : IndexedDbStores.assetResolver,
    contourExtractor: BrowserEditor.contourExtractor,
    previewRasterizer: BrowserEditor.previewRasterizer,
    sync: backend?.sync,
    assetUploader: backend?.uploader,
    onClose: embed.embedded ? () => EmbedProtocol.post(EmbedProtocol.closed) : undefined,
    onComplete: embed.embedded ? result => EmbedProtocol.post(EmbedProtocol.completed(result)) : undefined,
    completeLabelKey: 've-complete-cart',
    customerId: embed.customerId,
    shopper: backend?.shopper,
  }
  const i18n = editorI18n(embed.language ?? BrowserGlue.detectInitialLanguage())
  const ctrl = await EditorController.init(i18n, host, embed.launch)
  EditorBridge.attach(ctrl)
  BrowserGlue.mount('#app-root', () => <EditorApp ctrl={ctrl} embedded />)
})
