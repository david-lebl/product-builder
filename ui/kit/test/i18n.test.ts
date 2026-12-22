import { AppI18n, I18nBundles, KitLabels } from '@mpb/ui-kit'
import { describe, expect, it, vi } from 'vitest'

const bundles = I18nBundles.compose(
  {
    en: '# Greeting\nhello = Hello, { $name }!\nwrapped = first\n  second\nempty =\n',
    cs: 'hello = Ahoj, { $name }!\n',
  },
  { en: 'only-en = Yes\nhello = Hi, { $name }!', cs: '' },
)
const make = () => new AppI18n<'En' | 'Cs'>(bundles, 'En', l => l.toLowerCase())

describe('AppI18n', () => {
  it('translates in the current language, a later bundle overriding an earlier one', () => {
    const i18n = make()
    expect(i18n.t('hello', { name: 'Jan' })).toBe('Hi, Jan!')
    i18n.setLanguage('Cs')
    expect(i18n.locale()).toBe('cs')
    expect(i18n.t('hello', { name: 'Jan' })).toBe('Ahoj, Jan!')
    expect(i18n.now('hello', { name: 'Eva' })).toBe('Ahoj, Eva!')
  })

  it('shows misses visibly and never falls back to another locale', () => {
    const i18n = make()
    expect(i18n.t('nope')).toBe('‹nope›')
    expect(i18n.t('empty')).toBe('‹empty›')
    expect(i18n.lookup('cs', 'only-en')).toBe('‹only-en›')
    expect(i18n.lookup('de', 'hello')).toBe('‹hello›')
    expect(i18n.t('hello')).toBe('Hi, {$name}!')
  })

  it('joins wrapped lines with a space and leaves numbers unformatted', () => {
    const i18n = make()
    expect(i18n.t('wrapped')).toBe('first second')
    expect(i18n.t('hello', { name: 12345 })).toBe('Hi, 12345!')
  })

  it('has kit labels per locale, English by default', () => {
    expect(KitLabels.of('cs').done).toBe('Hotovo')
    expect(KitLabels.of('de').showing(1, 10, 25)).toBe('Showing 1–10 of 25')
    expect(KitLabels.themeLabel(KitLabels.cs, 'dark')).toBe('Motiv: tmavý')
  })
})

describe('themes', async () => {
  const { KitTheme, paletteTokens, ThemeController, ThemeMode } = await import('@mpb/ui-kit')

  it('emits every token for light, dark and system', () => {
    expect(paletteTokens.map(t => t.name)).toContain('inverse-ink')
    for (const t of paletteTokens) expect(KitTheme.css).toContain(`--mp-${t.name}: ${t.dark};`)
    for (const [, name] of `${KitTheme.css}${KitTheme.documentCss}`.matchAll(/var\(--mp-([\w-]+)/g))
      expect(paletteTokens.some(t => t.name === name)).toBe(true)
  })

  it('applies the initial mode and every change', () => {
    const apply = vi.fn()
    const theme = new ThemeController(ThemeMode.fromCode(' LIGHT '), apply)
    theme.set(ThemeMode.Dark)
    expect(apply.mock.calls).toEqual([['light'], ['dark']])
    expect(theme.mode()).toBe('dark')
    expect(ThemeMode.fromCode('??')).toBe('system')
  })
})
