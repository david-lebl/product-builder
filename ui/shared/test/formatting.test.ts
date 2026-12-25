import { FinishSnapshot, ProductSpecSnapshot } from '@mpb/ordering-core'
import { ByteSize, dec, Instant, Money, PaperWeight } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import {
  formatFileSize,
  formatInstant,
  formatMaterialWeight,
  formatMoney,
  formatQuantity,
  formatWeight,
  LineSpecFormat,
} from '../src/index.ts'

describe('formatting', () => {
  it('formats money per language and currency', () => {
    const amount = Money.unsafe('1234567.895')
    expect(formatMoney(amount, 'CZK', 'En')).toBe('1,234,567.90 CZK')
    expect(formatMoney(amount, 'CZK', 'Cs')).toBe('1\u00A0234\u00A0567,90 Kč')
    expect(formatMoney(Money.unsafe('-5'), 'EUR', 'En')).toBe('−5.00 €')
    expect(formatMoney(Money.unsafe('-0.001'), 'USD', 'En')).toBe('$0.00')
  })

  it('formats quantities, weights, sizes and times', () => {
    expect(formatQuantity(2500, 'En')).toBe('2,500')
    expect(formatQuantity(100, 'Cs')).toBe('100')
    expect(formatWeight(dec('999.4'))).toBe('999 g')
    expect(formatWeight(dec(1250))).toBe('1.25 kg')
    expect(formatMaterialWeight({ _tag: 'Grammage', weight: PaperWeight.unsafe(300) })).toBe('300 g/m²')
    expect(formatFileSize(ByteSize.bytes(512))).toMatch(/^\d/)
    expect(formatInstant(Instant.unsafe('2026-01-31T09:05:00Z'))).toBe('2026-01-31 09:05 UTC')
  })
})

describe('LineSpecFormat', () => {
  const specs = ProductSpecSnapshot.parse({
    dimensions: { _tag: 'Folded2D', finishedSize: { width: '148', height: '210' }, foldType: 'Half' },
    quantity: 100,
    versionCount: 1,
    orientation: 'Landscape',
    bleed: '3',
    binding: { method: 'SaddleStitch', totalPages: 16, selfCover: true },
    deliveryFormat: { _tag: 'CutSingles' },
  })

  it('lists the spec rows in both languages', () => {
    const labels = (lang: 'En' | 'Cs') => LineSpecFormat.specRows(specs, lang).map(([label]) => label)
    expect(labels('En')).toEqual(['Format', 'Orientation', 'Bleed', 'Binding', 'Delivery'])
    expect(labels('Cs')).toEqual(['Formát', 'Orientace', 'Spadávka', 'Vazba', 'Dodání'])
    const { orientation: _o, binding: _b, ...flat } = specs
    expect(LineSpecFormat.specRows(flat, 'En').map(([label]) => label)).toEqual(['Format', 'Bleed', 'Delivery'])
  })

  it('summarizes on one line, leaving out the format and plain delivery', () => {
    const summary = LineSpecFormat.compactSummary(specs, 'En')
    expect(summary).toMatch(/^Landscape · bleed 3 mm · .*16 pp\. · self-cover$/)
  })

  it('describes a finish with its side and parameters', () => {
    const finish = FinishSnapshot.parse({
      finishId: 'fin-x',
      name: { En: 'Rounded Corners' },
      finishType: 'RoundCorners',
      params: { _tag: 'RoundCorners', cornerCount: 4, radiusMm: 3 },
    })
    expect(LineSpecFormat.finishLabel(finish, 'En')).toBe('Rounded Corners (4 corners, r 3 mm)')
  })
})
