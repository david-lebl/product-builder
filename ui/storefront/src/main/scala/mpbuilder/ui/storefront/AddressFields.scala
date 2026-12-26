package mpbuilder.ui.storefront

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{FormLayout, Live, TextField}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.form.DomainRules

/** The fields of one postal address: billing and shipping at checkout, the saved addresses of an account.
  *
  * @param id
  *   prefix of the inputs' ids, unique on the page
  */
final class AddressFields(id: String, active: Signal[Boolean] = Val(true)):

  val street: FormField[String, NonEmptyString] =
    FormField.text(s"$id-street", DomainRules.nonEmpty, active = active)
  val city: FormField[String, NonEmptyString] =
    FormField.text(s"$id-city", DomainRules.nonEmpty, active = active)
  val postalCode: FormField[String, NonEmptyString] =
    FormField.text(s"$id-postal", DomainRules.nonEmpty, active = active)
  val country: FormField[String, NonEmptyString] =
    FormField.text(s"$id-country", AddressFields.countryCode, "CZ", active)

  val all: Seq[FormField[?, ?]] = Seq(street, city, postalCode, country)

  def valid: IO[FormInvalid, Address] =
    for
      s <- street.valid
      c <- city.valid
      p <- postalCode.valid
      k <- country.valid
    yield Address(s, c, p, k)

  def load(a: Address): UIO[Unit] =
    street.load(a.street.value) *> city.load(a.city.value) *>
      postalCode.load(a.postalCode.value) *> country.load(a.countryCode.value)

  /** Empties the fields for another address; the country stays. */
  def clear: UIO[Unit] = ZIO.foreachDiscard(Seq(street, city, postalCode))(_.load(""))

  /** Label of each field, for an `ErrorSummary`. `prefix` tells two addresses of one form apart. */
  def labels(prefix: Signal[String])(using i18n: AppI18n[Language]): Seq[(FormField[?, ?], Live[String])] =
    all.zip(AddressFields.LabelKeys).map { (field, key) =>
      field -> prefix.combineLatest(i18n.t(key)).map((address, label) => s"$address: $label")
    }

  /** @param autofill
    *   the browser's autofill section, `billing` or `shipping`
    */
  def view(autofill: String)(using i18n: AppI18n[Language]): HtmlElement =
    def field(f: FormField[String, NonEmptyString], key: String, token: String, example: String) =
      TextField(f, i18n.t(key))(_.required, _.placeholder := example, autoComplete := s"$autofill $token")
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
      .to(code => Right(NonEmptyString.unsafe(code.toUpperCase)))
