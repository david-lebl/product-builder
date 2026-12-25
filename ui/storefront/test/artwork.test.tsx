import { ArtworkStoragePolicy, type ArtworkSubmissionView } from '@mpb/artwork-core'
import { DesignTemplates } from '@mpb/design-core'
import {
  ArtworkId,
  BlobKey,
  ByteSize,
  ComponentKey,
  DesignId,
  Dimension2D,
  type FileFormat,
  GuestId,
  Instant,
  NonEmptyString,
  NonNegativeMm,
  Result,
  Sha256Digest,
} from '@mpb/shared'
import { createShowcaseRuntime } from '@mpb/showcase'
import { DesignArtwork } from '@mpb/ui-configurator'
import { type BlobLinks, BrowserPickedFile, FileSlicer, UploadTransport } from '@mpb/ui-files'
import {
  demoDraftRgbFile,
  demoPrintReadyFile,
  imageSrcFor,
  PreviewModal,
  PreviewModalHandle,
  type UploadState,
} from '@mpb/ui-shared'
import { mount, renderHtml } from '@mpb/ui-testkit'
import { describe, expect, it } from 'vitest'
import { AppRoute, StorefrontApp, type StorefrontState } from '../src/index.ts'
import {
  eventually,
  expectTranslated,
  flyersId,
  gate,
  Main,
  signInJan,
  storefront,
  uploadDraft,
  uploadState,
} from './support.ts'

const initialRoute = AppRoute.Builder(flyersId)

const bytesOf = (file: BrowserPickedFile): Uint8Array<ArrayBuffer> => {
  if (file.source._tag !== 'InMemory') throw new Error('not an in-memory file')
  return file.source.bytes
}

/** Parts of 4 KB (the policy's minimum: one sniff window), so files padded by 6000 bytes are sent in several. */
const smallParts = () =>
  createShowcaseRuntime({ storagePolicy: { ...ArtworkStoragePolicy.default, uploadPartSize: ByteSize.unsafe(4096) } })

const sentOf = (state: UploadState): number => (state._tag === 'Uploading' ? state.progress.sent : 0)

