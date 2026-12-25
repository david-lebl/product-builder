package mpbuilder.ui.shared.components

import kyo.*
import mpbuilder.customers.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.SignalOps.mapDistinct
import mpbuilder.ui.kit.form.{FieldIssue, FieldPort}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.task.Loaders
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

  enum Status derives CanEqual:
    case Idle
    case Searching
    case Found(company: RegisteredCompany)
    case Failed(error: CompanyLookupError)

  /** Looks a company up by the user's query (an IČO or a DIČ). */
  type Lookup = String => RegisteredCompany < (Async & Abort[CompanyLookupError])

  /** Lookup over the IČO field `source`, which the form owns. Bind the form's input to [[port]]. */
  final class Controller private[CompanyLookup] (
      source: FieldPort[String],
      val status: SignalRef[Status],
      loaders: Loaders,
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
        _    <- source.edit(raw)
        last <- status.get
        parsed = CompanyRegistry.parseQuery(raw)
        _ <- last match
          case Status.Found(c) if parsed.toOption.exists(_.value == c.registrationNumber.value) => Kyo.unit
          case _                                                                                =>
            if !complete(raw) then status.set(Status.Idle) else start(raw)
      yield ()

    /** Looks the current text up (the "Load from ARES" button). */
    def search: Unit < Async = source.raw.current.map(start)

    /** Starts the lookup in the background. */
    private def start(raw: String): Unit < Sync =
      CompanyRegistry.parseQuery(raw) match
        case Left(err)  => status.set(Status.Failed(err))
        case Right(ico) =>
          status
            .set(Status.Searching)
            .andThen(loaders.spawn {
              Abort.run[CompanyLookupError](lookup(ico.value)).map { result =>
                // The answer to a text the user has changed meanwhile must not fill the form.
                source.raw.current.map { now =>
                  if !CompanyRegistry.parseQuery(now).toOption.exists(_.value == ico.value) then Kyo.unit
                  else
                    result match
                      case Result.Success(company) => status.set(Status.Found(company)).andThen(onFound(company))
                      case Result.Failure(err)     => status.set(Status.Failed(err))
                      case Result.Panic(ex)        =>
                        status.set(Status.Failed(CompanyLookupError.RegistryUnavailable(ex.toString)))
                }
              }
            })

    /** Forgets the last result, after the form replaced the text itself (prefill from an account, form reset). */
    def reset: Unit < Sync = status.set(Status.Idle)

    /** The IČO field whose edits also start the lookup. */
    val port: FieldPort[String] =
      FieldPort.of(
        source.id,
        source.raw,
        input,
        issue = source.issue.combineLatest(status).map {
          case (None, Status.Failed(_: CompanyLookupError.InvalidIdentifier)) =>
            Some(FieldIssue.App("company-lookup-invalid"))
          case (own, _) => own
        },
        onBlur = source.blur
      )
  end Controller

  object Controller:
    def over(source: FieldPort[String], loaders: Loaders)(
        lookup: Lookup,
        onFound: RegisteredCompany => Unit < Async
    ): Controller < Sync =
      Signal.initRef[Status](Status.Idle).map(new Controller(source, _, loaders, lookup, onFound))

  /** What the lookup found, under the field; `None` leaves the hint. An invalid IČO is the field's issue. */
  private def message(i18n: AppI18n[Language], status: Status): Option[FieldMessage] =
    def says(tone: MessageTone, key: String, args: I18n.Args = Dict.empty) = Some(FieldMessage(tone, i18n.t(key, args)))
    status match
      case Status.Idle                 => None
      case Status.Searching            => says(MessageTone.Info, "company-lookup-searching")
      case Status.Found(c) if c.active =>
        says(MessageTone.Success, "company-lookup-found", Dict("name" -> c.legalName.value))
      case Status.Found(c) =>
        says(MessageTone.Warning, "company-lookup-found-inactive", Dict("name" -> c.legalName.value))
      case Status.Failed(err) =>
        err match
          case CompanyLookupError.NotFound(ico) =>
            says(MessageTone.Warning, "company-lookup-not-found", Dict("ico" -> ico))
          case _: CompanyLookupError.InvalidIdentifier   => None
          case _: CompanyLookupError.NotResolvable       => says(MessageTone.Warning, "company-lookup-person-dic")
          case _: CompanyLookupError.RegistryUnavailable => says(MessageTone.Warning, "company-lookup-unavailable")

  /** The IČO input with its "Load from ARES" button; the result of the lookup shows under it. */
  def field(
      i18n: AppI18n[Language],
      ctl: Controller,
      label: Prop[String],
      placeholder: String = "27074358",
      required: Boolean = false
  ): UI =
    given AppI18n[Language] = i18n
    val searching           = ctl.status.mapDistinct(_ == Status.Searching)
    val base                = TextField(ctl.port, label)
      .placeholder(placeholder)
      .help(i18n.t("company-lookup-hint"))
      .message(ctl.status.map(message(i18n, _)))
      .action(
        Button(i18n.t("company-lookup-button")).ghost.extraSmall
          .icon(Icon.Search)
          .iconOnPhone
          .busy(searching)
          .onClick(ctl.search)
          .ui
      )
    (if required then base.required else base).ui
end CompanyLookup
