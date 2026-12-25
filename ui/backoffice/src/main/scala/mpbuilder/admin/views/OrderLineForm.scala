package mpbuilder.admin.views

import kyo.*
import kyo.UI.*
import mpbuilder.admin.state.BackofficeState
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Button, FormLayout, NumberField, SelectField, TextArea}
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.components.CommonComponents.speedLabel

/** Edits quantity, speed and specification note of one order line. */
final private[views] class OrderLineForm private (
    state: BackofficeState,
    /** The line being edited. */
    val editing: SignalRef[Option[OrderLineId]],
    val runQuantity: FormField[String, Quantity],
    val copies: FormField[String, Quantity],
    val speed: FormField[ManufacturingSpeed, ManufacturingSpeed],
    val specNote: FormField[String, Option[NonEmptyString]],
    val form: Form
):
  def open(line: OrderLine): Unit < Sync =
    for
      _ <- form.reset
      _ <- runQuantity.load(line.runQuantity.value.toString)
      _ <- copies.load(line.copies.value.toString)
      _ <- speed.load(line.speed)
      _ <- specNote.load(line.specNote.getOrElse(""))
      _ <- editing.set(Some(line.lineId))
    yield ()

  val close: Unit < Sync = editing.set(None)

  def submit(orderId: OrderId, lineId: OrderLineId): Unit < Async =
    form.submit(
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
    )(cmd =>
      state.editOrderLine(cmd).map {
        // Meanwhile another line may be open
        case true  => editing.updateAndGet(_.filter(_ != lineId)).unit
        case false => Kyo.unit
      }
    )

  def ui(orderId: OrderId, lineId: OrderLineId): UI =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    FormLayout.form(submit(orderId, lineId))(
      FormLayout.row(
        NumberField(runQuantity, t("adm-od-line-quantity")).whole.required.suffix(t("adm-od-line-pcs")).ui,
        NumberField(copies, t("adm-od-line-copies")).whole.required.ui,
        SelectField(speed, t("adm-od-line-speed"))(ManufacturingSpeed.values.toSeq)(s =>
          state.i18n.language.map(speedLabel(s, _))
        ).ui
      ),
      TextArea(specNote, t("adm-od-line-spec-note")).placeholder(t("adm-od-line-spec-note-example")).ui,
      FormLayout.actions(
        Button(t("adm-cat-save")).primary.small.submit.busy(form.busy).ui,
        Button(t("adm-cat-cancel")).ghost.small.onClick(close).ui
      )
    )
end OrderLineForm

private[views] object OrderLineForm:

  private val quantity: Rule[String, Quantity] = Rule.int(min = Some(1)).to(n => Result.succeed(Quantity.unsafe(n)))

  def init(state: BackofficeState, prefix: String): OrderLineForm < Sync =
    for
      editing  <- Signal.initRef[Option[OrderLineId]](None)
      quantity <- FormField.text(s"$prefix-quantity", OrderLineForm.quantity)
      copies   <- FormField.text(s"$prefix-copies", OrderLineForm.quantity)
      speed    <- FormField.init(s"$prefix-speed", ManufacturingSpeed.Standard, Rule.any[ManufacturingSpeed])
      note     <- FormField.text(s"$prefix-spec-note", mpbuilder.admin.form.AdminRules.optionalText)
      form     <- Form.init(state.loaders)(quantity, copies, speed, note)
    yield OrderLineForm(state, editing, quantity, copies, speed, note, form)
