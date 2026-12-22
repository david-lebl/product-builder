/** `localStorage` throws when the browser blocks it (privacy settings); preferences are then simply not kept. */
const attempt = <A>(f: () => A): A | undefined => {
  try {
    return f()
  } catch {
    return undefined
  }
}

export const LocalStore = {
  get: (key: string): string | undefined => attempt(() => localStorage.getItem(key)) ?? undefined,
  set: (key: string, value: string): void => attempt(() => localStorage.setItem(key, value)),
  remove: (key: string): void => attempt(() => localStorage.removeItem(key)),
  /** Every stored entry whose key starts with `prefix`, by the rest of its key. */
  withPrefix: (prefix: string): Record<string, string> =>
    attempt(() =>
      Object.fromEntries(
        Object.keys(localStorage)
          .filter(k => k.startsWith(prefix))
          .map(k => [k.slice(prefix.length), localStorage.getItem(k) ?? '']),
      ),
    ) ?? {},
}
