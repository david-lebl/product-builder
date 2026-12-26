package mpbuilder.admin.views

import zio.*
import com.raquo.laminar.api.L.{HtmlElement, *}
import mpbuilder.admin.form.AdminRules
import mpbuilder.admin.state.BackofficeState
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Button, FormLayout, NumberField, SelectField, TextArea}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.shared.components.CommonComponents.speedLabel

/** Edits quantity, speed and specification note of one order line. */
final private[views] class OrderLineForm(state: BackofficeState, prefix: String):

  /** The line being edited. */
  val editing: VarRef[Option[(OrderId, OrderLineId)]] = VarRef(None)

  val runQuantity = FormField.text(s"$prefix-quantity", AdminRules.quantity)
  val copies      = FormField.text(s"$prefix-copies", AdminRules.quantity)
  val speed       = FormField(s"$prefix-speed", ManufacturingSpeed.Standard, Rule.any[ManufacturingSpeed])
  val specNote    = FormField.text(s"$prefix-spec-note", AdminRules.optionalText)
  val form        = Form(runQuantity, copies, speed, specNote)

  def open(orderId: OrderId, line: OrderLine): UIO[Unit] =
    form.reset *> runQuantity.load(line.runQuantity.value.toString) *> copies.load(line.copies.value.toString) *>
      speed.load(line.speed) *> specNote.load(line.specNote.getOrElse("")) *>
      editing.set(Some((orderId, line.lineId)))

  val close: UIO[Unit] = editing.set(None)

  def submit: UIO[Unit] =
    editing.get.flatMap(ZIO.foreachDiscard(_) { (orderId, lineId) =>
      val cmd =
        for
          q <- runQuantity.valid
          c <- copies.valid
          s <- speed.valid
          n <- specNote.valid
        yield EditOrderLineCmd(
          orderId = orderId,
          lineId = lineId,
          runQuantity = Some(q),
          copies = Some(c),
          speed = Some(s),
          specNote = Some(n.map(_.value))
        )
      form.submit(cmd)(c =>
        state
          .editOrderLine(c)
          // Meanwhile another line may be open
          .flatMap(saved => editing.update(_.filter(_ != (orderId, lineId))).when(saved).unit)
      )
    })

  /** One element for the life of the page: when the page renders again, it moves with the text being typed. */
  lazy val ui: HtmlElement =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    FormLayout.form(submit)(
      FormLayout.row(
        NumberField(runQuantity, t("adm-od-line-quantity"))(_.whole, _.required, _.suffix <-- t("adm-od-line-pcs")),
        NumberField(copies, t("adm-od-line-copies"))(_.whole, _.required),
        SelectField(speed, t("adm-od-line-speed"))(
          ManufacturingSpeed.values.toSeq,
          s => state.i18n.language.map(speedLabel(s, _))
        )()
      ),
      TextArea(specNote, t("adm-od-line-spec-note"))(_.placeholder <-- t("adm-od-line-spec-note-example")),
      FormLayout.actions(
        Button(t("adm-cat-save"))(_.primary, _.small, _.submit, _.busy <-- form.busy),
        Button(t("adm-cat-cancel"))(_.ghost, _.small, onClick.run(close))
      )
    )
end OrderLineForm
