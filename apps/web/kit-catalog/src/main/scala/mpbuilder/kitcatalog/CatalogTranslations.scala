package mpbuilder.kitcatalog

import kyo.*
import mpbuilder.ui.kit.i18n.AppI18n

/** Copy of the sample fields. The catalog's own text is for developers and in English only. */
object CatalogTranslations:

  val en: Locale = Locale("en")
  val cs: Locale = Locale("cs")

  private val english =
    """name = Full name
      |name-placeholder = Jana Nováková
      |email = E-mail
      |email-placeholder = jana@example.com
      |email-help = We send the invoice here
      |email-tooltip = Only for this order. We never share it.
      |email-taken = { $email } already has an account
      |phone = Phone
      |website = Website
      |discount = Discount code
      |note = Note on the label
      |ico = Company number
      |ico-found = Company found: { $name }
      |ico-inactive = The company is no longer active
      |order-number = Order number
      |save = Save
      |saving = Saving…
      |saved = Submitted: { $value }
      |reset = Reset
      |""".stripMargin

  private val czech =
    """name = Celé jméno
      |name-placeholder = Jana Nováková
      |email = E-mail
      |email-placeholder = jana@example.com
      |email-help = Sem pošleme fakturu
      |email-tooltip = Jen pro tuto objednávku. Nikomu ho nepředáváme.
      |email-taken = { $email } už má účet
      |phone = Telefon
      |website = Web
      |discount = Slevový kód
      |note = Poznámka na štítek
      |ico = IČO
      |ico-found = Firma nalezena: { $name }
      |ico-inactive = Firma již není aktivní
      |order-number = Číslo objednávky
      |save = Uložit
      |saving = Ukládám…
      |saved = Odesláno: { $value }
      |reset = Obnovit
      |""".stripMargin

  def init(initial: Locale): AppI18n[Locale] < Sync =
    AppI18n.init(Dict(en -> english, cs -> czech), initial, identity[Locale])
