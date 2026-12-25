package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** Short explanation in a bubble above its trigger. Opens on hover and keyboard focus, closes on Escape.
  *
  * Never put information there that the user needs to complete a task: it is hidden until asked for.
  */
object Tooltip:

  /** `trigger` with a bubble. Give the trigger `aria-describedby = id` so that screen readers read the bubble too. */
  def apply(id: String, text: Prop[String])(trigger: UI): UI =
    EventRoot(
      span
        .cssClass("mp-tooltip")
        .onKeyDown(e => if e.key == Keyboard.Escape then KitDom.blurActive else Kyo.unit)(
          trigger,
          span.id(id).role("tooltip").cssClass("mp-tooltip-bubble")(text.asSignal)
        )
    )

  /** The `(?)` button next to a label. A tap focuses it, which opens the bubble on touch screens. */
  def hint(id: String, text: Prop[String])(using i18n: AppI18n[?]): UI =
    val buttonId = s"$id-btn"
    apply(id, text)(
      i18n.locale.render(l =>
        button.notSubmit
          .id(buttonId)
          .cssClass("mp-tooltip-hint")
          .aria("label", KitLabels.of(l).help)
          .aria("describedby", id)
          .onClick(KitDom.focus(buttonId))(Icons(Icon.Info, 14))
      )
    )
