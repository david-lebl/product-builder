import type { CustomerView } from '@mpb/customers-core'
import { Currency, CustomerTier, LocalizedString } from '@mpb/shared'
import { InputFilter, Palette, smallText, stackMd, stackSm, stackXs } from '@mpb/ui-kit'
import { createMemo, For, Index, type JSX, Show } from 'solid-js'
import { AgreementDraft, type DiscountSection, FixedRateRow, RateKind } from '../../pricing/agreement-draft.ts'
import type { BackofficeState } from '../../state/index.ts'
import { displayName } from '../customers/customer-format.ts'
import { Field, plainOptions, Select, type SelectOption, type Texts, textsOf } from '../manager-parts.tsx'
import type { AgreementSession } from './agreement-session.ts'
import { VolumeCurveSummary } from './agreement-summary.tsx'

type FormProps = { state: BackofficeState; session: AgreementSession; defaultCustomerId: string | undefined }

/** Form mode of the agreement editor: target, global terms, category / material / finish discounts and fixed rates. */
export function AgreementForm(props: FormProps): JSX.Element {
  const t = textsOf(props.state.i18n)
  const catalog = () => props.state.catalog()
  const choices = (items: () => Readonly<Record<string, { id: string; name: LocalizedString }>> | undefined) =>
    createMemo(() =>
      Object.values(items() ?? {})
        .map(item => ({ id: item.id, name: LocalizedString.text(item.name, t.lang()) }))
        .sort((a, b) => (a.name < b.name ? -1 : 1)),
    )
  const choicesOf = {
    Category: choices(() => catalog()?.categories),
    Material: choices(() => catalog()?.materials),
    Finish: choices(() => catalog()?.finishes),
  }
  return (
    <div style={stackMd}>
      <TargetSection {...props} texts={t} />
      <GlobalSection session={props.session} texts={t} />
      <For each={['Category', 'Material', 'Finish'] as const}>
        {section => <DiscountRows session={props.session} section={section} choices={choicesOf[section]()} texts={t} />}
      </For>
      <FixedRates session={props.session} materials={choicesOf.Material()} texts={t} />
      <VolumeCurves state={props.state} session={props.session} texts={t} />
    </div>
  )
}

function SectionBox(props: { title: string; hint: string; children: JSX.Element }): JSX.Element {
  return (
    <div
      style={{
        'flex-direction': 'column',
        gap: '10px',
        padding: '14px',
        'border-radius': '12px',
        'background-color': Palette.surface,
        border: `1px solid ${Palette.edge}`,
      }}
    >
      <div style={stackXs}>
        <span style={{ 'font-size': '14px', 'font-weight': '700', color: Palette.ink }}>{props.title}</span>
        <span style={smallText}>{props.hint}</span>
      </div>
      {props.children}
    </div>
  )
}

function DecimalInput(props: { value: string; placeholder: string; onEdit: (value: string) => void }): JSX.Element {
  return (
    <input
      class="mp-input"
      {...InputFilter.Decimal.props}
      placeholder={props.placeholder}
      value={props.value}
      onInput={ev => props.onEdit(ev.currentTarget.value)}
    />
  )
}

type Choice = { id: string; name: string }

/** Picks a catalog item; an id missing from the catalog stays selectable, marked as such. */
function ChoiceSelect(props: {
  value: string
  choices: readonly Choice[]
  placeholder: string
  onChange: (id: string) => void
  texts: Texts
}): JSX.Element {
  const options = createMemo((): SelectOption[] => {
    const known = props.choices.map(c => ({ value: c.id, label: `${c.name} · ${c.id}` }))
    const id = props.value
    if (!id || known.some(o => o.value === id)) return known
    return [{ value: id, label: `${id} (${props.texts.pick('not in catalog', 'není v katalogu')}) · ${id}` }, ...known]
  })
  return <Select value={props.value} options={options()} placeholder={props.placeholder} onChange={props.onChange} />
}

function EditorRow(props: { children: JSX.Element; texts: Texts; onRemove: () => void }): JSX.Element {
  return (
    <div style={{ 'flex-direction': 'row', gap: '8px', 'align-items': 'center', 'flex-wrap': 'wrap' }}>
      {props.children}
      <button
        class="mp-btn mp-btn-ghost mp-btn-sm"
        aria-label={props.texts.pick('Remove', 'Odebrat')}
        onClick={() => props.onRemove()}
      >
        ✕
      </button>
    </div>
  )
}

function AddButton(props: { onClick: () => void; children: JSX.Element }): JSX.Element {
  return (
    <div>
      <button class="mp-btn mp-btn-secondary mp-btn-sm" onClick={() => props.onClick()}>
        {props.children}
      </button>
    </div>
  )
}

const amountStyle = (width: string): JSX.CSSProperties => ({
  'flex-direction': 'row',
  gap: '6px',
  'align-items': 'center',
  width,
})
const pickStyle: JSX.CSSProperties = { 'flex-grow': '1', 'min-width': '200px' }

