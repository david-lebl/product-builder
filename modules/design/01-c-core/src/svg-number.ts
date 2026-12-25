/** SVG user units per millimetre: browsers clamp very small font sizes, so nothing is laid out at sub-6px sizes. */
export const U = 10

/** Three decimals at most, without trailing zeros or `-0`. */
export const num = (v: number): string => String(Math.round(v * 1000) / 1000 + 0)
