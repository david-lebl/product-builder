package mpbuilder.kitcatalog.pages

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.{AppI18n, Locale}
import mpbuilder.ui.kit.reactive.*

object TextFieldPage:

  val page: CatalogPage = CatalogPage(
    "text-field",
    "Text field",
    Icon.Pencil,
    "Single-line text, e-mail, phone or URL. Errors stay quiet until the user leaves the field or submits, " +
      "then follow every edit.",
    content(using _)
  )

  /** A playground option with the code it adds. */
  final private case class Knob(name: String, code: String, state: VarRef[Boolean], option: KitMod[TextField.Options])

  private def filled[A](id: String, value: String, rule: Rule[String, A] = Rule.text): FormField[String, A] =
    FormField.text(s"tf-$id", rule, value)

  private def content(using i18n: AppI18n[Locale]): UI =
    import i18n.t

    def knob(name: String, code: String, on: Boolean = false)(option: KitMod[TextField.Options]) =
      Knob(name, code, VarRef(on), option)

    val knobs = Seq(
      knob("required", "_.required", on = true)(_.required),
      knob("help", "_.help <-- t(\"email-help\")", on = true)(_.help <-- t("email-help")),
      knob("keepHelp", "_.keepHelp")(_.keepHelp),
      knob("tooltip", "_.tooltip <-- t(\"email-tooltip\")", on = true)(_.tooltip <-- t("email-tooltip")),
      knob("icon", "_.icon := Icon.Mail", on = true)(_.icon := Icon.Mail),
      knob("clearable", "_.clearable", on = true)(_.clearable),
      knob("counter", "_.counter := 30")(_.counter := 30),
      knob("loading", "_.loading := true")(_.loading := true),
      knob("readOnly", "_.readOnly := true")(_.readOnly := true),
      knob("disabled", "_.disabled := true")(_.disabled := true),
      knob("small", "_.small")(_.small),
      knob("hideLabel", "_.hideLabel")(_.hideLabel)
    )
    val chosen = Signal.combineSeq(knobs.map(k => k.state.signal.map(Option.when(_)(k)))).map(_.flatten)
    val email  = FormField.text("tf-email", Rule.email)

    def message(tone: MessageTone, text: Signal[String]) = Option(FieldMessage(tone, text))

    val error = filled("error", "jana@", Rule.email)
    val long  = filled("counter", "FRAGILE — this side up", Rule.text.to(Rule.maxLength(20)))
    Seq(error, long).foreach(_.blur())

    UI.fragment(
      block("Playground", "Leave the field empty and press Tab to see the required error.")(
        div(cls := "kit-knobs", knobs.map(k => toggle(k.name, k.state))),
        stage(
          chosen.render { on =>
            val base: Seq[KitMod[TextField.Options]] =
              Seq(_.email, _.placeholder <-- t("email-placeholder"), autoComplete := "email")
            TextField(email, t("email"))((base ++ on.map(_.option))*)
          }
        ),
        snippet(chosen.map { on =>
          val options = Seq("_.email", "_.placeholder <-- t(\"email-placeholder\")") ++ on.map(_.code) :+
            "autoComplete := \"email\" // any Laminar modifier goes to the <input>"
          s"""val email = FormField.text("email", Rule.email) // in the state of the form
             |
             |TextField(email, t("email"))(
             |${options.map("  " + _).mkString(",\n")}
             |)""".stripMargin
        })
      ),
      block("States")(
        grid(
          sample("Empty")(
            TextField(filled("empty", ""), t("name"))(_.placeholder <-- t("name-placeholder"))
          ),
          sample("Filled")(TextField(filled("value", "Jana Nováková"), t("name"))(_.clearable)),
          sample("Error")(TextField(error, t("email"))(_.email, _.required, _.icon := Icon.Mail)),
          sample("Warning")(
            TextField(filled("warning", "27074358"), t("ico"))(
              _.message := message(MessageTone.Warning, t("ico-inactive"))
            )
          ),
          sample("Success")(
            TextField(filled("success", "45274649"), t("ico"))(
              _.message := message(MessageTone.Success, t("ico-found", Map("name" -> "Alza.cz a.s.")))
            )
          ),
          sample("Over the limit")(TextField(long, t("note"))(_.counter := 20)),
          sample("Read-only")(
            TextField(filled("readonly", "ORD-2026-0142"), t("order-number"))(_.readOnly := true)
          ),
          sample("Disabled")(
            TextField(filled("disabled", "ORD-2026-0142"), t("order-number"))(_.disabled := true)
          ),
          sample("Loading")(TextField(filled("loading", "27074358"), t("ico"))(_.loading := true)),
          sample("Small, hidden label")(
            TextField(filled("small", "SPRING10"), t("discount"))(
              _.small,
              _.hideLabel,
              _.icon := Icon.Tag,
              _.clearable
            )
          ),
          sample("Phone with prefix")(
            TextField(filled("phone", "601 234 567", Rule.phone), t("phone"))(
              _.phone,
              _.prefix := "+420",
              autoComplete := "tel"
            )
          ),
          sample("Mask 999 99")(
            TextField(filled("mask", ""), t("postal-code"))(_.mask := "999 99", _.placeholder := "120 00")
          ),
          sample("Suffix")(
            TextField(filled("url", "example.com"), t("website"))(_.url, _.icon := Icon.Globe, _.suffix := "/shop")
          )
        )
      )
    )
end TextFieldPage
