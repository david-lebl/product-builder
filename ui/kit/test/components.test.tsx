import {
  ActionMenu,
  ActionMenuHandle,
  AlertBanner,
  AppI18n,
  Badge,
  ComboBox,
  ComboBoxHandle,
  type ComboBoxLabels,
  DropZoneRegistry,
  Highlight,
  highlightSegments,
  Icon,
  IconButton,
  InputFilter,
  iconNames,
  initials,
  LanguageSwitch,
  NetworkActivity,
  NetworkBar,
  PriceSkeleton,
  QrCodeVisual,
  ref,
  TabBar,
  ThemeController,
  ThemeSegmented,
  ThemeToggle,
} from '@mpb/ui-kit'
import { mount, renderHtml } from '@mpb/ui-testkit'
import { describe, expect, it, vi } from 'vitest'

const i18n = () => new AppI18n<'En' | 'Cs'>({ en: '', cs: '' }, 'En', l => l.toLowerCase())

describe('ActionMenu', () => {
  it('opens, runs an item after closing, and renders nothing without items', async () => {
    const menu = new ActionMenuHandle()
    const edit = vi.fn(() => expect(menu.openKey()).toBeUndefined())
    const page = mount(() => (
      <ActionMenu
        handle={menu}
        key="demo"
        label="Actions"
        items={[
          { label: 'Edit', onClick: edit, tone: 'Primary' },
          { label: 'Delete', onClick: () => {}, tone: 'Danger', dividerBefore: true },
        ]}
      />
    ))
    expect(page.find('.mp-action-menu-panel')).toBeUndefined()
    await page.clickText('button', 'Actions')
    expect(page.all('.mp-action-menu-divider')).toHaveLength(1)
    expect(page.get('.mp-action-menu-item-danger').textContent).toBe('Delete')
    await page.clickText('.mp-action-menu-item', 'Edit')
    expect(edit).toHaveBeenCalledTimes(1)
    menu.toggle('demo')
    await page.click('.mp-action-menu-backdrop')
    expect(page.find('.mp-action-menu-panel')).toBeUndefined()
    expect(renderHtml(() => <ActionMenu handle={menu} key="x" label="A" items={[]} />)).toBe('')
  })
})

describe('ComboBox', () => {
  const labels: ComboBoxLabels = {
    searchPlaceholder: 'Search',
    emptyTrigger: 'Pick one',
    noResults: 'Nothing',
    clearSearch: 'Clear',
    keyboardHint: 'keys',
    resultCount: (n, total) => `${n} of ${total}`,
  }
  const items = [
    { key: 1, label: 'Křídový matný', group: 'Paper', leading: () => <i class="swatch" /> },
    { key: 2, label: 'Křídový lesklý', group: 'Paper' },
    { key: 3, label: 'Vinyl', group: 'Film' },
  ]
  const setup = () => {
    const handle = new ComboBoxHandle()
    const picked = ref<number | undefined>(1)
    const page = mount(() => (
      <ComboBox
        handle={handle}
        selected={items.find(i => i.key === picked())}
        search={q => items.filter(i => highlightSegments(i.label, [q]).some(s => s.hit) || !q)}
        totalCount={items.length}
        onSelect={picked.set}
        labels={labels}
      />
    ))
    return { handle, picked, page }
  }

  it('highlights diacritic-insensitively and preserves the text', () => {
    const segments = highlightSegments('Křídový papír matný', ['matny'])
    expect(segments.map(s => s.text).join('')).toBe('Křídový papír matný')
    expect(segments).toContainEqual({ text: 'matný', hit: true })
    expect(renderHtml(() => <Highlight text="abc" terms={['B']} />)).toBe(
      '<span>a</span><span class="mp-combo-mark">b</span><span>c</span>',
    )
  })

  it('opens at the selected item, groups results and picks with the keyboard', async () => {
    const { page, handle, picked } = setup()
    expect(page.get('.mp-combo-trigger').textContent).toContain('Křídový matný')
    await page.click('.mp-combo-trigger')
    const input = page.get('input')
    expect(document.activeElement).toBe(input)
    expect(page.all('.mp-combo-group').map(e => e.textContent)).toEqual(['Paper', 'Film'])
    expect(page.get('.mp-combo-option-active').textContent).toContain('matný')
    await page.press('input', 'ArrowUp') // wraps around
    expect(page.get('.mp-combo-option-active').textContent).toContain('Vinyl')
    await page.fill('input', 'leskly')
    expect(page.get('input')).toBe(input)
    expect(page.text).toContain('1 of 3')
    await page.press('input', 'Enter')
    expect(picked()).toBe(2)
    expect(handle.open()).toBe(false)
    expect(page.get('.mp-combo-trigger').textContent).toContain('lesklý')
  })

  it('offers to clear a search without results', async () => {
    const { page } = setup()
    await page.click('.mp-combo-trigger')
    await page.fill('input', 'zzz')
    expect(page.text).toContain('Nothing')
    await page.clickText('button', 'Clear')
    expect(page.all('.mp-combo-option')).toHaveLength(3)
    await page.press('input', 'Escape')
    expect(page.find('.mp-combo-panel')).toBeUndefined()
  })
})

