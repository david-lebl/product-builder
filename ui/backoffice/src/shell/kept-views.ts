import { getOwner, type JSX, runWithOwner, untrack } from 'solid-js'

/** `create(key)` on first use, then the same view again: a view that was switched away from keeps its state (search,
 * page, open tab, unsaved drafts). The views live as long as the component calling this.
 */
export function keptViews<K>(create: (key: K) => JSX.Element): (key: K) => JSX.Element {
  const owner = getOwner()
  const views = new Map<K, JSX.Element>()
  return key => {
    if (!views.has(key))
      views.set(
        key,
        runWithOwner(owner, () => untrack(() => create(key))),
      )
    return views.get(key)
  }
}
