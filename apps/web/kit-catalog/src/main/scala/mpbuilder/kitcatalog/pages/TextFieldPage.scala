package mpbuilder.kitcatalog.pages

import kyo.*
import kyo.UI.*
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n

object TextFieldPage:

  val page: CatalogPage = CatalogPage(
    "text-field",
    "Text field",
    Icon.Pencil,
    "Single-line text, e-mail, phone or URL. Errors stay quiet until the user leaves the field or submits, " +
      "then follow every edit.",
    content
  )

  /** A playground option with the code it adds. */
  final private case class Knob(name: String, code: String, state: SignalRef[Boolean], use: TextField => TextField)

  private def content(env: CatalogEnv): UI < Async =
    given i18n: AppI18n[Locale] = env.i18n
    def t(key: String)          = i18n.t(key)

    val options: Seq[(String, String, Boolean, TextField => TextField)] = Seq(
      ("required", ".required", true, _.required),
      ("help", ".help(t(\"email-help\"))", true, _.help(t("email-help"))),
      ("keepHelp", ".keepHelp", false, _.keepHelp),
      ("tooltip", ".tooltip(t(\"email-tooltip\"))", true, _.tooltip(t("email-tooltip"))),
      ("icon", ".icon(Icon.Mail)", true, _.icon(Icon.Mail)),
      ("clearable", ".clearable", true, _.clearable),
      ("counter", ".counter(30)", false, _.counter(30)),
      ("loading", ".loading(true)", false, _.loading(true)),
      ("readOnly", ".readOnly(true)", false, _.readOnly(true)),
      ("disabled", ".disabled(true)", false, _.disabled(true)),
      ("small", ".small", false, _.small),
      ("hideLabel", ".hideLabel", false, _.hideLabel)
    )

    def filled[A](id: String, value: String, rule: Rule[String, A] = Rule.text): FormField[String, A] < Sync =
      FormField.text(s"tf-$id", rule, value)

    for
      email <- FormField.text("tf-email", Rule.email)
      knobs <- Kyo.foreach(options)((n, c, on, use) => Signal.initRef(on).map(Knob(n, c, _, use)))
      empty <- filled("empty", "")
      value <- filled("value", "Jana Nováková")
      error <- filled("error", "jana@", Rule.email)
      _     <- error.reveal
      warn  <- filled("warning", "27074358")
      ok    <- filled("success", "45274649")
      long  <- filled("counter", "FRAGILE — this side up", Rule.text.to(Rule.maxLength(20)))
      _     <- long.reveal
      ro    <- filled("readonly", "ORD-2026-0142")
      off   <- filled("disabled", "ORD-2026-0142")
      busy  <- filled("loading", "27074358")
      small <- filled("small", "SPRING10")
      phone <- filled("phone", "601 234 567", Rule.phone)
      post  <- filled("mask", "")
      web   <- filled("url", "example.com")
    yield
      val chosen: Signal[Seq[Knob]] =
        knobs.foldLeft[Signal[Seq[Knob]]](Signal.initConst(Seq.empty)) { (acc, k) =>
          acc.combineLatest(k.state).map((on, isOn) => if isOn then on :+ k else on)
        }
      def message(tone: MessageTone, text: Signal[String]) = Signal.initConst(Option(FieldMessage(tone, text)))

      UI.fragment(
        block("Playground", "Leave the field empty and press Tab to see the required error.")(
          div.cssClass("kit-knobs")(UI.fragment(knobs.map(k => toggle(k.name, k.state))*)),
          div.cssClass("kit-stage")(
            chosen.render { on =>
              val base = TextField(email, t("email")).email.placeholder(t("email-placeholder")).autocomplete("email")
              on.foldLeft(base)((field, k) => k.use(field)).ui
            }
          ),
          snippet(chosen.map { on =>
            ("""// once, in the page's state
               |email <- FormField.text("email", Rule.email)
               |
               |TextField(email, t("email")).email
               |  .placeholder(t("email-placeholder"))
               |  .autocomplete("email")""".stripMargin +: on.map("  " + _.code) :+ "  .ui").mkString("\n")
          })
        ),
        block("States")(
          grid(
            sample("Empty")(TextField(empty, t("name")).placeholder(t("name-placeholder")).ui),
            sample("Filled")(TextField(value, t("name")).clearable.ui),
            sample("Error")(TextField(error, t("email")).email.required.icon(Icon.Mail).ui),
            sample("Warning")(
              TextField(warn, t("ico")).message(message(MessageTone.Warning, t("ico-inactive"))).ui
            ),
            sample("Success")(
              TextField(ok, t("ico"))
                .message(message(MessageTone.Success, i18n.t("ico-found", Dict("name" -> "Alza.cz a.s."))))
                .ui
            ),
            sample("Over the limit")(TextField(long, t("note")).counter(20).ui),
            sample("Read-only")(TextField(ro, t("order-number")).readOnly(true).ui),
            sample("Disabled")(TextField(off, t("order-number")).disabled(true).ui),
            sample("Loading")(TextField(busy, t("ico")).loading(true).ui),
            sample("Small, hidden label")(
              TextField(small, t("discount")).small.hideLabel.icon(Icon.Tag).clearable.ui
            ),
            sample("Phone with prefix")(TextField(phone, t("phone")).phone.prefix("+420").autocomplete("tel").ui),
            sample("Mask 999 99")(TextField(post, "PSČ").mask("999 99").placeholder("120 00").ui),
            sample("Suffix")(TextField(web, t("website")).url.icon(Icon.Globe).suffix("/shop").ui)
          )
        )
      )
end TextFieldPage
