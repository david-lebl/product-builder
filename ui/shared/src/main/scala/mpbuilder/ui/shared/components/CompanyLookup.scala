package mpbuilder.ui.shared.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import kyo.{Signal as _, Var as _, *}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.customers.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.kit.components.*
import mpbuilder.shared.Language

/** IČO / DIČ field with company registry (ARES) autofill, shared by the storefront checkout and the backoffice
  * customer forms.
  *
  * The user types an IČO (or a legal-entity DIČ); once it is complete and valid the lookup runs by itself (the
  * button retries or forces it). A hit calls `onFound`, which pre-fills the form — the filled fields stay editable,
  * since the invoicing address or name formatting may legitimately differ from the registry. The lookup is
  * advisory: a miss or a registry outage only shows a hint and the form can be completed by hand.
  */
object CompanyLookup:

  enum Status:
    case Idle
    case Searching
    case Found(company: RegisteredCompany)
    case Failed(error: CompanyLookupError)

  /** Looks a company up by the user's query (an IČO or a DIČ). */
  type Lookup = String => RegisteredCompany < (Async & Abort[CompanyLookupError])

  final class Controller private[CompanyLookup] (
      /** The IČO field's text. */
      val query: Ref[String],
      val status: Ref[Status],
      lookup: Lookup,
      onFound: RegisteredCompany => Unit < Async
  ):
    private def complete(raw: String): Boolean =
      val s = CzechBusinessIds.compact(raw)
      s.matches("[0-9]{8}") || s.matches("CZ[0-9]{8}")

    /** Keeps what the user typed, clears a result that no longer matches, and looks the company up as soon as a
      * complete IČO / DIČ is typed (an invalid check digit is reported straight away).
      */
    def input(raw: String): Unit < Async =
      for
        _      <- query.set(raw)
        status <- status.get
        parsed = CompanyRegistry.parseQuery(raw)
        _ <- status match
          case Status.Searching                                                                 => Kyo.unit
          case Status.Found(c) if parsed.toOption.exists(_.value == c.registrationNumber.value) => Kyo.unit
          case _                                                                                =>
            if !complete(raw) then this.status.set(Status.Idle)
            else
              parsed match
                case Right(_)  => search
                case Left(err) => this.status.set(Status.Failed(err))
      yield ()

    /** Looks the current query up (the "Load from ARES" button). */
    def search: Unit < Async =
      query.get.flatMap { raw =>
        CompanyRegistry.parseQuery(raw) match
          case Left(err)  => status.set(Status.Failed(err))
          case Right(ico) =>
            status.set(Status.Searching).andThen(Abort.run[CompanyLookupError](lookup(ico.value))).flatMap {
              case Result.Success(company) => status.set(Status.Found(company)).andThen(onFound(company))
              case Result.Failure(err)     => status.set(Status.Failed(err))
              case Result.Panic(ex)        =>
                status.set(
                  Status.Failed(CompanyLookupError.RegistryUnavailable(Option(ex.getMessage).getOrElse("error")))
                )
            }
      }

    /** Replaces the field's text without a lookup (prefill from an account, form reset). */
    def reset(value: String = ""): Unit < Sync =
      query.set(value).andThen(status.set(Status.Idle))
  end Controller

  object Controller:
    def init(lookup: Lookup, onFound: RegisteredCompany => Unit < Async, initial: String = ""): Controller < Sync =
      for
        q <- Ref.init(initial)
        s <- Ref.init[Status](Status.Idle)
      yield new Controller(q, s, lookup, onFound)

    /** A controller over an existing query ref. */
    def over(query: Ref[String], lookup: Lookup, onFound: RegisteredCompany => Unit < Async): Controller < Sync =
      Ref.init[Status](Status.Idle).map(s => new Controller(query, s, lookup, onFound))

  /** The status line under the field (localised). */
  def statusLine(i18n: AppI18n[Language], status: Status): UI =
    def line(icon: Icon, color: String, text: Signal[String]): UI =
      div(
        cls := "mp-lookup-status",
        flexDirection.row,
        alignItems := "center",
        gap        := "6px",
        fontSize   := "12.5px",
        L.color    := color,
        Icons(icon, 14),
        span(text)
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
      label: UI,
      placeholder: String = "27074358",
      required: Boolean = false,
      error: Signal[Option[String]] = Val(None)
  ): UI =
    div(
      cls := "mp-field mp-lookup-field",
      L.label(
        cls := "mp-label",
        span(
          flexDirection.row,
          gap := "2px",
          label,
          if required then span(cls := "mp-field-required", " *") else UI.empty
        )
      ),
      div(
        cls := "mp-lookup-row",
        input(
          cls := "mp-input",
          bindValue(ctl.query),
          L.placeholder.bind(placeholder),
          onInput.mapToValue.runWith(v => ctl.input(v))
        ),
        ctl.status.render { st =>
          button(
            cls := "mp-btn mp-btn-ghost mp-btn-sm mp-lookup-btn",
            disabled.bind(st == Status.Searching),
            onClick.run(ctl.search),
            Icons(Icon.Search, 14),
            span(i18n.t("company-lookup-button"))
          )
        }
      ),
      error.combineLatest(ctl.status).render {
        case (Some(msg), _) => span(cls := "mp-field-error", msg)
        case (None, st)     => statusLine(i18n, st)
      }
    )
end CompanyLookup
