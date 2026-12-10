package mpbuilder.ui.shared.components

import kyo.*
import mpbuilder.ui.shared.KyoOps.*
import kyo.UI.*
import kyo.Style.*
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
      val query: SignalRef[String],
      val status: SignalRef[Status],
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
        q <- Signal.initRef(initial)
        s <- Signal.initRef[Status](Status.Idle)
      yield new Controller(q, s, lookup, onFound)

    /** A controller over an existing query ref. */
    def over(query: SignalRef[String], lookup: Lookup, onFound: RegisteredCompany => Unit < Async): Controller < Sync =
      Signal.initRef[Status](Status.Idle).map(s => new Controller(query, s, lookup, onFound))

  /** The status line under the field (localised). */
  def statusLine(i18n: AppI18n[Language], status: Status): UI =
    def line(icon: Icon, color: Style.Color, text: Signal[String]): UI =
      div
        .cssClass("mp-lookup-status")
        .style(Style.row.align(Alignment.center).gap(6.px).fontSize(12.5.px).color(color))(
          Icons(icon, 14),
          span(text)
        )
    status match
      case Status.Idle                 => line(Icon.Info, inkMuted, i18n.t("company-lookup-hint"))
      case Status.Searching            => line(Icon.Search, inkSecondary, i18n.t("company-lookup-searching"))
      case Status.Found(c) if c.active =>
        line(Icon.CheckCircle, emeraldInk, i18n.t("company-lookup-found", Dict("name" -> c.legalName.value)))
      case Status.Found(c) =>
        line(Icon.AlertTriangle, amberInk, i18n.t("company-lookup-found-inactive", Dict("name" -> c.legalName.value)))
      case Status.Failed(err) =>
        err match
          case CompanyLookupError.NotFound(ico) =>
            line(Icon.AlertTriangle, amberInk, i18n.t("company-lookup-not-found", Dict("ico" -> ico)))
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
      error: Signal[Option[String]] = Signal.initConst(None)
  ): UI =
    div.cssClass("mp-field mp-lookup-field")(
      UI.label.style(labelStyle)(
        span.style(Style.row.gap(2.px))(
          label,
          if required then span(" *").cssClass("mp-field-required") else UI.empty
        )
      ),
      div.cssClass("mp-lookup-row")(
        input
          .cssClass("mp-input")
          .value(ctl.query)
          .placeholder(placeholder)
          .onInput(v => ctl.input(v)),
        ctl.status.render { st =>
          button
            .cssClass("mp-btn mp-btn-ghost mp-btn-sm mp-lookup-btn")
            .disabled(st == Status.Searching)
            .onClick(ctl.search)(Icons(Icon.Search, 14), span(i18n.t("company-lookup-button")))
        }
      ),
      error.combineLatest(ctl.status).render {
        case (Some(msg), _) => span(msg).cssClass("mp-field-error")
        case (None, st)     => statusLine(i18n, st)
      }
    )
end CompanyLookup
