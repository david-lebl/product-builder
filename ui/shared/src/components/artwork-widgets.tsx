import type { ArtworkRevision } from '@mpb/artwork-core'
import type { Language } from '@mpb/shared'
import type { BlobLinks } from '@mpb/ui-files'
import { type Action, Icon, Palette, run } from '@mpb/ui-kit'
import { type JSX, Show } from 'solid-js'
import { previewImage } from './artwork-files.ts'

/** Square thumbnail of a revision: the linked image, or the proof placeholder. */
export function ArtworkThumbnail(props: {
  revision: ArtworkRevision
  links: BlobLinks
  sizePx?: number
  onClick?: Action | undefined
}): JSX.Element {
  const size = () => `${props.sizePx ?? 56}px`
  return (
    <div
      class="mp-art-thumb"
      style={{
        width: size(),
        height: size(),
        'min-width': size(),
        'border-radius': '8px',
        overflow: 'hidden',
        border: `1px solid ${Palette.edge}`,
        'background-color': Palette.surface,
        'flex-shrink': '0',
        cursor: props.onClick ? 'pointer' : undefined,
      }}
      onClick={() => props.onClick && run(props.onClick)}
    >
      <img
        src={previewImage(props.revision, props.links)}
        alt={props.revision.file.fileName}
        style={{ width: '100%', height: '100%', display: 'block' }}
      />
    </div>
  )
}

/** Download button (handled by the delegated browser listener); hidden when the original cannot be linked. */
export function DownloadButton(props: {
  revision: ArtworkRevision
  links: BlobLinks
  lang: Language
  /** Small button (default). */
  compact?: boolean
}): JSX.Element {
  return (
    <Show when={props.links.url(props.revision.file.original.key)}>
      {url => (
        <button
          class={props.compact === false ? 'mp-btn mp-btn-secondary' : 'mp-btn mp-btn-secondary mp-btn-sm'}
          data-mp-download-url={url()}
          data-mp-download-name={props.revision.file.fileName}
        >
          <Icon name="Download" size={15} />
          <span>{props.lang === 'Cs' ? 'Stáhnout' : 'Download'}</span>
        </button>
      )}
    </Show>
  )
}

/** Copy-link button (the browser listener writes the URL to the clipboard); hidden without a link. */
export function CopyLinkButton(props: {
  revision: ArtworkRevision
  links: BlobLinks
  lang: Language
  onCopied: (url: string) => unknown
  /** Small button (default). */
  compact?: boolean
}): JSX.Element {
  return (
    <Show when={props.links.url(props.revision.file.original.key)}>
      {url => (
        <button
          class={props.compact === false ? 'mp-btn mp-btn-ghost' : 'mp-btn mp-btn-ghost mp-btn-sm'}
          data-mp-copy-url={url()}
          onClick={() => run(() => props.onCopied(url()))}
        >
          <Icon name="Link" size={15} />
          <span>{props.lang === 'Cs' ? 'Kopírovat odkaz' : 'Copy Link'}</span>
        </button>
      )}
    </Show>
  )
}
