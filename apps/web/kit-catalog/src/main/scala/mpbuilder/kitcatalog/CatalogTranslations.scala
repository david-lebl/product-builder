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
      |password = Password
      |password-new = New password
      |password-help = At least 12 characters
      |search = Search orders
      |note-help = For the printer
      |width = Width
      |quantity = Quantity
      |price = Price
      |adjustment = Price adjustment
      |paper = Paper
      |paper-matte = Matte
      |paper-gloss = Gloss
      |paper-recycled = Recycled
      |paper-choose = Choose a paper
      |newsletter = Send me news
      |newsletter-help = About once a month
      |terms = I agree with the terms
      |folding = Folding
      |street = Street
      |city = City
      |postal-code = Postal code
      |section-contact = Contact
      |section-address = Address
      |section-address-note = Where we deliver the order.
      |cart = Cart
      |more = More
      |view = View
      |view-grid = Grid
      |view-list = List
      |favourite = Favourite
      |delete = Delete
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
      |password = Heslo
      |password-new = Nové heslo
      |password-help = Alespoň 12 znaků
      |search = Hledat objednávky
      |note-help = Pro tiskaře
      |width = Šířka
      |quantity = Množství
      |price = Cena
      |adjustment = Úprava ceny
      |paper = Papír
      |paper-matte = Matný
      |paper-gloss = Lesklý
      |paper-recycled = Recyklovaný
      |paper-choose = Vyberte papír
      |newsletter = Posílejte mi novinky
      |newsletter-help = Asi jednou měsíčně
      |terms = Souhlasím s podmínkami
      |folding = Skládání
      |street = Ulice
      |city = Město
      |postal-code = PSČ
      |section-contact = Kontakt
      |section-address = Adresa
      |section-address-note = Kam objednávku doručíme.
      |cart = Košík
      |more = Více
      |view = Zobrazení
      |view-grid = Mřížka
      |view-list = Seznam
      |favourite = Oblíbené
      |delete = Smazat
      |save = Uložit
      |saving = Ukládám…
      |saved = Odesláno: { $value }
      |reset = Obnovit
      |""".stripMargin

  def init(initial: Locale): AppI18n[Locale] < Sync =
    AppI18n.init(Dict(en -> english, cs -> czech), initial, identity[Locale])
