import { type Column, DataTable, type FilterGroup, makeTableState, SplitRatio } from '@mpb/ui-kit'
import { mount } from '@mpb/ui-testkit'
import { createSignal } from 'solid-js'
import { describe, expect, it, vi } from 'vitest'

type Row = { id: string; name: string; smallTag: string; bigTag: string; qty: number }
const sampleRows: Row[] = [
  { id: 'r1', name: 'Alpha', smallTag: 'One', bigTag: 'G1', qty: 10 },
  { id: 'r2', name: 'beta', smallTag: 'Two', bigTag: 'G2', qty: 9 },
  { id: 'r3', name: 'Gamma', smallTag: 'Three', bigTag: 'G6', qty: 100 },
]
const columns: Column<Row>[] = [
  { id: 'name', header: 'Name', cell: r => <span class="name">{r.name}</span>, sortKey: r => r.name },
  { id: 'qty', header: 'Qty', cell: r => <span>{r.qty}</span>, numericSortKey: r => r.qty, alignRight: true },
]
const filterGroups: FilterGroup<Row>[] = [
  {
    id: 'small',
    label: 'Small',
    options: ['One', 'Two', 'Three'].map(v => ({ id: v, label: v, predicate: r => r.smallTag === v })),
  },
  {
    id: 'big',
    label: 'Many',
    options: ['G1', 'G2', 'G3', 'G4', 'G5', 'G6'].map(v => ({ id: v, label: v, predicate: r => r.bigTag === v })),
  },
]

function setup(initialRows = sampleRows, pageSize = 10) {
  const state = makeTableState<string>({ pageSize })
  const [rows, setRows] = createSignal(initialRows)
  const onOpenFullScreen = vi.fn()
  const onRowSelect = vi.fn()
  const page = mount(() => (
    <DataTable
      tableId="test.demo"
      title="Demo Items"
      subtitle="A long wrapping description"
      rows={rows()}
      rowKey={r => r.id}
      columns={columns}
      state={state}
      searchPlaceholder="Search..."
      matchesSearch={(r, q) => r.name.toLowerCase().includes(q)}
      filterGroups={filterGroups}
      renderDetail={row => (
        <div>
          <span>{`DETAIL:${row().name}`}</span>
          <input class="note" />
        </div>
      )}
      onRowSelect={onRowSelect}
      onOpenFullScreen={onOpenFullScreen}
      createConfig={{
        buttonLabel: '+ Add Item',
        title: 'New Demo Item',
        renderForm: close => (
          <button class="close-form" onClick={close}>
            CREATE_FORM_BODY
          </button>
        ),
      }}
    />
  ))
  return { state, setRows, page, onOpenFullScreen, onRowSelect, names: () => page.all('.name').map(e => e.textContent) }
}