function TargetSection(props: FormProps & { texts: Texts }): JSX.Element {
  const { pick } = props.texts
  const draft = () => props.session.draft()
  const set = (fields: Partial<AgreementDraft>) => props.session.edit(d => ({ ...d, ...fields }))
  const customers = createMemo(() => {
    const label = (c: CustomerView) => `${displayName(c)} (${c.id})`
    return props.state
      .customers()
      .map(c => ({ value: c.id as string, label: label(c) }))
      .sort((a, b) => (a.label < b.label ? -1 : 1))
  })
  return (
    <SectionBox
      title={pick('Agreement target', 'Cíl smlouvy')}
      hint={pick(
        "A customer-specific agreement takes precedence over the default for the customer's tier.",
        'Smlouva pro konkrétního zákazníka má přednost před výchozí smlouvou jeho hladiny.',
      )}
    >
      <div class="mp-field-row">
        <Field label={pick('Target kind', 'Typ cíle')}>
          <Select
            value={draft().targetKind}
            options={[
              { value: 'Tier', label: pick('Customer tier', 'Cenová hladina (Tier)') },
              { value: 'Customer', label: pick('Specific customer', 'Konkrétní zákazník') },
            ]}
            onChange={targetKind => set({ targetKind })}
          />
        </Field>
        <Show
          when={draft().targetKind === 'Customer'}
          fallback={
            <Field label={pick('Tier', 'Cenová hladina')}>
              <Select
                value={draft().tier}
                options={plainOptions(CustomerTier.options)}
                onChange={tier => set({ tier })}
              />
            </Field>
          }
        >
          <Field label={pick('Customer', 'Zákazník')}>
            <Select
              value={draft().customerId || (props.defaultCustomerId ?? '')}
              options={customers()}
              onChange={customerId => set({ customerId })}
            />
          </Field>
        </Show>
        <Field label={pick('Currency', 'Měna')}>
          <Select
            value={draft().currency}
            options={plainOptions(Currency.options)}
            onChange={currency => set({ currency })}
          />
        </Field>
      </div>
    </SectionBox>
  )
}

function GlobalSection(props: { session: AgreementSession; texts: Texts }): JSX.Element {
  const { pick } = props.texts
  const draft = () => props.session.draft()
  return (
    <SectionBox
      title={pick('Global terms', 'Globální podmínky')}
      hint={pick(
        'The global discount applies to every variable charge unless a more specific discount overrides it. One-time setup fees are never discounted.',
        'Globální sleva platí pro všechny proměnné položky, pokud ji nepřebije specifičtější sleva. Jednorázové přípravné poplatky se nezlevňují.',
      )}
    >
      <div class="mp-field-row">
        <Field label={pick('Global discount (%)', 'Globální sleva (%)')}>
          <DecimalInput
            value={draft().globalDiscount}
            placeholder="—"
            onEdit={globalDiscount => props.session.edit(d => ({ ...d, globalDiscount }))}
          />
        </Field>
        <Field label={`${pick('Minimum order net', 'Min. objednávka bez DPH')} (${draft().currency})`}>
          <DecimalInput
            value={draft().minimumOrder}
            placeholder={pick('pricelist default', 'dle ceníku')}
            onEdit={minimumOrder => props.session.edit(d => ({ ...d, minimumOrder }))}
          />
        </Field>
      </div>
    </SectionBox>
  )
}

type SectionCopy = { title: string; hint: string; add: string; choose: string }
const discountCopy: Record<DiscountSection, { en: SectionCopy; cs: SectionCopy }> = {
  Category: {
    en: {
      title: 'Product category discounts',
      hint: 'Overrides the global discount for every charge of products in that category.',
      add: '+ Add category',
      choose: 'Select category…',
    },
    cs: {
      title: 'Slevy na kategorie produktů',
      hint: 'Přebíjí globální slevu pro všechny položky produktu v dané kategorii.',
      add: '+ Přidat kategorii',
      choose: 'Vyberte kategorii…',
    },
  },
  Material: {
    en: {
      title: 'Material discounts',
      hint: 'Overrides category and global discounts on the material charge.',
      add: '+ Add material',
      choose: 'Select material…',
    },
    cs: {
      title: 'Slevy na materiály',
      hint: 'Přebíjí slevu kategorie i globální slevu u ceny materiálu.',
      add: '+ Přidat materiál',
      choose: 'Vyberte materiál…',
    },
  },
  Finish: {
    en: {
      title: 'Finish discounts',
      hint: 'Overrides category and global discounts on the finish charge.',
      add: '+ Add finish',
      choose: 'Select finish…',
    },
    cs: {
      title: 'Slevy na zušlechtění',
      hint: 'Přebíjí slevu kategorie i globální slevu u ceny zušlechtění.',
      add: '+ Přidat zušlechtění',
      choose: 'Vyberte zušlechtění…',
    },
  },
}

