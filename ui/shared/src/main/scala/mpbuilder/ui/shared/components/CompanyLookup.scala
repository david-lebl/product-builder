package mpbuilder.ui.shared.components

import com.raquo.laminar.api.L.{*, given}
import cats.effect.IO
import cats.data.EitherT
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.customers.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.{FieldIssue, FieldPort}
import mpbuilder.ui.kit.i18n.AppI18n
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
  type Lookup = String => EitherT[IO, CompanyLookupError, RegisteredCompany]

  /** Lookup over the IČO field `source`, which the form owns. Bind the form's input to [[port]]. */
  final class Controller private[CompanyLookup] (
      source: FieldPort[String],
      lookup: Lookup,
      onFound: RegisteredCompany => IO[Unit]
  ):
    val status: Ref[Status] = Ref.make(Status.Idle)

    private def complete(raw: String): Boolean =
      val s = CzechBusinessIds.compact(raw)
      s.matches("[0-9]{8}") || s.matches("CZ[0-9]{8}")

    /** Keeps what the user typed, clears a result that no longer matches, and looks the company up as soon as a
      * complete IČO / DIČ is typed (an invalid check digit is reported straight away).
      */
    def input(raw: String): IO[Unit] =
      for
        _    <- IO(source.edit(raw))
        last <- status.get
        parsed = CompanyRegistry.parseQuery(raw)
        _ <- last match
          case Status.Found(c) if parsed.toOption.exists(_.value == c.registrationNumber.value) => IO.unit
          case _ => if complete(raw) then start(raw) else status.set(Status.Idle)
      yield ()

    /** Looks the current text up (the "Load from ARES" button). */
    def search: IO[Unit] = source.raw.current.flatMap(start)

    private def start(raw: String): IO[Unit] =
      CompanyRegistry.parseQuery(raw) match
        case Left(err)  => status.set(Status.Failed(err))
        case Right(ico) =>
          status.set(Status.Searching) *> lookup(ico.value).value.attempt.flatMap { result =>
            source.raw.current.flatMap { now =>
              // The answer to a text the user has changed meanwhile must not fill the form.
              if !CompanyRegistry.parseQuery(now).toOption.exists(_.value == ico.value) then IO.unit
              else
                result match
                  case Right(Right(company)) => status.set(Status.Found(company)) *> onFound(company)
                  case Right(Left(err))      => status.set(Status.Failed(err))
                  case Left(ex)              =>
                    status.set(Status.Failed(CompanyLookupError.RegistryUnavailable(ex.toString)))
            }
          }

    /** Forgets the last result, after the form replaced the text itself (prefill from an account, form reset). */
    def reset: IO[Unit] = status.set(Status.Idle)

    /** The IČO field whose edits also start the lookup. */
    val port: FieldPort[String] =
      FieldPort.of(
        source.id,
        source.raw,
        issue = source.issue.combineLatest(status).map {
          case (None, Status.Failed(_: CompanyLookupError.InvalidIdentifier)) =>
            Some(FieldIssue.App("company-lookup-invalid"))
          case (own, _) => own
        },
        onBlur = source.blur
      )(input)
  end Controller

  object Controller:
    def over(source: FieldPort[String])(lookup: Lookup, onFound: RegisteredCompany => IO[Unit]): Controller =
      new Controller(source, lookup, onFound)

  /** What the lookup found, under the field; `None` leaves the hint. An invalid IČO is the field's issue. */
  private def message(i18n: AppI18n[Language], status: Status): Option[FieldMessage] =
    def says(tone: MessageTone, key: String, args: Map[String, String] = Map.empty) =
      Some(FieldMessage(tone, i18n.t(key, args)))
    status match
      case Status.Idle                 => None
      case Status.Searching            => says(MessageTone.Info, "company-lookup-searching")
      case Status.Found(c) if c.active =>
        says(MessageTone.Success, "company-lookup-found", Map("name" -> c.legalName.value))
      case Status.Found(c) =>
        says(MessageTone.Warning, "company-lookup-found-inactive", Map("name" -> c.legalName.value))
      case Status.Failed(err) =>
        err match
          case CompanyLookupError.NotFound(ico) =>
            says(MessageTone.Warning, "company-lookup-not-found", Map("ico" -> ico))
          case _: CompanyLookupError.InvalidIdentifier   => None
          case _: CompanyLookupError.NotResolvable       => says(MessageTone.Warning, "company-lookup-person-dic")
          case _: CompanyLookupError.RegistryUnavailable => says(MessageTone.Warning, "company-lookup-unavailable")

  /** The IČO input with its "Load from ARES" button; the result of the lookup shows under it. */
  def field(ctl: Controller, label: Live[String])(mods: KitMod[TextField.Options]*)(using
      i18n: AppI18n[Language]
  ): HtmlElement =
    val standard: Seq[KitMod[TextField.Options]] = Seq(
      _.placeholder := "27074358",
      _.help <-- i18n.t("company-lookup-hint"),
      _.message <-- ctl.status.signal.map(message(i18n, _)),
      _.action(
        Button(i18n.t("company-lookup-button"))(
          _.ghost,
          _.extraSmall,
          _.icon := Icon.Search,
          _.iconOnPhone,
          _.busy <-- ctl.status.mapDistinct(_ == Status.Searching),
          onClick.run(ctl.search)
        )
      )
    )
    TextField(ctl.port, label)((standard ++ mods)*)
end CompanyLookup
