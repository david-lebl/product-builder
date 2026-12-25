package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.*

/** One demo card: a title, the live component, optionally its current state, and the code that builds it. */
object Demo:

  /** `titleKey` and `noteKey` are keys of [[CatalogTranslations]]; `state` is shown as a live `state: …` line. */
  def apply(titleKey: String, snippet: String, state: Option[Signal[String]] = None, noteKey: Option[String] = None)(
      live: Mod[HtmlElement]*
  )(using i18n: I18n): HtmlElement =
    div(
      cls := "kc-demo",
      div(
        cls := "kc-demo-head",
        h3(cls := "kc-demo-title", child.text <-- i18n.t(titleKey)),
        noteKey.map(key => p(cls := "kc-demo-note", child.text <-- i18n.t(key)))
      ),
      div(cls := "kc-demo-live", live),
      state.map(stateLine),
      pre(cls := "kc-demo-code", code(snippet.stripMargin.trim))
    )

  /** The `state: …` line of a demo, for state that exists only inside the live part. */
  def stateLine(state: Signal[String])(using i18n: I18n): HtmlElement =
    div(
      cls := "kc-demo-state",
      span(cls := "kc-demo-state-label", child.text <-- i18n.t("demo-state")),
      code(child.text <-- state)
    )

  /** A wrapping row of controls. */
  def row(content: Mod[HtmlElement]*): HtmlElement = div(cls := "kc-row", content)

  /** A labelled row (`label` is a translation key). */
  def labelled(labelKey: String)(content: Mod[HtmlElement]*)(using i18n: I18n): HtmlElement =
    div(
      cls := "kc-labelled",
      span(cls := "kc-labelled-label", child.text <-- i18n.t(labelKey)),
      div(cls  := "kc-row", content)
    )
