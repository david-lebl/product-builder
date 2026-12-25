/** The entry of an object used as a map; ids come from requests, so inherited keys (`constructor`) must not match. */
export const lookup = <V>(map: Readonly<Record<string, V>>, id: string): V | undefined =>
  Object.hasOwn(map, id) ? map[id] : undefined
