import { type Ref, ref } from '../reactive/ref.ts'

/** Color-scheme preference (the value is its storage / `data-theme` code). `System` follows the OS setting. */
export const ThemeMode = {
  System: 'system',
  Light: 'light',
  Dark: 'dark',
  fromCode: (raw: string): ThemeMode => {
    const code = raw.trim().toLowerCase()
    return code === 'light' || code === 'dark' ? code : 'system'
  },
} as const
export type ThemeMode = 'system' | 'light' | 'dark'

/** Reactive theme preference shared by storefront and backoffice. Browser hosts pass `onApply`, which sets `data-theme`
 * on `<html>` (matching the `[data-theme=…]` blocks of `KitTheme.themeCss`) and persists the choice; it is also
 * called with the initial mode.
 */
export class ThemeController {
  readonly mode: Ref<ThemeMode>
  readonly #onApply: (mode: ThemeMode) => void

  constructor(initial: ThemeMode = ThemeMode.System, onApply: (mode: ThemeMode) => void = () => {}) {
    this.mode = ref(initial)
    this.#onApply = onApply
    onApply(initial)
  }

  set(next: ThemeMode): void {
    this.mode.set(next)
    this.#onApply(next)
  }
}
