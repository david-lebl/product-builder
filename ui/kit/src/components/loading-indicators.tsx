import { type JSX, Show } from 'solid-js'
import { visuallyHidden } from '../theme/styles.ts'

/** Perceived-performance building blocks: the global network progress bar and skeleton placeholders shaped like the
 * content they stand in for (so the layout does not jump when the data arrives).
 *
 * Visuals live in `KitTheme` (`mp-net-bar*`, `mp-skel*`): the bar fades in only after ~150 ms (fast calls never flash
 * it), and the shimmer / sweep stop under `prefers-reduced-motion`.
 */

/** Thin indeterminate bar pinned to the top of the viewport while `inFlight > 0`. */
export function NetworkBar(props: { inFlight: number; label: string }): JSX.Element {
  return (
    <Show when={props.inFlight > 0}>
      <div class="mp-net-bar" role="progressbar" aria-busy="true" aria-label={props.label} aria-valuetext={props.label}>
        <div class="mp-net-bar-fill" />
      </div>
    </Show>
  )
}

/** One shimmering placeholder block, `width` wide (`"55%"`, `"120px"`) and `height` px tall. */
export function SkeletonBlock(props: { width: string; height: number; class?: string }): JSX.Element {
  return (
    <div
      class={props.class ? `mp-skel ${props.class}` : 'mp-skel'}
      style={{ width: props.width, height: `${props.height}px` }}
    />
  )
}

/** Polite live region announcing `label` to assistive tech, with the visual skeleton hidden from it. */
export function SkeletonRegion(props: { label: string; class?: string; children: JSX.Element }): JSX.Element {
  return (
    <div
      class={props.class ? `mp-skel-region ${props.class}` : 'mp-skel-region'}
      role="status"
      aria-live="polite"
      aria-busy="true"
    >
      <span class={visuallyHidden}>{props.label}</span>
      <div class="mp-skel-stack" aria-hidden="true">
        {props.children}
      </div>
    </div>
  )
}

/** Price headline + "excl. VAT · per piece" subline, matching the buy box / quote panel price block. */
export function PriceSkeleton(props: { label: string; compact?: boolean }): JSX.Element {
  return (
    <SkeletonRegion label={props.label} class="mp-skel-price">
      <SkeletonBlock width={props.compact ? '45%' : '55%'} height={props.compact ? 22 : 34} class="mp-skel-strong" />
      <SkeletonBlock width="80%" height={12} />
      <Show when={!props.compact}>
        <SkeletonBlock width="65%" height={12} />
      </Show>
    </SkeletonRegion>
  )
}

/** Short inline price (preset option / comparison card); keeps the line height of the final amount. */
export function InlinePriceSkeleton(props: { label: string; width?: number; height?: number }): JSX.Element {
  return (
    <span class="mp-skel-inline" role="status" aria-live="polite" aria-busy="true">
      <span class={visuallyHidden}>{props.label}</span>
      <span
        class="mp-skel"
        aria-hidden="true"
        style={{ width: `${props.width ?? 72}px`, height: `${props.height ?? 16}px` }}
      />
    </span>
  )
}
