import type { NotificationService } from './service.ts'

/** Background delivery (each notification's own retry schedule lives in the outbox). */
export const NotificationDispatcher = {
  /** Attempts due notifications every `intervalMs` until `signal` aborts, then resolves once the running round is done.
   * A round that throws is logged and the next one runs as usual.
   */
  async loop(service: NotificationService, intervalMs: number, signal: AbortSignal): Promise<void> {
    while (!signal.aborted) {
      try {
        const { sent, retrying, failed } = await service.dispatchDue()
        if (retrying + failed > 0)
          console.warn(`Customer notifications: sent=${sent} retrying=${retrying} failed=${failed}`)
      } catch (e) {
        console.error('Customer notification dispatch failed', e)
      }
      await sleep(intervalMs, signal)
    }
  },
}

const sleep = (ms: number, signal: AbortSignal): Promise<void> =>
  new Promise(resolve => {
    if (signal.aborted) return resolve()
    const done = () => {
      clearTimeout(timer)
      signal.removeEventListener('abort', done)
      resolve()
    }
    const timer = setTimeout(done, ms)
    signal.addEventListener('abort', done)
  })
