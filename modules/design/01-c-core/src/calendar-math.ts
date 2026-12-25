import { type Language, LocalDate } from '@mpb/shared'
import type { CalendarSpec, HolidaySet, WeekStart } from './elements.ts'

/** Pure calendar arithmetic (Gregorian, ISO weeks) and EN/CS labels used by calendar templates and renderers. */

/** One cell of a month grid; no `day` for leading/trailing blanks. */
export type CalendarCell = { day?: number; weekend: boolean; holiday: boolean }
export type CalendarRow = { isoWeek: number; cells: CalendarCell[] }

/** ISO weekday: 1 = Monday … 7 = Sunday. */
const isoWeekday = (d: LocalDate): number => LocalDate.dayOfWeek(d) || 7

export const daysInMonth = (year: number, month: number): number => new Date(Date.UTC(year, month, 0)).getUTCDate()

export function isoWeek(date: LocalDate): number {
  const thursday = LocalDate.plusDays(date, 4 - isoWeekday(date))
  const newYear = `${thursday.slice(0, 4)}-01-01`
  const dayOfYear = Math.round((Date.parse(thursday) - Date.parse(newYear)) / 86_400_000)
  return Math.floor(dayOfYear / 7) + 1
}

/** Gregorian Easter Sunday (anonymous / Meeus algorithm). */
export function easterSunday(year: number): LocalDate {
  const div = (x: number, y: number) => Math.trunc(x / y)
  const a = year % 19
  const b = div(year, 100)
  const c = year % 100
  const d = div(b, 4)
  const e = b % 4
  const f = div(b + 8, 25)
  const g = div(b - f + 1, 3)
  const h = (19 * a + b - d - g + 15) % 30
  const i = div(c, 4)
  const k = c % 4
  const l = (32 + 2 * e + 2 * i - h - k) % 7
  const m = div(a + 11 * h + 22 * l, 451)
  const n = h + l - 7 * m + 114
  return LocalDate.make(year, div(n, 31), (n % 31) + 1)
}

const CZECH_FIXED = ['01-01', '05-01', '05-08', '07-05', '07-06', '09-28', '10-28', '11-17', '12-24', '12-25', '12-26']

/** Czech public holidays (státní svátky a ostatní svátky). */
export function czechHolidays(year: number): LocalDate[] {
  const easter = easterSunday(year)
  return [
    ...CZECH_FIXED.map(md => LocalDate.unsafe(`${easter.slice(0, 4)}-${md}`)),
    LocalDate.plusDays(easter, -2),
    LocalDate.plusDays(easter, 1),
  ]
}

export const holidays = (set: HolidaySet, year: number): LocalDate[] => (set === 'Czech' ? czechHolidays(year) : [])

/** The ISO weekday (1 = Monday … 7 = Sunday) shown in a grid column. */
export const weekdayAt = (start: WeekStart, column: number): number =>
  start === 'Monday' ? column + 1 : ((column + 6) % 7) + 1

export const isWeekend = (weekday: number): boolean => weekday >= 6

/** Week rows of a month (always complete 7-day rows, blanks without a day). */
export function monthGrid(spec: CalendarSpec): CalendarRow[] {
  const { year, month } = spec
  const days = daysInMonth(year, month)
  const first = isoWeekday(LocalDate.make(year, month, 1))
  const offset = spec.weekStart === 'Monday' ? first - 1 : first % 7
  const free = new Set(holidays(spec.holidays, year))
  return Array.from({ length: Math.ceil((offset + days) / 7) }, (_, r) => {
    const cells = Array.from({ length: 7 }, (_, c): CalendarCell => {
      const day = r * 7 + c - offset + 1
      const weekend = isWeekend(weekdayAt(spec.weekStart, c))
      return day >= 1 && day <= days
        ? { day, weekend, holiday: free.has(LocalDate.make(year, month, day)) }
        : { weekend, holiday: false }
    })
    const firstDay = cells.find(c => c.day !== undefined)?.day ?? 1
    return { isoWeek: isoWeek(LocalDate.make(year, month, firstDay)), cells }
  })
}

const months: Record<Language, readonly string[]> = {
  En: [
    'January',
    'February',
    'March',
    'April',
    'May',
    'June',
    'July',
    'August',
    'September',
    'October',
    'November',
    'December',
  ],
  Cs: [
    'Leden',
    'Únor',
    'Březen',
    'Duben',
    'Květen',
    'Červen',
    'Červenec',
    'Srpen',
    'Září',
    'Říjen',
    'Listopad',
    'Prosinec',
  ],
}
const weekdays: Record<Language, readonly string[]> = {
  En: ['Mo', 'Tu', 'We', 'Th', 'Fr', 'Sa', 'Su'],
  Cs: ['Po', 'Út', 'St', 'Čt', 'Pá', 'So', 'Ne'],
}

/** Name of a month (1..12, clamped). */
export const monthName = (month: number, lang: Language): string => months[lang][Math.max(0, Math.min(11, month - 1))]!

/** Short weekday label for a grid column. */
export const weekdayLabel = (start: WeekStart, column: number, lang: Language): string =>
  weekdays[lang][weekdayAt(start, column) - 1]!
