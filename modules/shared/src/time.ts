import { z } from 'zod'
import type { Brand } from './newtype.ts'

/** A UTC instant as ISO-8601 with milliseconds (`2026-01-31T09:00:00.000Z`): JSON-native, compares as a string.
 * The current time comes from `Date`, so tests control it with Vitest's fake timers.
 */
export type Instant = Brand<string, 'Instant'>
const instant = z.iso.datetime({ offset: true }).transform(s => new Date(s).toISOString() as Instant)

const SECOND = 1000
const MINUTE = 60 * SECOND
const HOUR = 60 * MINUTE

export const Durations = {
  seconds: (n: number) => n * SECOND,
  minutes: (n: number) => n * MINUTE,
  hours: (n: number) => n * HOUR,
  days: (n: number) => n * 24 * HOUR,
}

export const Instant = Object.assign(instant, {
  now: (): Instant => new Date().toISOString() as Instant,
  fromMillis: (ms: number): Instant => new Date(ms).toISOString() as Instant,
  fromDate: (d: Date): Instant => d.toISOString() as Instant,
  /** Parses trusted ISO-8601 text; throws when invalid. */
  unsafe: (iso: string): Instant => new Date(iso).toISOString() as Instant,
  toMillis: (i: Instant): number => Date.parse(i),
  toDate: (i: Instant): Date => new Date(i),
  /** `i` shifted by `ms` milliseconds. */
  plus: (i: Instant, ms: number): Instant => new Date(Date.parse(i) + ms).toISOString() as Instant,
  isBefore: (a: Instant, b: Instant): boolean => a < b,
  isAfter: (a: Instant, b: Instant): boolean => a > b,
  /** For `Array.sort`: oldest first. */
  compare: (a: Instant, b: Instant): number => (a < b ? -1 : a > b ? 1 : 0),
  /** The UTC calendar day. */
  toLocalDate: (i: Instant): LocalDate => i.slice(0, 10) as LocalDate,
})

/** A calendar day (`2026-01-31`), compares as a string. */
export type LocalDate = Brand<string, 'LocalDate'>
const localDate = z.iso.date().transform(s => s as LocalDate)
export const LocalDate = Object.assign(localDate, {
  unsafe: (iso: string): LocalDate => iso as LocalDate,
  make: (year: number, month: number, day: number): LocalDate =>
    new Date(Date.UTC(year, month - 1, day)).toISOString().slice(0, 10) as LocalDate,
  plusDays: (d: LocalDate, days: number): LocalDate =>
    new Date(Date.parse(`${d}T00:00:00Z`) + days * 24 * HOUR).toISOString().slice(0, 10) as LocalDate,
  /** 0 = Sunday … 6 = Saturday. */
  dayOfWeek: (d: LocalDate): number => new Date(`${d}T00:00:00Z`).getUTCDay(),
  atStartOfDay: (d: LocalDate): Instant => `${d}T00:00:00.000Z` as Instant,
})
