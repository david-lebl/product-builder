import { type Decimal, Decimals, dec, type Language, type ManufacturingSpeed } from '@mpb/shared'
import type { SpeedTierOption } from '@mpb/storefront-api'
import { Badge, Palette, rowBetween, run, sectionTitle, smallText } from '@mpb/ui-kit'
import { speedLabel } from '@mpb/ui-shared'
import { Index, type JSX, Show } from 'solid-js'
import type { ConfiguratorController } from '../configurator-controller.ts'

const usual = (speed: ManufacturingSpeed, multiplier: string, percent: number): SpeedTierOption => ({
  speed,
  available: true,
  baseMultiplier: dec(multiplier),
  effectiveMultiplier: dec(multiplier),
  surchargePercent: dec(percent),
})
/** Shown until the quote brings the shop's current tiers. */
const usualTiers: readonly SpeedTierOption[] = [
  usual('Economy', '0.85', -15),
  usual('Standard', '1.00', 0),
  usual('Express', '1.35', 35),
]

function SurchargeBadge(props: { available: boolean; percent: Decimal; lang: Language }): JSX.Element {
  const percent = () => Decimals.round(props.percent, 0)
  const tone = () => (!props.available ? 'Rose' : percent().gt(0) ? 'Amber' : percent().lt(0) ? 'Emerald' : 'Neutral')
  const label = () => {
    if (!props.available) return props.lang === 'Cs' ? 'Nedostupné' : 'Unavailable'
    return percent().gt(0) ? `+${percent()}%` : `${percent()}%`
  }
  return <Badge tone={tone()}>{label()}</Badge>
}

/** Step 4: production speed. The calculator shows indicative working days instead of the speed's description. */
export function SpeedCard(props: { ctrl: ConfiguratorController; isCalculator: boolean; lang: Language }): JSX.Element {
  const options = () => {
    const status = props.ctrl.quoteStatus()
    return status._tag === 'Ready' && status.result.speedOptions.length > 0 ? status.result.speedOptions : usualTiers
  }
  const description = (speed: ManufacturingSpeed) =>
    props.ctrl.i18n.t(
      props.isCalculator ? `calc-speed-${speed.toLowerCase()}-range` : `cfg-speed-${speed.toLowerCase()}-desc`,
    )
  return (
    <div class="mp-card">
      <h2 style={{ ...sectionTitle, margin: '0' }}>{props.ctrl.i18n.t('cfg-section-speed')}</h2>
      <div class="mp-option-grid">
        <Index each={options()}>
          {option => (
            <button
              class={props.ctrl.draft().speed === option().speed ? 'mp-option-card-active' : 'mp-option-card'}
              disabled={!option().available}
              onClick={() => run(() => props.ctrl.updateSpeed(option().speed))}
            >
              <div style={rowBetween}>
                <span style={{ 'font-weight': '700', 'font-size': '14px', color: Palette.ink }}>
                  {speedLabel(option().speed, props.lang)}
                </span>
                <SurchargeBadge available={option().available} percent={option().surchargePercent} lang={props.lang} />
              </div>
              <div style={smallText}>{description(option().speed)}</div>
              <Show when={option().unavailableReason}>
                {reason => <div style={{ 'font-size': '12px', color: Palette.roseInk }}>{reason()}</div>}
              </Show>
            </button>
          )}
        </Index>
      </div>
    </div>
  )
}
