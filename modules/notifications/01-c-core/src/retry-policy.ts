import { Durations } from '@mpb/shared'

/** How often and how soon a failed delivery is retried: after failed attempt `n` (1-based) the next one waits
 * `backoff[n - 1]` milliseconds (the last value repeats); after `maxAttempts` the notification is given up.
 */
export type RetryPolicy = { readonly maxAttempts: number; readonly backoff: readonly number[] }
export const RetryPolicy = {
  default: {
    maxAttempts: 6,
    backoff: [
      Durations.minutes(1),
      Durations.minutes(5),
      Durations.minutes(15),
      Durations.hours(1),
      Durations.hours(4),
    ],
  } satisfies RetryPolicy,
  delayAfter: (p: RetryPolicy, attempt: number): number => p.backoff[attempt - 1] ?? p.backoff.at(-1) ?? 0,
}