describe('DataTable', () => {
  it('starts as a full-width table with external header and filters without counts', () => {
    const { page } = setup()
    for (const c of ['root', 'header-top', 'title-block', 'controls', 'header-filters', 'check', 'ms-wrap'])
      expect(page.find(`.mp-dt-${c}`), c).toBeDefined()
    expect(page.html).not.toContain('One (1)')
    for (const c of ['detail-pane', 'splitter', 'list-pane-split']) expect(page.find(`.mp-dt-${c}`), c).toBeUndefined()
    expect(page.text).toContain('Showing 1–3 of 3')
  })

  it('selects a row into the detail split, opens it full screen and toggles it off', async () => {
    const { page, state, onOpenFullScreen, onRowSelect } = setup()
    await page.clickText('.mp-dt-row', 'beta')
    expect(state().selectedKey).toBe('r2')
    expect(page.get('.mp-dt-detail-body').textContent).toContain('DETAIL:beta')
    expect(page.html).toContain('data-mp-dt-splitter="test.demo"')
    expect(page.get('.mp-dt-row-selected').textContent).toContain('beta')
    await page.clickText('button', 'Full View')
    expect(onOpenFullScreen).toHaveBeenCalledWith(sampleRows[1])
    await page.clickText('.mp-dt-row', 'beta')
    expect(page.find('.mp-dt-detail-pane')).toBeUndefined()
    expect(onRowSelect).toHaveBeenCalledTimes(1)
  })

  it('keeps the pane (and its input) when the selected row reloads, and renews it for another row', async () => {
    const { page, setRows, state } = setup()
    await page.clickText('.mp-dt-row', 'Alpha')
    const note = page.get('.note')
    setRows(sampleRows.map(r => ({ ...r, name: `${r.name}!` })))
    expect(page.text).toContain('DETAIL:Alpha!')
    expect(page.get('.note')).toBe(note)
    await page.clickText('.mp-dt-row', 'Gamma')
    expect(page.text).toContain('DETAIL:Gamma!')
    expect(page.get('.note')).not.toBe(note)
    setRows(sampleRows.slice(0, 2)) // the selected row disappeared
    expect(page.find('.mp-dt-detail-pane')).toBeUndefined()
    expect(state().selectedKey).toBe('r3')
  })

  it('remembers a clamped split ratio per table', async () => {
    const { page, state } = setup()
    state.update(s => ({ ...s, selectedKey: 'r2' }))
    SplitRatio.set('test.demo', 63)
    SplitRatio.set('test.other', 30)
    state.update(s => ({ ...s, selectedKey: 'r1' }))
    expect(page.html).toMatch(/flex-basis: ?63%/)
    expect(page.html).toContain('aria-valuenow="63"')
    await page.press('.mp-dt-splitter', 'ArrowRight')
    expect(page.html).toContain('aria-valuenow="68"')
    SplitRatio.adjust('test.demo', 50)
    expect(page.html).toContain(`aria-valuenow="${SplitRatio.MaxPct}"`)
    await page.press('.mp-dt-splitter', 'Home')
    expect(page.html).toContain(`aria-valuenow="${SplitRatio.DefaultPct}"`)
    const persist = vi.fn()
    SplitRatio.persistWith(persist)
    SplitRatio.restore({ 'test.demo': 5 })
    expect(SplitRatio.current('test.demo')).toBe(SplitRatio.MinPct)
    expect(persist).not.toHaveBeenCalled()
    SplitRatio.reset('test.demo')
    expect(persist).toHaveBeenCalledWith('test.demo', SplitRatio.DefaultPct)
  })

  it('creates an item inside the detail pane', async () => {
    const { page, state } = setup()
    state.update(s => ({ ...s, selectedKey: 'r1' }))
    await page.clickText('button', '+ Add Item')
    expect(page.text).toContain('CREATE_FORM_BODY')
    expect(page.text).toContain('New Demo Item')
    expect(page.text).not.toContain('DETAIL:')
    await page.click('.close-form')
    expect(state().isCreating).toBe(false)
    expect(page.find('.mp-dt-detail-pane')).toBeUndefined()
  })

  it('filters: OR within a group, AND across groups, searchable options in big groups', async () => {
    const { page, names } = setup()
    await page.clickText('.mp-dt-check', 'One')
    await page.clickText('.mp-dt-check', 'Three')
    expect(names()).toEqual(['Alpha', 'Gamma'])
    await page.fill('.mp-dt-ms-input', 'g6')
    expect(page.all('.mp-dt-ms-option').map(e => e.textContent)).toEqual(['G6'])
    await page.click('.mp-dt-ms-option')
    expect(names()).toEqual(['Gamma'])
    expect(page.get('.mp-dt-ms-tag').textContent).toContain('G6')
    await page.clickText('button', 'Done')
    expect(page.find('.mp-dt-ms-menu')).toBeUndefined()
    await page.clickText('button', 'Clear filters')
    expect(names()).toHaveLength(3)
  })

  it('searches without losing the focused field', async () => {
    const { page, names } = setup()
    const input = page.get('input[type=search]')
    input.focus()
    await page.fill('input[type=search]', ' ALP ')
    expect(names()).toEqual(['Alpha'])
    expect(document.activeElement).toBe(input)
    await page.fill('input[type=search]', 'zzz')
    expect(page.text).toContain('No items found')
  })

  it('sorts by text and by number, ascending → descending → off', async () => {
    const { page, names } = setup([sampleRows[2]!, sampleRows[1]!, sampleRows[0]!])
    await page.clickText('.mp-dt-th-btn', 'Name')
    expect(names()).toEqual(['Alpha', 'beta', 'Gamma'])
    await page.clickText('.mp-dt-th-btn', 'Name')
    expect(names()).toEqual(['Gamma', 'beta', 'Alpha'])
    await page.clickText('.mp-dt-th-btn', 'Name')
    expect(names()).toEqual(['Gamma', 'beta', 'Alpha'])
    await page.clickText('.mp-dt-th-btn', 'Qty')
    expect(names()).toEqual(['beta', 'Alpha', 'Gamma'])
    expect(page.text).toContain('Qty ↑')
  })

  it('pages', async () => {
    const { page, names } = setup(sampleRows, 2)
    expect(names()).toEqual(['Alpha', 'beta'])
    await page.clickText('button', 'Next')
    expect(names()).toEqual(['Gamma'])
    expect(page.text).toContain('Showing 3–3 of 3')
    expect(page.text).toContain('2 / 2')
    await page.clickText('.mp-dt-pager button', '25')
    expect(names()).toHaveLength(3)
  })
})
