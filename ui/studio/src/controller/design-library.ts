import { DesignError, type DesignProject } from '@mpb/design-core'
import { type AsyncResult, DesignId, err } from '@mpb/shared'
import {
  type DesignStore,
  type DesignSync,
  type LocalDesign,
  type PushOutcome,
  syncedDesign,
} from '../editor-models.ts'

/** Being offline must never cost the customer anything: a server call that throws counts as failed. */
export async function attempt<A, E>(call: () => AsyncResult<A, E>): AsyncResult<A, E | { _tag: 'Unreachable' }> {
  try {
    return await call()
  } catch (e) {
    console.warn('Design server is not reachable:', e)
    return err({ _tag: 'Unreachable' })
  }
}

export function newDesignId(): DesignId {
  const random = crypto.randomUUID().replaceAll('-', '').slice(0, 6)
  return DesignId.unsafe(`design-${Date.now().toString(36)}-${random}`)
}

const isArchived = (d: LocalDesign): boolean => d.project.status._tag === 'Archived'

/** The designs on this device and, when sync is available, those only the server has: designs that are missing here, or
 * outdated here without local edits, are pulled and stored first.
 */
export async function listDesigns(store: DesignStore, sync: DesignSync | undefined): Promise<LocalDesign[]> {
  const local = await store.list()
  const remote = sync && (await attempt(() => sync.list()))
  if (!sync || !remote?.ok) return local.filter(d => !isArchived(d))
  const byId = new Map(local.map(d => [d.project.id, d]))
  for (const summary of remote.value) {
    const mine = byId.get(summary.id)
    const outdated = !mine || (!mine.pendingPush && mine.project.revision < summary.revision)
    if (summary.status._tag === 'Archived' || !outdated) continue
    const pulled = await attempt(() => sync.pull(summary.id))
    if (pulled.ok) await store.save(syncedDesign(pulled.value))
  }
  return (await store.list()).filter(d => !isArchived(d))
}

/** The newest copy of a design: the local one while it has unpushed edits, otherwise the server's when it is newer. */
export async function findDesign(
  id: DesignId,
  store: DesignStore,
  sync: DesignSync | undefined,
): Promise<LocalDesign | undefined> {
  const local = await store.load(id)
  if (!sync || local?.pendingPush) return local
  const remote = await attempt(() => sync.pull(id))
  if (!remote.ok || (local && remote.value.revision <= local.project.revision)) return local
  const fresh = syncedDesign(remote.value)
  await store.save(fresh)
  return fresh
}

export type SaveOutcome = PushOutcome | { _tag: 'LocalOnly' } | { _tag: 'Failed'; message: string }

/** Stores a design on this device, then pushes it. After a conflict (it was changed on another device) both versions
 * are kept: the server copy under its id, and the local edits as `conflictCopy`.
 */
export async function storeDesign(
  design: LocalDesign,
  conflictCopy: DesignProject,
  store: DesignStore,
  sync: DesignSync | undefined,
): Promise<SaveOutcome> {
  await store.save(design)
  if (!sync) return { _tag: 'LocalOnly' }
  const pushed = await attempt(() => sync.push(design))
  if (!pushed.ok)
    return {
      _tag: 'Failed',
      message: pushed.error._tag === 'Unreachable' ? 'The server is not reachable' : DesignError.message(pushed.error),
    }
  if (pushed.value._tag === 'Synced') await store.save(syncedDesign(pushed.value.project))
  else {
    await store.save(syncedDesign(pushed.value.remote))
    await store.save({ project: conflictCopy, pendingPush: true })
  }
  return pushed.value
}
