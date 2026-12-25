package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.TextField
import mpbuilder.ui.kit.form.{Field, FieldIssue, Rule}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.shared.form.DomainRules
import zio.*

/** The fields of one address, all required. `id` prefixes their DOM ids (`checkout-billing-street`). */
final class AddressFields(id: String):

  val street: Field[String, NonEmptyString]     = Field(s"$id-street", "", DomainRules.nonEmpty)
  val city: Field[String, NonEmptyString]       = Field(s"$id-city", "", DomainRules.nonEmpty)
  val postalCode: Field[String, NonEmptyString] = Field(s"$id-postal", "", DomainRules.nonEmpty)

  /** Country code, upper-cased. */
  val country: Field[String, NonEmptyString] =
    Field(s"$id-country", "CZ", Rule.trimmed.map(_.toUpperCase).andThen(DomainRules.nonEmpty))

  val fields: Seq[Field[String, NonEmptyString]] = Seq(street, city, postalCode, country)

  def result: Either[FieldIssue, Address] =
    for
      s <- street.result
      c <- city.result
      p <- postalCode.result
      k <- country.result
    yield Address(s, c, p, k)

  /** Replaces the whole address, showing no issues. */
  def fill(address: Address): UIO[Unit] =
    street.reset(address.street.value) *> city.reset(address.city.value) *>
      postalCode.reset(address.postalCode.value) *> country.reset(address.countryCode.value)

  /** Empties the address, keeping the country. */
  def clear: UIO[Unit] = ZIO.foreachDiscard(Seq(street, city, postalCode))(_.reset(""))

  /** @param purpose the browser's autofill section: `billing` or `shipping` */
  def ui(purpose: String, example: (String, String, String))(using i18n: AppI18n[?]): HtmlElement =
    def input(field: Field[String, ?], labelKey: String, hint: String, autofill: String): HtmlElement =
      TextField(field).label(i18n.t(labelKey)).required.placeholder(hint).autoComplete(s"$purpose $autofill").ui
    div(
      cls := "mp-field-row",
      input(street, "address-street", example._1, "street-address"),
      input(city, "address-city", example._2, "address-level2"),
      input(postalCode, "address-postal", example._3, "postal-code"),
      input(country, "address-country", "CZ", "country")
    )
