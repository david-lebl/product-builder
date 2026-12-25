/** Drop zones keyed by element id, letting a thin platform listener (browser drag & drop, native file inputs) hand
 * picked items of type `F` to UI handlers without coupling to DOM details.
 */
export class DropZoneRegistry<F> {
  readonly #handlers = new Map<string, (item: F) => unknown>()

  register(zoneId: string, handler: (item: F) => unknown): void {
    this.#handlers.set(zoneId, handler)
  }

  unregister(zoneId: string): void {
    this.#handlers.delete(zoneId)
  }

  lookup(zoneId: string): ((item: F) => unknown) | undefined {
    return this.#handlers.get(zoneId)
  }

  async dispatch(zoneId: string, item: F): Promise<void> {
    await this.lookup(zoneId)?.(item)
  }
}
