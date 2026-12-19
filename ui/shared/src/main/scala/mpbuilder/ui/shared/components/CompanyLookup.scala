package mpbuilder.ui.shared.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.customers.*
import mpbuilder.shared.Language
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** IČO / DIČ field with company registry (ARES) autofill, shared by the storefront checkout and the backoffice
  * customer forms.
  *
  * The user types an IČO (or a legal-entity DIČ); once it is complete and valid the lookup runs by itself (the
  * button retries or forces it). A hit calls `onFound`, which pre-fills the form — the filled fields stay editable,
  * since the invoicing address or name formatting may legitimately differ from the registry. The lookup is
  * advisory: a miss or a registry outage only shows a hint and the form can be completed by hand.
  */
object CompanyLookup:

  enum Status derives CanEqual:
    case Idle
    case Searching
    case Found(company: RegisteredCompany)
    case Failed(error: CompanyLookupError)

  /** Looks a company up by the user's query (an IČO or a DIČ). */
  type Lookup = String => Future[Either[CompanyLookupError, RegisteredCompany]]

  final class Controller private[CompanyLookup] (
      /** The IČO field's text. */
      val query: VarRef[String],
      val status: VarRef[Status],
      lookup: Lookup,
      onFound: RegisteredCompany => Unit
  )(using ExecutionContext):
    private var seq: Long = 0L

    private def complete(raw: String): Boolean =
      val s = CzechBusinessIds.compact(raw)
      s.matches("[0-9]{8}") || s.matches("CZ[0-9]{8}")

    /** Keeps what the user typed, clears a result that no longer matches, and looks the company up as soon as a
      * complete IČO / DIČ is typed (an invalid check digit is reported straight away).
      */
    def input(raw: String): Future[Unit] =
      query.set(raw)
      val st     = status.get
      val parsed = CompanyRegistry.parseQuery(raw)
      st match
        case Status.Searching                                                                 => Future.unit
        case Status.Found(c) if parsed.toOption.exists(_.value == c.registrationNumber.value) => Future.unit
        case _                                                                                =>
          if !complete(raw) then
            status.set(Status.Idle)
            Future.unit
          else
            parsed match
              case Right(_)  => search
              case Left(err) =>
                status.set(Status.Failed(err))
                Future.unit

    /** Looks the current query up (the "Load from ARES" button). */
    def search: Future[Unit] =
      val raw = query.get
      CompanyRegistry.parseQuery(raw) match
        case Left(err) =>
          status.set(Status.Failed(err))
          Future.unit
        case Right(ico) =>
          seq += 1L
          val ticket = seq
          status.set(Status.Searching)
          lookup(ico.value)
            .map {
              case Right(company) =>
                if seq == ticket then
                  status.set(Status.Found(company))
                  onFound(company)
              case Left(err) =>
                if seq == ticket then status.set(Status.Failed(err))
            }
            .recover { case NonFatal(e) =>
              if seq == ticket then
                status.set(
                  Status.Failed(CompanyLookupError.RegistryUnavailable(Option(e.getMessage).getOrElse("error")))
                )
            }

    /** Replaces the field's text without a lookup (prefill from an account, form reset). */
    def reset(value: String = ""): Unit =
      seq += 1L
      query.set(value)
      status.set(Status.Idle)
  end Controller

  object Controller:
    def apply(lookup: Lookup, onFound: RegisteredCompany => Unit, initial: String = "")(using
        ExecutionContext
    ): Controller =
      new Controller(VarRef(initial), VarRef(Status.Idle), lookup, onFound)

    /** A controller over an existing query ref. */
    def over(query: VarRef[String], lookup: Lookup, onFound: RegisteredCompany => Unit)(using
        ExecutionContext
    ): Controller =
      new Controller(query, VarRef(Status.Idle), lookup, onFound)

  /** The status line under the field (localised). */
  def statusLine(i18n: AppI18n[Language], status: Status): Node =
    def line(icon: Icon, tone: String, text: Signal[String]): Node =
      div(
        cls := "mp-lookup-status",
        flexDirection.row,
        alignItems := "center",
        gap        := "6px",
        fontSize   := "12.5px",
        color      := tone,
        Icons(icon, 14),
        span(child.text <-- text)
      )
    status match
      case Status.Idle                 => line(Icon.Info, inkMuted, i18n.t("company-lookup-hint"))
      case Status.Searching            => line(Icon.Search, inkSecondary, i18n.t("company-lookup-searching"))
      case Status.Found(c) if c.active =>
        line(Icon.CheckCircle, emeraldInk, i18n.t("company-lookup-found", Map("name" -> c.legalName.value)))
      case Status.Found(c) =>
        line(Icon.AlertTriangle, amberInk, i18n.t("company-lookup-found-inactive", Map("name" -> c.legalName.value)))
      case Status.Failed(err) =>
        err match
          case CompanyLookupError.NotFound(ico) =>
            line(Icon.AlertTriangle, amberInk, i18n.t("company-lookup-not-found", Map("ico" -> ico)))
          case _: CompanyLookupError.InvalidIdentifier => line(Icon.XCircle, roseInk, i18n.t("company-lookup-invalid"))
          case _: CompanyLookupError.NotResolvable     =>
            line(Icon.AlertTriangle, amberInk, i18n.t("company-lookup-person-dic"))
          case _: CompanyLookupError.RegistryUnavailable =>
            line(Icon.AlertTriangle, amberInk, i18n.t("company-lookup-unavailable"))

  /** The IČO input with its "Load from ARES" button and status line. */
  def field(
      i18n: AppI18n[Language],
      ctl: Controller,
      label: Node,
      placeholder: String = "27074358",
      required: Boolean = false,
      error: Signal[Option[String]] = Val(None)
  ): Node =
    div(
      cls := "mp-field mp-lookup-field",
      L.label(
        labelStyle,
        span(
          flexDirection.row,
          gap := "2px",
          label,
          if required then span(cls := "mp-field-required", " *") else emptyNode
        )
      ),
      div(
        cls := "mp-lookup-row",
        L.input(
          cls := "mp-input",
          value <-- ctl.query.signal,
          L.placeholder := placeholder,
          onInput.mapToValue.runWith(v => ctl.input(v))
        ),
        child <-- ctl.status.map({ st =>
          button(
            cls      := "mp-btn mp-btn-ghost mp-btn-sm mp-lookup-btn",
            disabled := (st == Status.Searching),
            onClick.run(ctl.search),
            Icons(Icon.Search, 14),
            span(child.text <-- i18n.t("company-lookup-button"))
          )
        })
      ),
      child <-- error
        .combineLatest(ctl.status)
        .map({
          case (Some(msg), _) => span(cls := "mp-field-error", msg)
          case (None, st)     => statusLine(i18n, st)
        })
    )
end CompanyLookup
