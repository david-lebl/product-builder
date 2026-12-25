package mpbuilder.ui.storefront

import kyo.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{FormLayout, Prop, TextField}
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.form.DomainRules

/** The fields of one postal address: billing and shipping at checkout, the saved addresses of an account. */
final class AddressFields private (
    val street: FormField[String, NonEmptyString],
    val city: FormField[String, NonEmptyString],
    val postalCode: FormField[String, NonEmptyString],
    val country: FormField[String, NonEmptyString]
):
  val all: Seq[FormField[?, ?]] = Seq(street, city, postalCode, country)

  def valid: Address < (Sync & Abort[FormInvalid]) =
    for
      s <- street.valid
      c <- city.valid
      p <- postalCode.valid
      k <- country.valid
    yield Address(s, c, p, k)

  def load(a: Address): Unit < Sync =
    for
      _ <- street.load(a.street.value)
      _ <- city.load(a.city.value)
      _ <- postalCode.load(a.postalCode.value)
      _ <- country.load(a.countryCode.value)
    yield ()

  /** Empties the fields for another address; the country stays. */
  def clear: Unit < Sync = Kyo.foreachDiscard(Seq(street, city, postalCode))(_.load(""))

  /** Label of each field, for an `ErrorSummary`. `prefix` tells two addresses of one form apart. */
  def labels(prefix: Prop[String])(using i18n: AppI18n[Language]): Seq[(FormField[?, ?], Prop[String])] =
    def named(key: String): Signal[String] = prefix match
      case text: String    => i18n.t(key).map(label => s"$text: $label")
      case text: Signal[?] => text.asInstanceOf[Signal[String]].combineLatest(i18n.t(key)).map((p, l) => s"$p: $l")
    all.zip(AddressFields.LabelKeys).map((field, key) => field -> named(key))

  /** @param autofill the browser's autofill section, `billing` or `shipping`. */
  def ui(autofill: String)(using i18n: AppI18n[Language]): UI =
    def field(f: FormField[String, NonEmptyString], key: String, token: String, example: String): UI =
      TextField(f, i18n.t(key)).required.placeholder(example).autocomplete(s"$autofill $token").ui
    FormLayout.row(
      FormLayout.cell(2)(field(street, "checkout-street", "street-address", "Vodičkova 12")),
      FormLayout.cell(2)(field(city, "checkout-city", "address-level2", "Praha")),
      FormLayout.cell(1)(field(postalCode, "checkout-postal", "postal-code", "11000")),
      FormLayout.cell(1)(field(country, "checkout-country", "country", "CZ"))
    )
end AddressFields

object AddressFields:

  private val LabelKeys = Seq("checkout-street", "checkout-city", "checkout-postal", "checkout-country")

  /** ISO country code, in upper case. */
  private val countryCode: Rule[String, NonEmptyString] =
    Rule.required
      .to(Rule.matching("[A-Za-z]{2}", FieldIssue.App("address-country-invalid")))
      .to(code => Result.succeed(NonEmptyString.unsafe(code.toUpperCase)))

  /** @param id prefix of the inputs' ids, unique on the page. */
  def init(id: String, active: Signal[Boolean] = Signal.initConst(true)): AddressFields < Sync =
    for
      street  <- FormField.text(s"$id-street", DomainRules.nonEmpty, active = active)
      city    <- FormField.text(s"$id-city", DomainRules.nonEmpty, active = active)
      postal  <- FormField.text(s"$id-postal", DomainRules.nonEmpty, active = active)
      country <- FormField.text(s"$id-country", countryCode, "CZ", active)
    yield new AddressFields(street, city, postal, country)
