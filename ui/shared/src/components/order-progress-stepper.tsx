import type { OrderStatus, OrderStatusKind } from '@mpb/ordering-core'
import type { Language } from '@mpb/shared'
import { Palette, stackSm } from '@mpb/ui-kit'
import { For, type JSX, Show } from 'solid-js'

const stepOf: Record<OrderStatusKind, number> = {
  Placed: 0,
  AwaitingPayment: 0,
  Confirmed: 1,
  Accepted: 1,
  OnHold: 1,
  InProduction: 2,
  ReadyForDispatch: 3,
  Dispatched: 4,
  Completed: 4,
  Cancelled: -1,
}
const steps: Record<Language, readonly string[]> = {
  En: ['Placed', 'Quality Check', 'In Production', 'Packaged', 'Delivery'],
  Cs: ['Objednáno', 'Kontrola dat', 'Ve výrobě', 'Zabaleno', 'Doručení'],
}

/** Customer-friendly order progress in 5 steps: placed → quality check → in production → packaged → delivery. A held
 * order keeps an amber "quality check" step and shows its reason; a cancelled one shows only the reason.
 */
export function OrderProgressStepper(props: { status: OrderStatus; lang: Language }): JSX.Element {
  const isCs = () => props.lang === 'Cs'
  const reason = () => ('reason' in props.status ? `: ${props.status.reason}` : '')
  const onHold = () => props.status._tag === 'OnHold'
  const complete = () => props.status._tag === 'Completed'
  const current = () => stepOf[props.status._tag]

  return (
    <div style={{ ...stackSm, width: '100%' }}>
      <Show
        when={props.status._tag !== 'Cancelled'}
        fallback={
          <div
            style={{
              padding: '8px 12px',
              'border-radius': '10px',
              'background-color': Palette.roseSoft,
              color: Palette.roseInk,
              border: `1px solid ${Palette.roseBorder}`,
              'font-size': '12px',
              'font-weight': '600',
            }}
          >
            {`✕ ${isCs() ? 'Objednávka zrušena' : 'Order cancelled'}${reason()}`}
          </div>
        }
      >
        <div class="mp-stepper">
          <For each={steps[props.lang]}>
            {(label, index) => {
              const done = () => complete() || index() < current()
              const active = () => !complete() && index() === current()
              const pick = <A,>(whenDone: A, whenHeld: A, whenActive: A, otherwise: A): A => {
                if (done()) return whenDone
                if (!active()) return otherwise
                return onHold() ? whenHeld : whenActive
              }
              const connector = (visible: boolean, reached: boolean): JSX.Element => (
                <div
                  style={{
                    'flex-grow': '1',
                    height: '2px',
                    'background-color': visible ? (reached ? Palette.emerald : Palette.edge) : 'transparent',
                  }}
                />
              )
              return (
                <div class="mp-stepper-step">
                  <div
                    style={{
                      'flex-direction': 'row',
                      'align-items': 'center',
                      'justify-content': 'center',
                      width: '100%',
                    }}
                  >
                    {connector(index() > 0, complete() || index() <= current())}
                    <div
                      style={{
                        'flex-direction': 'row',
                        'align-items': 'center',
                        'justify-content': 'center',
                        width: '24px',
                        height: '24px',
                        'border-radius': '999px',
                        'background-color': pick(Palette.emerald, Palette.amber, Palette.brand, Palette.surface),
                        color: done() || active() ? 'white' : Palette.inkMuted,
                        border: `2px solid ${pick(Palette.emerald, Palette.amber, Palette.brand, Palette.edgeStrong)}`,
                        'font-size': '11px',
                        'font-weight': '800',
                        'flex-shrink': '0',
                      }}
                    >
                      {pick('✓', '!', String(index() + 1), String(index() + 1))}
                    </div>
                    {connector(index() < steps[props.lang].length - 1, complete() || index() < current())}
                  </div>
                  <span
                    style={{
                      'font-size': '11px',
                      'font-weight': active() || done() ? '700' : '500',
                      color: pick(Palette.emeraldInk, Palette.amberInk, Palette.brand, Palette.inkMuted),
                    }}
                  >
                    {label}
                  </span>
                </div>
              )
            }}
          </For>
        </div>
      </Show>
      <Show when={onHold()}>
        <div
          style={{
            padding: '6px 10px',
            'border-radius': '8px',
            'background-color': Palette.amberSoft,
            color: Palette.amberInk,
            border: `1px solid ${Palette.amberBorder}`,
            'font-size': '12px',
            'font-weight': '600',
          }}
        >
          {`⏸ ${isCs() ? 'Pozastaveno' : 'On hold'}${reason()}`}
        </div>
      </Show>
    </div>
  )
}
