package mpbuilder.admin.views

import mpbuilder.ordering.{OrderStatus, OrderStatusKind, OrderView}
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.{Step, StepState}
import mpbuilder.ui.shared.components.CommonComponents.orderStatusLabel

/** Where an order is between intake and completion, as the steps of a `Stepper`. */
private[views] object OrderProgress:

  /** The stages after intake, in order. */
  private val afterIntake: List[OrderStatus] = List(
    OrderStatus.Accepted,
    OrderStatus.InProduction,
    OrderStatus.ReadyForDispatch,
    OrderStatus.Dispatched,
    OrderStatus.Completed
  )

  /** The stage of a status: 0 is intake. An order on hold or cancelled has none of its own. */
  private def stageOf(status: OrderStatus): Option[Int] = status.kind match
    case OrderStatusKind.OnHold | OrderStatusKind.Cancelled                                   => None
    case OrderStatusKind.Placed | OrderStatusKind.AwaitingPayment | OrderStatusKind.Confirmed => Some(0)
    case _ => Some(afterIntake.indexOf(status) + 1)

  /** An order on hold waits, and a cancelled one ended, at the last stage it had reached. */
  def steps(order: OrderView, lang: Language): Seq[Step] =
    val reached = (order.status :: order.statusHistory.reverseIterator.map(_.to).toList)
      .collectFirst(Function.unlift(s => stageOf(s).map(_ -> s)))
    val (at, last) = reached.getOrElse(0 -> OrderStatus.Placed)
    val now        = order.status.kind match
      case OrderStatusKind.OnHold    => StepState.Waiting
      case OrderStatusKind.Cancelled => StepState.Failed
      case OrderStatusKind.Completed => StepState.Done
      case _                         => StepState.Current
    // Intake is one step, named after what it waits for
    val intake = if at == 0 then last else OrderStatus.Placed
    (intake :: afterIntake).zipWithIndex.map { (stage, i) =>
      val state =
        if i < at then StepState.Done
        else if i == at then now
        else StepState.Upcoming
      val stopped = i == at && (now == StepState.Waiting || now == StepState.Failed)
      Step(orderStatusLabel(stage, lang), state, Option.when(stopped)(orderStatusLabel(order.status, lang)))
    }
end OrderProgress
