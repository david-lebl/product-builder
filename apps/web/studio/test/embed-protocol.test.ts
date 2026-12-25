import { DesignFormat, DesignStatus, DesignTemplates } from '@mpb/design-core'
import { DesignId, GuestId, Instant, Shopper } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { EmbedProtocol } from '../src/embed-protocol.ts'

const parse = (search: string, hash = '') => EmbedProtocol.parse(search, hash, true)

describe('EmbedProtocol', () => {
  it('reads what the storefront passes for a configured product', () => {
    const p = parse(
      '?embed=1&v=1&lang=cs&theme=dark&category=cat-business-cards&component=main&title=Business%20Cards%20%C2%B7%20Main' +
        '&w=90&h=50&pages=2&customer=c-1&api=https%3A%2F%2Fapi.example',
    )
    expect(p).toMatchObject({ embedded: true, language: 'Cs', theme: 'dark', customerId: 'c-1' })
    expect(p.apiBaseUrl).toBe('https://api.example')
    const label = 'Business Cards · Main'
    expect(p.launch).toMatchObject({
      product: { kind: 'BusinessCard', categoryId: 'cat-business-cards', componentKey: 'main', label },
      format: DesignFormat.make(90, 50),
      title: label,
    })
    expect(p.launch.pageCount).toBeUndefined() // cards keep their template's pages
    expect(p.launch.designId).toBeUndefined()
  })

  it('takes the page count of bound products', () => {
    expect(parse('?category=cat-booklets&pages=24').launch).toMatchObject({
      product: { kind: 'PhotoBook' },
      pageCount: 24,
    })
    for (const bad of ['0', '-2', 'x', '2.5']) {
      expect(parse(`?category=cat-booklets&pages=${bad}`).launch.pageCount).toBeUndefined()
    }
  })

  it('overrides the cut of the preset, with and without a trim size', () => {
    const cutOf = (query: string) => parse(`?category=cat-stickers${query}`).launch.format
    expect(cutOf('&cut=Kiss-Cut')).toMatchObject({
      trimWidthMm: 80,
      cut: { kind: 'KissCut', shape: { _tag: 'Ellipse' } },
    })
    expect(cutOf('&cut=die-cut&w=50&h=40')).toMatchObject({
      trimWidthMm: 50,
      trimHeightMm: 40,
      cut: { kind: 'ThruCut' },
    })
    expect(cutOf('&w=50')).toBeUndefined()
  })

  it('launches from the hash, with ?design= taking precedence', () => {
    expect(parse('', '#design/d-1').launch.designId).toBe('d-1')
    expect(parse('?design=d-2', '#design/d-1').launch.designId).toBe('d-2')
    expect(parse('', '#new/wallcalendar').launch.product).toEqual({ kind: 'WallCalendar' })
    expect(parse('', '#new/unknown').launch.product).toBeUndefined()
    expect(parse('', '').launch).toEqual({})
  })

  it('is embedded only inside a frame, and ignores unknown values', () => {
    expect(EmbedProtocol.parse('?embed=1', '', false).embedded).toBe(false)
    expect(parse('?lang=de&theme=pink&w=%E0%A4%A')).toMatchObject({
      embedded: false,
      language: undefined,
      theme: undefined,
    })
  })

  it('reports the confirmed design as plain data', () => {
    const template = DesignTemplates.find('bc-classic')!
    const at = Instant.unsafe('2026-12-08T10:00:00Z')
    const project = {
      id: DesignId.unsafe('d-1'),
      name: 'Cards',
      owner: Shopper.Guest(GuestId.unsafe('g-1')),
      document: DesignTemplates.instantiate(template, { language: 'En', year: 2027 }),
      revision: 1,
      status: DesignStatus.Draft,
      createdAt: at,
      updatedAt: at,
    }
    const message = EmbedProtocol.completed({ project, proofSvg: '<svg/>', proofDataUrl: 'data:x', issues: [] })
    expect(message).toEqual({
      type: 'mpbuilder.editor.complete',
      v: 1,
      design: {
        id: 'd-1',
        name: 'Cards',
        proofDataUrl: 'data:x',
        minimumDpi: null,
        bleedMm: 3,
        pageCount: project.document.pages.length,
        trimWidthMm: 85,
        trimHeightMm: 55,
        issues: 0,
      },
    })
  })
})