describe('controls', () => {
  it('switches language and theme with localized labels', async () => {
    const app = i18n()
    const theme = new ThemeController()
    const options = [
      { value: 'En', label: 'EN' },
      { value: 'Cs', label: 'CS' },
    ] as const
    const page = mount(() => (
      <>
        <LanguageSwitch i18n={app} options={options} onSelect={l => app.setLanguage(l)} />
        <ThemeToggle theme={theme} i18n={app} />
        <ThemeSegmented theme={theme} i18n={app} />
      </>
    ))
    expect(page.get('[data-tooltip]').getAttribute('aria-label')).toBe('Theme: match system')
    await page.clickText('button', 'CS')
    expect(page.get('[aria-pressed="true"]').textContent).toBe('CS')
    expect(page.get('[role=group]').getAttribute('aria-label')).toBe('Jazyk')
    await page.click('[data-tooltip]')
    expect(theme.mode()).toBe('light')
    await page.clickText('button', 'Tmavý')
    expect(page.get('[data-tooltip]').getAttribute('data-tooltip')).toBe('Motiv: tmavý')
  })

  it('renders icons, badges, counts, initials and tabs', async () => {
    for (const name of iconNames) expect(renderHtml(() => <Icon name={name} />)).toContain('<svg width="18"')
    expect(renderHtml(() => <Badge tone="Rose">Late</Badge>)).toContain('var(--mp-rose-ink)')
    expect(renderHtml(() => <AlertBanner tone="Amber" title="T" lines={['x']} />)).toContain('• x')
    expect(renderHtml(() => <IconButton icon="Cart" ariaLabel="Cart" onClick={() => {}} count={120} />)).toContain(
      '99+',
    )
    expect(['Jana Nováková', 'eva', ' ', 'Jan Karel Novák'].map(initials)).toEqual(['JN', 'EV', '?', 'JN'])
    const tab = ref('a')
    const items = [
      { value: 'a', label: 'A' },
      { value: 'b', label: 'B', count: 0 },
    ]
    const page = mount(() => <TabBar items={items} active={tab()} onSelect={tab.set} compact />)
    await page.clickText('button', 'B')
    expect(page.get('.mp-tab-active').textContent).toBe('B0')
    expect(page.all('.mp-tab.mp-tab-sm')).toHaveLength(2)
  })

  it('draws a deterministic QR-style visual', () => {
    const draw = (payload: string) => renderHtml(() => <QrCodeVisual payload={payload} size={168} />)
    expect(draw('SPD*1.0*ACC:CZ1')).toBe(draw('SPD*1.0*ACC:CZ1'))
    expect(draw('SPD*1.0*ACC:CZ1')).not.toBe(draw('SPD*1.0*ACC:CZ2'))
    expect(draw('')).toContain('viewBox="0 0 168 168"')
  })

  it('drops keystrokes an input filter rejects', () => {
    expect(InputFilter.Decimal.accepts('12,5')).toBe(true)
    expect(InputFilter.Decimal.accepts('1.2.3')).toBe(false)
    expect(InputFilter.Allowed('ab').accepts('abba')).toBe(true)
    const page = mount(() => <input {...InputFilter.Digits.props} value="1" />)
    const type = (data: string) =>
      page.get('input').dispatchEvent(new InputEvent('beforeinput', { data, bubbles: true, cancelable: true }))
    expect(page.get('input').getAttribute('inputmode')).toBe('numeric')
    expect(type('2')).toBe(true)
    expect(type('x')).toBe(false)
  })

  it('dispatches picked items to the registered drop zone', async () => {
    const zones = new DropZoneRegistry<string>()
    const handler = vi.fn()
    zones.register('z', handler)
    await zones.dispatch('z', 'file')
    await zones.dispatch('other', 'file')
    zones.unregister('z')
    await zones.dispatch('z', 'late')
    expect(handler.mock.calls).toEqual([['file']])
  })
})

describe('loading indicators', () => {
  it('NetworkActivity counts in-flight work and releases it on success and failure', async () => {
    const activity = new NetworkActivity()
    expect(await activity.track(() => activity.inFlight())).toBe(1)
    await expect(activity.track(() => Promise.reject(new Error('boom')))).rejects.toThrow('boom')
    await expect(
      activity.track(() => {
        throw new Error('sync')
      }),
    ).rejects.toThrow('sync')
    activity.finished()
    expect(activity.inFlight()).toBe(0)
    const page = mount(() => <NetworkBar inFlight={activity.inFlight()} label="Loading…" />)
    expect(page.html).toBe('')
    activity.started()
    expect(page.html).toContain('role="progressbar"')
    expect(page.html).toContain('aria-busy="true"')
    expect(page.html).toContain('Loading…')
  })

  it('PriceSkeleton announces its label and hides the shapes', () => {
    const page = mount(() => <PriceSkeleton label="Pricing" compact />)
    expect(page.get('.mp-visually-hidden').textContent).toBe('Pricing')
    expect(page.all('.mp-skel')).toHaveLength(2)
  })
})

describe('testkit', () => {
  it('shows live form values in html and keeps frames offline', async () => {
    const src = ref('/editor/?a=1')
    const page = mount(() => (
      <>
        <input type="checkbox" />
        <input class="t" />
        <select>
          <option value="a">A</option>
          <option value="b">B</option>
        </select>
        <iframe src={src()} title="f" />
      </>
    ))
    await page.click('input[type=checkbox]')
    await page.fill('.t', 'typed')
    await page.fill('select', 'b')
    expect(page.html).toContain('checked=""')
    expect(page.html).toContain('value="typed"')
    expect(page.html).toContain('<option value="b" selected="">')
    expect(page.html).toContain('data-test-src="/editor/?a=1"')
    expect(page.html).not.toContain(' src=')
    expect(() => page.get('.none')).toThrow('no element matches .none')
  })

  it('unmounted the pages of earlier tests', () => {
    expect(document.body.childElementCount).toBe(0)
  })
})
