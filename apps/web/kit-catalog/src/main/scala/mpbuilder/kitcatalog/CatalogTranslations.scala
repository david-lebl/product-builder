package mpbuilder.kitcatalog

import mpbuilder.ui.kit.i18n.{AppI18n, Locale}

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
      |all = All
      |terms-agree = I agree with the
      |terms = terms and conditions
      |same-address = Deliver to the billing address
      |same-address-help = Untick it to enter another one
      |express = Express production
      |express-help = Ready one day earlier, for 20 % more
      |delivery = Delivery
      |courier = Courier
      |courier-note = Tomorrow between 8 and 17
      |pickup = Pick up in the shop
      |pickup-note = Today from 15:00
      |box = Parcel box
      |box-note = Full now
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
      |all = Vše
      |terms-agree = Souhlasím s
      |terms = obchodními podmínkami
      |same-address = Doručit na fakturační adresu
      |same-address-help = Pro jinou adresu zrušte zaškrtnutí
      |express = Expresní výroba
      |express-help = Hotovo o den dříve, o 20 % dražší
      |delivery = Doprava
      |courier = Kurýr
      |courier-note = Zítra mezi 8. a 17. hodinou
      |pickup = Vyzvednutí na prodejně
      |pickup-note = Dnes od 15:00
      |box = Výdejní box
      |box-note = Teď je plný
      |""".stripMargin

  def make(initial: Locale): AppI18n[Locale] =
    AppI18n.make(Map(en -> english, cs -> czech), initial, identity[Locale])