function DiscountRows(props: {
  session: AgreementSession
  section: DiscountSection
  choices: readonly Choice[]
  texts: Texts
}): JSX.Element {
  const copy = () => props.texts.pick(discountCopy[props.section].en, discountCopy[props.section].cs)
  const edit = (f: Parameters<typeof AgreementDraft.updateSection>[2]) =>
    props.session.edit(d => AgreementDraft.updateSection(d, props.section, f))
  return (
    <SectionBox title={copy().title} hint={copy().hint}>
      {/* By index: a row keeps its inputs (and the focus) while it is being typed into. */}
      <Index each={props.session.draft().discounts[props.section]}>
        {(row, i) => (
          <EditorRow texts={props.texts} onRemove={() => edit(rows => rows.toSpliced(i, 1))}>
            <div style={pickStyle}>
              <ChoiceSelect
                value={row().key}
                choices={props.choices}
                placeholder={copy().choose}
                onChange={key => edit(rows => rows.with(i, { ...row(), key }))}
                texts={props.texts}
              />
            </div>
            <div style={amountStyle('130px')}>
              <DecimalInput
                value={row().percent}
                placeholder="%"
                onEdit={percent => edit(rows => rows.with(i, { ...row(), percent }))}
              />
              <span style={smallText}>%</span>
            </div>
          </EditorRow>
        )}
      </Index>
      <AddButton onClick={() => edit(rows => [...rows, { key: '', percent: '' }])}>{copy().add}</AddButton>
    </SectionBox>
  )
}

function FixedRates(props: { session: AgreementSession; materials: readonly Choice[]; texts: Texts }): JSX.Element {
  const { pick, isCs } = props.texts
  const draft = () => props.session.draft()
  const edit = (f: (rows: readonly FixedRateRow[]) => readonly FixedRateRow[]) =>
    props.session.edit(d => ({ ...d, fixedMaterialRates: f(d.fixedMaterialRates) }))
  return (
    <SectionBox
      title={pick('Fixed material rates', 'Fixní sazby materiálů')}
      hint={pick(
        `Replaces the pricelist material rate (in ${draft().currency}); takes precedence over every percentage discount.`,
        `Nahrazuje ceníkovou sazbu materiálu (v ${draft().currency}); má přednost před všemi procentními slevami.`,
      )}
    >
      <Index each={draft().fixedMaterialRates}>
        {(row, i) => {
          const set = (fields: Partial<FixedRateRow>) => edit(rows => rows.with(i, { ...row(), ...fields }))
          return (
            <EditorRow texts={props.texts} onRemove={() => edit(rows => rows.toSpliced(i, 1))}>
              <div style={pickStyle}>
                <ChoiceSelect
                  value={row().materialId}
                  choices={props.materials}
                  placeholder={pick('Select material…', 'Vyberte materiál…')}
                  onChange={materialId => set({ materialId })}
                  texts={props.texts}
                />
              </div>
              <Show
                when={row().kind !== 'Advanced'}
                fallback={
                  <span style={{ ...smallText, 'font-weight': '600' }}>
                    {`${row().advanced?._tag ?? '?'} — ${pick('edit in JSON mode', 'upravte v režimu JSON')}`}
                  </span>
                }
              >
                <div style={{ width: '160px' }}>
                  <Select
                    value={row().kind}
                    options={RateKind.editable.map(kind => ({ value: kind, label: RateKind.label(kind, isCs()) }))}
                    onChange={kind => set({ kind })}
                  />
                </div>
                <div style={amountStyle('150px')}>
                  <DecimalInput value={row().amount} placeholder="0.00" onEdit={amount => set({ amount })} />
                  <span style={smallText}>{draft().currency}</span>
                </div>
              </Show>
            </EditorRow>
          )
        }}
      </Index>
      <AddButton onClick={() => edit(rows => [...rows, FixedRateRow.empty])}>
        {pick('+ Add fixed rate', '+ Přidat fixní sazbu')}
      </AddButton>
    </SectionBox>
  )
}

function VolumeCurves(props: { state: BackofficeState; session: AgreementSession; texts: Texts }): JSX.Element {
  const { pick, lang } = props.texts
  return (
    <SectionBox
      title={pick('Custom volume curves', 'Vlastní množstevní křivky')}
      hint={pick(
        'When set, they fully replace the pricelist volume discounts. Edit them in JSON mode.',
        'Pokud jsou nastaveny, zcela nahrazují množstevní slevy ceníku. Upravují se v režimu JSON.',
      )}
    >
      <Show
        when={props.session.draft().customVolumeCurves}
        fallback={
          <span style={smallText}>
            {pick('Uses the pricelist volume curves.', 'Používají se množstevní křivky ceníku.')}
          </span>
        }
      >
        {curves => (
          <div style={stackSm}>
            <For each={curves()}>
              {curve => <VolumeCurveSummary curve={curve} catalog={props.state.catalog()} lang={lang()} />}
            </For>
            <div>
              <button
                class="mp-btn mp-btn-ghost mp-btn-sm"
                onClick={() => props.session.edit(d => ({ ...d, customVolumeCurves: undefined }))}
              >
                {pick('Revert to pricelist curves', 'Vrátit na křivky ceníku')}
              </button>
            </div>
          </div>
        )}
      </Show>
    </SectionBox>
  )
}
