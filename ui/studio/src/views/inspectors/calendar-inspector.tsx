import { CalendarMath, type CalendarSpec, ElementContent } from '@mpb/design-core'
import type { JSX } from 'solid-js'
import type { EditorController } from '../../editor-controller.ts'
import { ColorPicker, Field, PanelSection, SelectBox, TextToggle } from '../editor-widgets.tsx'
import { fontOptions } from './text-inspector.tsx'

const languages = [
  ['Cs', 'Čeština'],
  ['En', 'English'],
] as const
const range = (from: number, to: number): number[] => Array.from({ length: to - from + 1 }, (_, i) => from + i)

/** Calendar settings of the selected month grid, or (`Document`) of every calendar in the design. */
export function CalendarInspector(props: {
  ctrl: EditorController
  spec: CalendarSpec
  scope: 'Element' | 'Document'
}): JSX.Element {
  const ctrl = props.ctrl
  const t = (key: string) => ctrl.i18n.t(key)
  const isDocument = () => props.scope === 'Document'
  const update = (f: (spec: CalendarSpec) => Partial<CalendarSpec>) => {
    const apply = (spec: CalendarSpec): CalendarSpec => ({ ...spec, ...f(spec) })
    if (isDocument()) ctrl.updateCalendars(apply)
    else
      ctrl.updateSelectedContent(c => (c._tag === 'Calendar' ? ElementContent.Calendar(apply(c.spec)) : c), 'calendar')
  }
  const setMonth = (year: number, month: number) =>
    isDocument() ? ctrl.setCalendarStart(year, month) : update(() => ({ year, month }))
  const months = () => range(1, 12).map(m => [m, CalendarMath.monthName(m, ctrl.language())] as const)
  const years = () => range(props.spec.year - 2, props.spec.year + 3).map(y => [y, String(y)] as const)
  const weekStarts = () => {
    const cs = ctrl.language() === 'Cs'
    return [
      ['Monday', cs ? 'Pondělí' : 'Monday'],
      ['Sunday', cs ? 'Neděle' : 'Sunday'],
    ] as const
  }
  return (
    <div class="ve-stack">
      <div class="ve-grid2">
        <Field caption={t(isDocument() ? 've-cal-start-month' : 've-cal-month')}>
          <SelectBox options={months()} current={props.spec.month} onSelect={m => setMonth(props.spec.year, m)} />
        </Field>
        <Field caption={t('ve-cal-year')}>
          <SelectBox options={years()} current={props.spec.year} onSelect={y => setMonth(y, props.spec.month)} />
        </Field>
      </div>
      <div class="ve-grid2">
        <Field caption={t('ve-cal-language')}>
          <SelectBox
            options={languages}
            current={props.spec.language}
            onSelect={language => update(() => ({ language }))}
          />
        </Field>
        <Field caption={t('ve-cal-week-start')}>
          <SelectBox
            options={weekStarts()}
            current={props.spec.weekStart}
            onSelect={weekStart => update(() => ({ weekStart }))}
          />
        </Field>
      </div>
      <div class="ve-row ve-row-wrap">
        <TextToggle
          text="CZ"
          label="Czech holidays"
          active={props.spec.holidays === 'Czech'}
          onClick={() => update(s => ({ holidays: s.holidays === 'Czech' ? 'NoHolidays' : 'Czech' }))}
        />
        <TextToggle
          text="#"
          label="Week numbers"
          active={props.spec.showWeekNumbers}
          onClick={() => update(s => ({ showWeekNumbers: !s.showWeekNumbers }))}
        />
        <TextToggle
          text="▦"
          label="Grid"
          active={props.spec.showGrid}
          onClick={() => update(s => ({ showGrid: !s.showGrid }))}
        />
        <TextToggle
          text="Aa"
          label="Header"
          active={props.spec.showHeader}
          onClick={() => update(s => ({ showHeader: !s.showHeader }))}
        />
      </div>
      <Field caption={t('ve-insp-font')}>
        <SelectBox
          options={fontOptions}
          current={props.spec.fontKey}
          onSelect={fontKey => update(() => ({ fontKey }))}
        />
      </Field>
      <PanelSection title={t('ve-cal-accent')}>
        <ColorPicker current={props.spec.headerColor} onPick={headerColor => update(() => ({ headerColor }))} />
      </PanelSection>
      <PanelSection title={t('ve-cal-weekend')}>
        <ColorPicker current={props.spec.weekendColor} onPick={weekendColor => update(() => ({ weekendColor }))} />
      </PanelSection>
    </div>
  )
}
