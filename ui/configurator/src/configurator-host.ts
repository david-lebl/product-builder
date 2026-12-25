import type { ArtworkSubmissionView } from '@mpb/artwork-core'
import type { ComponentKey } from '@mpb/shared'
import type { ProductBuilderQuoteResult } from '@mpb/storefront-api'
import type { BlobLinks } from '@mpb/ui-files'
import type { UploadZone } from '@mpb/ui-shared'
import type { DesignOnlineRequest } from './design-artwork.ts'
import type { DraftConfig } from './draft.ts'

/** What the page around the configurator does with the configured product. */
export type ConfiguratorHost =
  | {
      _tag: 'Storefront'
      /** Adds the configured product to the cart; returns whether it succeeded (drives the "Added ✓" feedback). */
      onAddToCart: (draft: DraftConfig, quote: ProductBuilderQuoteResult) => boolean | Promise<boolean>
      onQuickOrder: (draft: DraftConfig, quote: ProductBuilderQuoteResult) => unknown
      /** The drop zone of a component's draft artwork (uploads run in the host's background). */
      artworkUpload: (key: ComponentKey) => UploadZone
      /** Download links of uploaded artwork files. */
      blobLinks: BlobLinks
      onPreviewArtwork?: (artwork: ArtworkSubmissionView, title: string) => unknown
      onLinkCopied?: (url: string) => unknown
      onArtworkRemoved?: () => unknown
      /** Opens the Visual Editor (only hosts that bundle it provide this). */
      onDesignOnline?: (request: DesignOnlineRequest) => unknown
    }
  | {
      _tag: 'Calculator'
      orderEmail?: string | undefined
      onRequestEmailOrder: (draft: DraftConfig, quote: ProductBuilderQuoteResult) => unknown
    }
