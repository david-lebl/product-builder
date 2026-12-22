import { ref } from '../reactive/ref.ts'

/** Observable count of in-flight network requests, driving the global `<NetworkBar>`. Transport-agnostic: the HTTP
 * transport reports every exchange through `track` (or `started` / `finished`).
 */
export class NetworkActivity {
  readonly #count = ref(0)

  /** Number of requests currently in flight (never negative); tracked. */
  readonly inFlight = (): number => this.#count()

  readonly started = (): void => this.#count.update(n => n + 1)
  readonly finished = (): void => this.#count.update(n => Math.max(0, n - 1))

  /** Runs `work` as one in-flight request, released however it ends. */
  async track<A>(work: () => Promise<A> | A): Promise<A> {
    this.started()
    try {
      return await work()
    } finally {
      this.finished()
    }
  }
}
