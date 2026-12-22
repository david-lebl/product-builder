/** `fetch` whose every exchange, up to the last byte of the answer, runs inside `track` — e.g. the page's network
 * activity bar: `trackedFetch(activity.track.bind(activity))`.
 */
export function trackedFetch(
  track: (work: () => Promise<Response>) => Promise<Response>,
  underlying: typeof fetch = (input, init) => globalThis.fetch(input, init),
): typeof fetch {
  return (input, init) =>
    track(async () => {
      const res = await underlying(input, init)
      if (!res.body) return res
      const { status, statusText, headers } = res
      return new Response(await res.arrayBuffer(), { status, statusText, headers })
    })
}
