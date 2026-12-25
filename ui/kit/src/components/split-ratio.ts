import { ref } from '../reactive/ref.ts'

const MinPct = 28
const MaxPct = 72
const DefaultPct = 52

const ratios = ref<Readonly<Record<string, number>>>({})
let persist: (key: string, pct: number) => void = () => {}

const clamp = (pct: number) => Math.min(MaxPct, Math.max(MinPct, pct))

/** The master/detail split ratio of each `<DataTable>`, keyed by its `tableId`: the width of the master (table) pane in
 * percent of the split surface, clamped to `MinPct`–`MaxPct`.
 *
 * Page-lifetime state, so a ratio picked for one table sticks when the user selects another row or comes back, without
 * affecting other tables. The browser glue restores saved ratios on boot and installs the persistence hook.
 */
export const SplitRatio = {
  MinPct,
  MaxPct,
  DefaultPct,
  /** Keyboard resize step, in percent. */
  StepPct: 5,
  clamp,
  /** Current master-pane width of table `key` in percent; tracked. */
  current: (key: string): number => ratios()[key] ?? DefaultPct,
  /** Sets the ratio of table `key` (clamped) and hands it to the persistence hook. */
  set(key: string, pct: number): void {
    const value = clamp(pct)
    ratios.update(all => ({ ...all, [key]: value }))
    persist(key, value)
  },
  adjust(key: string, deltaPct: number): void {
    SplitRatio.set(key, (ratios.peek()[key] ?? DefaultPct) + deltaPct)
  },
  reset(key: string): void {
    SplitRatio.set(key, DefaultPct)
  },
  /** Boot-time restore of saved ratios; does not persist them again. */
  restore(saved: Readonly<Record<string, number>>): void {
    ratios.update(all => ({
      ...all,
      ...Object.fromEntries(Object.entries(saved).map(([k, pct]) => [k, clamp(pct)])),
    }))
  },
  /** Installs the hook called with every ratio `set` afterwards. */
  persistWith(hook: (key: string, pct: number) => void): void {
    persist = hook
  },
}
