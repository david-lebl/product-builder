import type { SessionToken } from '@mpb/identity-core'
import { describe, expect, it } from 'vitest'
import { AdminRoute, type BackofficeStateOptions } from '../src/state/index.ts'
import { initState, setupBackoffice } from './harness.ts'

/** The browser's storage of the session token. */
function storage() {
  let saved: SessionToken | undefined
  return {
    get token() {
      return saved
    },
    persist: (token: SessionToken | undefined) => {
      saved = token
    },
  }
}

describe('Staff session', () => {
  it('is resumed after a reload with the data of its route, or later when the page starts elsewhere', async () => {
    const stored = storage()
    const { client } = await setupBackoffice('admin@printshop.cz', { onSessionPersist: stored.persist })
    expect(stored.token).toBeDefined()
    const reload = (more: Partial<BackofficeStateOptions> = {}) =>
      initState(client, {
        initialRoute: AdminRoute.Orders,
        savedSession: stored.token,
        onSessionPersist: stored.persist,
        ...more,
      })

    const reloaded = await reload()
    expect(reloaded.auth()?.employee.email).toBe('admin@printshop.cz')
    expect(reloaded.orders()).not.toEqual([])

    const deferred = await reload({ loadRouteData: false })
    expect(deferred.auth()).toBeDefined()
    expect(deferred.orders()).toEqual([])
    await deferred.navigate(AdminRoute.Orders, { syncHash: false })
    expect(deferred.orders()).not.toEqual([])
  })

  it('is forgotten on logout, when the saved token is no longer valid, and when the server revokes it', async () => {
    const stored = storage()
    const { client, state } = await setupBackoffice('admin@printshop.cz', { onSessionPersist: stored.persist })
    const token = stored.token
    await state.logout()
    expect(stored.token).toBeUndefined()

    stored.persist(token)
    const stale = await initState(client, { savedSession: token, onSessionPersist: stored.persist })
    expect(stale.auth()).toBeUndefined()
    expect(stored.token).toBeUndefined()

    expect((await stale.login('admin@printshop.cz', 'staff1234')).ok).toBe(true)
    await client.logoutStaff(stored.token!)
    await stale.refreshOrders()
    expect(stale.auth()).toBeUndefined()
    expect(stored.token).toBeUndefined()
  })
})