describe('artwork uploads', () => {
  it('names the reason of a rejected upload, and a good file replaces it (EN & CS)', async () => {
    const { state } = await storefront({ initialRoute })
    const page = mount(() => <StorefrontApp state={state} />)
    const html = BrowserPickedFile.inMemory(
      'flyer.html',
      new TextEncoder().encode('<!DOCTYPE html><html><script>alert(1)</script></html>'),
      'text/html',
    )
    expect(await uploadDraft(state, html)).toBeUndefined()
    const failed = uploadState(state)
    if (failed._tag !== 'Failed' || failed.issue._tag !== 'UnsupportedFormat') throw new Error(JSON.stringify(failed))
    expect(failed.issue.allowed).toContain('pdf')
    expect(page.get('.mp-artwork-upload-error').textContent).toContain('This file type is not accepted')
    expect(page.get('.mp-artwork-upload-error').textContent).toContain('PDF')
    const en = page.html
    state.setLanguage('Cs')
    expect(page.text).toContain('Tento typ souboru nepřijímáme')
    expectTranslated(en, page.html)

    expect(await uploadDraft(state, demoPrintReadyFile(Main, Dimension2D.A5))).toBeDefined()
    expect(uploadState(state)._tag).toBe('Done')
    expect(page.find('.mp-artwork-upload-error')).toBeUndefined()
  })

  it('run in the background: Uploading → Verifying → Done, and cancel claims nothing', async () => {
    const { storefront: client } = await smallParts()
    const svg = new TextDecoder().decode(bytesOf(demoDraftRgbFile(Main, Dimension2D.A5)))
    const big = BrowserPickedFile.inMemory(
      'big-web-draft.svg',
      new TextEncoder().encode(svg.replace('</svg>', `<!--${'x'.repeat(6000)}--></svg>`)),
      'image/svg+xml',
    )
    // When `held`, reading any part after the first waits: the upload hangs mid-way, as on a slow network.
    const slow = gate()
    let held = false
    const slicer: FileSlicer = {
      slice: async (source, offset, length) => {
        if (held && offset > 0) await slow.opened
        return FileSlicer.inMemory.slice(source, offset, length)
      },
    }
    const inner = UploadTransport.ofStorefront(client, slicer)
    const seen: UploadState[] = []
    let shop: StorefrontState | undefined
    const recording: UploadTransport = {
      upload: (token, purpose, file, onProgress, signal) =>
        inner.upload(
          token,
          purpose,
          file,
          progress => {
            onProgress(progress)
            if (shop) seen.push(uploadState(shop))
          },
          signal,
        ),
    }
    const { state } = await storefront({ client, uploads: recording, initialRoute })
    shop = state
    const page = mount(() => <StorefrontApp state={state} />)

    expect(await uploadDraft(state, big)).toBeDefined()
    const sent = seen.filter(s => s._tag === 'Uploading').map(sentOf)
    expect(sent).not.toEqual([])
    expect(sent).toEqual(sent.toSorted((a, b) => a - b))
    expect(seen.at(-1)?._tag).toBe('Verifying')

    await state.configurator.removeDraftArtwork(Main)
    held = true
    state.draftArtworkZone(Main).pick(big)
    await eventually(() => expect(sentOf(uploadState(state))).toBe(4096))
    expect(page.find('.mp-upload-cancel')).toBeDefined()
    expectTranslated(page.html)
    page.get('.mp-upload-cancel').click()
    await state.settled()
    expect(uploadState(state)._tag).toBe('Idle')
    expect(state.configurator.draft().artworks).toEqual({})
    slow.open()
  })

  it('each drop zone uploads on its own; picking again in the same zone replaces its upload', async () => {
    const { storefront: client } = await smallParts()
    const padded = (key: ComponentKey, name: string) => {
      const pdf = bytesOf(demoPrintReadyFile(key, Dimension2D.A5))
      return BrowserPickedFile.inMemory(
        name,
        new Uint8Array([...pdf, ...new Uint8Array(6000).fill(0x20)]),
        'application/pdf',
      )
    }
    const cover = padded(ComponentKey.Cover, 'cover.pdf')
    const slow = gate()
    const slicer: FileSlicer = {
      slice: async (source, offset, length) => {
        if (source === cover.source && offset > 0) await slow.opened
        return FileSlicer.inMemory.slice(source, offset, length)
      },
    }
    const uploads = UploadTransport.ofStorefront(client, slicer)
    const { state } = await storefront({ client, uploads, initialRoute })
    const coverZone = state.draftArtworkZone(ComponentKey.Cover)
    const bodyZone = state.draftArtworkZone(ComponentKey.Body)
    coverZone.pick(cover)
    await eventually(() => expect(sentOf(coverZone.state())).toBeGreaterThan(0))
    bodyZone.pick(padded(ComponentKey.Body, 'body.pdf'))
    await eventually(() => expect(bodyZone.state()._tag).toBe('Done'))
    expect(coverZone.state()._tag).toBe('Uploading')

    coverZone.pick(padded(ComponentKey.Cover, 'cover-v2.pdf'))
    await state.settled()
    expect(coverZone.state()._tag).toBe('Done')
    expect(coverZone.file()?.fileName).toBe('cover-v2.pdf')
    const { artworks } = state.configurator.draft()
    expect(artworks[ComponentKey.Body]?.latestRevision.file.fileName).toBe('body.pdf')
    expect(artworks[ComponentKey.Cover]?.latestRevision.file.fileName).toBe('cover-v2.pdf')
    slow.open()
  })

  it('a Design Studio proof is decoded once and uploaded through the same pipe as a dropped file', async () => {
    const { state, client } = await storefront({ initialRoute })
    const svg = '<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><rect width="10" height="10"/></svg>'
    const proofSvg = DesignArtwork.decodeProof(`data:image/svg+xml;base64,${btoa(svg)}`)!
    expect(new TextDecoder().decode(proofSvg)).toBe(svg)
    expect(DesignArtwork.decodeProof('not a data url')).toBeUndefined()

    const designId = DesignId.unsafe('dsg-1')
    const document = DesignTemplates.blank({ language: 'En', year: 2027 }, 'Flyer')
    Result.orThrow(await client.createDesign(state.sessionToken(), designId, 'My <flyer>', document))
    state.attachDesignArtwork(Main, {
      designId,
      name: 'My <flyer>',
      proofSvg,
      minimumDpi: 300,
      bleedMm: 3,
      pageCount: 1,
      trimSize: Dimension2D.A5,
      syncedToServer: true,
    })
    await state.settled()
    const { designs, artworks } = state.configurator.draft()
    expect(designs[Main]).toBe(designId)
    expect(artworks[Main]?.source).toMatchObject({ _tag: 'DesignStudio', designId })
    expect(artworks[Main]?.latestRevision.file).toMatchObject({
      fileName: 'My flyer.design.svg',
      original: { format: 'svg' },
    })
  })
})

