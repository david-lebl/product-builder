package mpbuilder.admin.views

import zio.*
import com.raquo.laminar.api.L.{HtmlElement, *}
import mpbuilder.shared.{Language, NonEmptyString}
import mpbuilder.ui.kit.components.{Button, FormLayout, TextArea}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.form.{Form, FormField}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.form.DomainRules

/** Adds an internal note to an order or a customer.
  *
  * @param save
  *   adds the note to what is open now, and returns whether it did
  */
final private[views] class NoteForm(
    i18n: AppI18n[Language],
    id: String,
    label: String,
    placeholder: String,
    save: NonEmptyString => UIO[Boolean]
):
  val text = FormField.text(id, DomainRules.nonEmpty)
  val form = Form(text)

  def submit: UIO[Unit] =
    form.submit(text.valid)(note =>
      for
        sent  <- text.get
        saved <- save(note)
        // Meanwhile the user may write the next one
        now <- text.get
        _   <- form.reset.when(saved && now == sent)
      yield ()
    )

  /** One element for the life of the page: when the page renders again, it moves with the text being typed. */
  lazy val ui: HtmlElement =
    given AppI18n[Language] = i18n
    FormLayout.form(submit)(
      TextArea(text, i18n.t(label))(_.hideLabel, _.placeholder <-- i18n.t(placeholder)),
      FormLayout.actions(
        Button(i18n.t("adm-od-notes-add"))(_.primary, _.small, _.submit, _.icon := Icon.Plus, _.busy <-- form.busy)
      )
    )
end NoteForm
