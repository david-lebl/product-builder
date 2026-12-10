package mpbuilder.shared

import kyo.*

/** Who is performing an operation.
  *
  * Carried in [[CallContext]] via `Env[CallContext]` and persisted on domain audit trails (`OrderStatusEvent`,
  * `CustomerAuditEntry`) and database audit metadata.
  */
enum Actor derives CanEqual:
  case System(component: String)
  case Anonymous
  case Guest(guestId: GuestId, name: Option[NonEmptyString] = None)
  case Customer(customerId: CustomerId, name: NonEmptyString)
  case Employee(employeeId: EmployeeId, name: NonEmptyString)

  /** Stable tag for DB session settings (`SET LOCAL app.actor`), audit columns, and logs. */
  def auditTag: String = this match
    case System(c)       => s"system:$c"
    case Anonymous       => "anonymous"
    case Guest(id, _)    => s"guest:${id.value}"
    case Customer(id, _) => s"customer:${id.value}"
    case Employee(id, _) => s"employee:${id.value}"

  def employeeIdOpt: Option[EmployeeId] = this match
    case Employee(id, _) => Some(id)
    case _               => None

  def displayNameOpt: Option[NonEmptyString] = this match
    case Employee(_, name) => Some(name)
    case Customer(_, name) => Some(name)
    case Guest(_, name)    => name
    case _                 => None

/** Ambient call context propagated through all backend service and repository calls via Kyo's `Env`. */
final case class CallContext(actor: Actor) derives CanEqual

object CallContext:
  val anonymous: CallContext                 = CallContext(Actor.Anonymous)
  def system(component: String): CallContext = CallContext(Actor.System(component))

  /** Reads the current [[CallContext]] from the environment. */
  inline def current(using inline frame: Frame): CallContext < Env[CallContext] =
    Env.get[CallContext]

  /** Reads the current [[Actor]] from the environment. */
  inline def actor(using inline frame: Frame): Actor < Env[CallContext] =
    Env.use[CallContext](_.actor)

  /** Runs `v` with the given [[CallContext]]. */
  def run[A, S](ctx: CallContext)(v: A < (Env[CallContext] & S))(using Frame): A < S =
    Env.run(ctx)(v)

  /** Runs `v` as `Actor.System(component)`. */
  def asSystem[A, S](component: String)(v: A < (Env[CallContext] & S))(using Frame): A < S =
    Env.run(system(component))(v)

  /** Runs `v` as `Actor.Anonymous`. */
  def asAnonymous[A, S](v: A < (Env[CallContext] & S))(using Frame): A < S =
    Env.run(anonymous)(v)

/** Standard backend effect row: asynchronous I/O plus the ambient [[CallContext]]. */
type App = Async & Env[CallContext]

/** Effectful backend computation returning `A` with no typed business failure. */
type AppIO[+A] = A < App