describe('artwork preview', () => {
  const view = (fileName: string, format: FileFormat): ArtworkSubmissionView => {
    const latestRevision = {
      revisionNumber: 1,
      file: {
        fileName: NonEmptyString.unsafe(fileName),
        original: {
          key: BlobKey.unsafe(`artwork/art-1/r1-${fileName}`),
          format,
          size: ByteSize.unsafe(1024),
          sha256: Sha256Digest.unsafe('0'.repeat(64)),
        },
      },
      extractedSpecs: {
        resolutionDpi: 300,
        trimSize: Dimension2D.A5,
        bleed: NonNegativeMm.unsafe(3),
        colorSpace: 'CMYK' as const,
        pageCount: 1,
        fontsEmbedded: true,
        hasUnflattenedTransparency: false,
      },
      uploadedAt: Instant.fromMillis(0),
    }
    return {
      id: ArtworkId.unsafe('art-1'),
      owner: { _tag: 'Draft', shopper: { _tag: 'Guest', guestId: GuestId.unsafe('g-1') } },
      componentKey: Main,
      versionIndex: 1,
      status: { _tag: 'Uploaded' },
      latestRevision,
      revisionCount: 1,
      revisions: [latestRevision],
      createdAt: Instant.fromMillis(0),
      source: { _tag: 'CustomerUpload' },
    }
  }
  const preview = (links: BlobLinks, fileName: string, format: FileFormat) => {
    const handle = new PreviewModalHandle(links)
    handle.open(view(fileName, format))
    return renderHtml(() => <PreviewModal handle={handle} lang="En" onCopiedLink={() => {}} />)
  }
  const proof = 'data:image/svg+xml'
  const linked: BlobLinks = { url: key => `/api/v1/blobs/${key}` }

  it('shows linked images, frames linked PDFs and falls back to the proof SVG', () => {
    const image = preview(linked, 'photo.png', 'png')
    expect(image).toContain('/api/v1/blobs/artwork/art-1/r1-photo.png')
    expect(image).not.toContain(proof)
    const pdf = preview(linked, 'flyer.pdf', 'pdf')
    expect(pdf).toContain('<iframe')
    expect(pdf).toContain('/api/v1/blobs/artwork/art-1/r1-flyer.pdf')
    expect(pdf).not.toContain(proof)
    // Browsers cannot show TIFF: the proof placeholder, but still downloadable.
    const tiff = preview(linked, 'scan.tif', 'tiff')
    expect(tiff).toContain(proof)
    expect(tiff).toContain('data-mp-download-url')
    // Without links: the placeholder, nothing to download or copy.
    const offline = preview({ url: () => undefined }, 'photo.png', 'png')
    expect(offline).toContain(proof)
    expect(offline).not.toContain('data-mp-download-url')
    expect(offline).not.toContain('data-mp-copy-url')
  })

  it('only shows same-origin images', () => {
    expect(imageSrcFor('/api/v1/blobs/a.png')).toBe('/api/v1/blobs/a.png')
    expect(imageSrcFor('//evil.example/a.png')).toBeUndefined()
  })
})

describe('artwork management', () => {
  it('drop zone, preview, cart badge and the account upload actions (EN & CS)', async () => {
    const { state } = await storefront({ initialRoute })
    const page = mount(() => <StorefrontApp state={state} />)
    expect(page.find('.mp-dropzone')).toBeDefined()
    expect(page.find('[data-mp-dropzone]')).toBeDefined()
    const file = demoPrintReadyFile(Main, Dimension2D.A5)
    const artwork = await uploadDraft(state, file)
    expect(page.text).toContain(file.fileName)
    for (const part of ['.mp-art-thumb', '[data-mp-download-url]', '[data-mp-copy-url]'])
      expect(page.find(part)).toBeDefined()
    expectTranslated(page.html)

    state.artworkPreview.open(artwork!, undefined, 'Flyers · Main')
    expect(page.find('.mp-art-preview-frame')).toBeDefined()
    expect(page.get('.mp-art-preview-modal').textContent).toContain('Flyers · Main')
    state.artworkPreview.close()

    await state.addDraftToCart(state.configurator.draft())
    state.cartDrawerOpen.set(true)
    expect(page.get('.mp-drawer').textContent).toContain('1 artwork attached')
    state.cartDrawerOpen.set(false)

    await signInJan(state)
    await state.openAccount()
    await state.settled()
    for (const part of ['.mp-art-thumb', '[data-mp-download-url]', '[data-mp-copy-url]'])
      expect(page.find(`main ${part}`)).toBeDefined()
    expectTranslated(page.html)
    state.setLanguage('Cs')
    await state.settled()
    expectTranslated(page.html)
  })
})
