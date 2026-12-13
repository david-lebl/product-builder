package mpbuilder.ui.storefront.i18n

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.shared.Language
import mpbuilder.ui.configurator.i18n.ConfiguratorTranslations
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.i18n.Languages

/** EN & CS Fluent keys of the storefront (`ui/storefront`): navigation, catalog, product detail, cart, checkout, account. */
object StorefrontTranslations:

  /** The storefront's runtime: shared + configurator + storefront bundles. */
  def init(initial: Language): IO[AppI18n[Language]] =
    Languages.init(initial, ConfiguratorTranslations.bundles, bundles)

  lazy val bundles: Map[Locale, String] = Map(Languages.enLocale -> enFtl, Languages.csLocale -> csFtl)

  val enFtl: String =
    """# Brand & Navigation
      |brand-tagline = Custom Print & Packaging
      |nav-catalog = Products
      |nav-builder = Configurator
      |nav-design-studio = Design Studio
      |nav-account = My Account
      |nav-admin = Staff Backoffice
      |nav-cart = Cart
      |nav-sign-in = Sign In
      |nav-sign-out = Sign Out
      |nav-menu = Menu
      |
      |# Hero & Catalog
      |catalog-hero-badge = Online Print Configurator
      |catalog-hero-title = Precision printing, instant live pricing.
      |catalog-hero-subtitle = Configure business cards, brochures, large-format banners, packaging, and promotional items with real press-sheet imposition and transparent B2B discounts.
      |catalog-hero-cta = Open Configurator
      |catalog-search-placeholder = Search products, formats, or materials...
      |catalog-filter-all = All Products
      |catalog-group-sheet = Sheet Print
      |catalog-group-largeformat = Large Format
      |catalog-group-bound = Bound & Books
      |catalog-group-specialty = Specialty & Packaging
      |catalog-group-promotional = Promotional
      |catalog-presets-count = { $count } presets
      |catalog-presets-one = 1 preset
      |catalog-presets-few = { $count } presets
      |catalog-parts-count = { $count } parts
      |catalog-parts-few = { $count } parts
      |catalog-results-count = { $count } products
      |catalog-hero-feat-pricing = Live pricing
      |catalog-hero-feat-imposition = Press-sheet imposition
      |catalog-hero-feat-b2b = B2B discounts
      |catalog-hero-browse = Browse products
      |catalog-btn-details = Details & Presets
      |catalog-btn-configure = Configure
      |catalog-empty-title = No matching products
      |catalog-empty-desc = Try clearing your search term or switching product categories.
      |catalog-clear-filters = Clear filters
      |
      |# Product Detail
      |detail-back = Back to Products
      |detail-presets-title = Popular Presets
      |detail-presets-subtitle = Popular starting points with live pricing — order one as is, or open it in the configurator and make it your own.
      |detail-custom-cta = Configure from Scratch
      |detail-quick-order = Quick Order
      |detail-add-cart = Add to Cart
      |detail-loading-price = Loading prices…
      |detail-components-label = Components
      |detail-starting-specs = Default Specs
      |detail-not-found-title = Product not found
      |detail-unavailable-title = Product temporarily unavailable
      |detail-feat-live-price = Live pricing
      |detail-feat-preflight = Free file check
      |detail-feat-design-online = Design online
      |detail-choose-preset = Choose a configuration
      |detail-no-presets = This product is configured individually — set every parameter in the configurator.
      |detail-dispatch-note = Standard production, dispatched in 3–5 business days. Express available in the configurator.
      |detail-design-studio-cta = Design it in Design Studio
      |detail-trust-price-title = Transparent pricing
      |detail-trust-price-desc = Live quotes from real press-sheet imposition
      |detail-trust-proof-title = Prepress check
      |detail-trust-proof-desc = Every file is preflighted before printing
      |detail-trust-ship-title = Fast dispatch
      |detail-trust-ship-desc = Economy, standard or express production
      |detail-trust-b2b-title = B2B discounts
      |detail-trust-b2b-desc = Agreement pricing for business accounts
      |detail-about-title = About this product
      |detail-bullet-materials = Choose from curated papers and substrates with professional finishes.
      |detail-bullet-artwork = Upload print-ready PDFs or design your artwork online in the Design Studio.
      |detail-bullet-imposition = Prices are calculated from the real sheet layout — no hidden surcharges.
      |detail-select = Select
      |detail-selected = Selected
      |detail-specs-title = Specifications
      |detail-spec-printing = Printing methods
      |detail-spec-bleed = Bleed
      |detail-how-title = How it works
      |detail-make-own-title = Make it your own
      |detail-configure-title = Configure your own
      |detail-configure-desc = Choose format, paper, colours, finishes and quantity — the price updates live with every change.
      |detail-configure-hint = The configurator opens pre-filled with “{ $preset }”.
      |detail-start-blank = Start blank instead
      |detail-studio-title = Design it online
      |detail-studio-desc = Lay out your artwork in the Design Studio in the exact print format — templates, photos and bleed guides included.
      |detail-from-price = From { $price }
      |detail-from-price-note = incl. VAT · final price follows your configuration
      |detail-quick-start-title = Quick start: ready-made presets
      |detail-quantity-label = Quantity
      |detail-quantity-reset = Reset to preset
      |detail-quick-start-desc = Not sure where to begin? Pick a popular configuration, set the quantity and order it right away.
      |detail-how-1 = Configure every parameter yourself — or start from a ready-made preset.
      |detail-how-2 = Upload your artwork or design it in the Design Studio.
      |detail-how-3 = We check your files and send a proof if needed.
      |detail-how-4 = Your order is printed, finished and dispatched.
      |studio-eyebrow = New · Design Studio
      |studio-title = No artwork? Design it right here.
      |studio-subtitle = Our online Design Studio lets you create business cards, flyers, posters, calendars and photo books in the browser — print-ready, with the exact format of your order.
      |studio-feat-templates = Ready-made templates
      |studio-feat-photos = Your own photos & text
      |studio-feat-bleed = Correct trim & bleed
      |studio-feat-preflight = Automatic print check
      |studio-open = Open Design Studio
      |catalog-hero-studio-cta = Design Studio
      |catalog-hero-feat-studio = Design online
      |
      |# Configurator
      |note-production-saved = Production instructions saved.
      |note-production-badge = Instructions attached
      |cfg-artwork-none-badge = No artwork yet — upload after order
      |cfg-artwork-uploaded-toast = Print artwork attached and checked
      |cfg-design-attached-toast = Your design was attached to this product
      |cfg-artwork-removed-toast = Draft artwork removed
      |cfg-artwork-link-copied = Artwork URL copied to clipboard
      |matrix-preset-subtitle = Compare volume breaks for “{ $preset }” — click any cell to pick quantity and speed.
      |matrix-speed-selected = Speed: { $speed }
      |cfg-added-toast = Added to your shopping cart
      |
      |# Cart Drawer
      |cart-title = Shopping Cart
      |cart-empty-title = Your cart is empty
      |cart-empty-desc = Configure a product or pick a preset from our catalog to get started.
      |cart-browse-cta = Browse Products
      |cart-copies = Copies / Sets
      |cart-remove = Remove
      |cart-edit = Edit
      |cart-copy = Copy as alternative
      |cart-add-artwork = Add artwork
      |cart-artwork-missing = Artwork missing
      |cart-line-updated-toast = Cart item updated
      |cart-clear = Clear Cart
      |cart-promo-label = Promo Code
      |cart-promo-placeholder = Enter code (e.g. SAVE10, FREESHIP)
      |cart-promo-apply = Apply
      |cart-promo-remove = Remove
      |cart-promo-try = Try demo codes:
      |cart-subtotal-net = Items Net
      |cart-promo-discount = Promo Discount
      |cart-tax = VAT
      |cart-total-gross = Total incl. VAT
      |cart-excl-vat-summary = { $amount } excl. VAT
      |cart-checkout-cta = Proceed to Checkout
      |
      |# Checkout
      |checkout-title = Checkout
      |checkout-back-catalog = Continue Shopping
      |checkout-quick-banner = Quick Single-Item Checkout — your shopping cart remains untouched.
      |checkout-step-contact = 1. Contact & Billing Details
      |checkout-login-title = Already have an account?
      |checkout-login-hint = Sign in and we'll fill in your contact and address details.
      |checkout-login-cta = Sign In
      |checkout-logged-in-as = Signed in as { $name } — details filled from your account.
      |checkout-step-delivery = 2. Delivery Method
      |checkout-step-payment = 3. Payment Method
      |checkout-step-note = 4. Promo & Order Notes
      |checkout-full-name = Full Name
      |checkout-email = Email Address
      |checkout-phone = Phone
      |checkout-company = Company Name
      |checkout-ico = Company Reg. No. (IČO)
      |checkout-dic = VAT ID (DIČ)
      |checkout-buyer-type = Buying as
      |checkout-buyer-person = Individual
      |checkout-buyer-company = Company
      |checkout-buyer-company-hint = Start with your IČO — we fill in the company name, VAT ID and registered address from ARES. You can edit everything afterwards.
      |company-id-invalid-ico = Invalid IČO (8 digits with a valid check digit).
      |company-id-invalid-dic = Invalid DIČ (CZ followed by 8–10 digits).
      |checkout-street = Street & Number
      |checkout-city = City
      |checkout-postal = Postal Code
      |checkout-country = Country Code
      |checkout-same-shipping = Shipping address same as billing
      |checkout-shipping-title = Shipping Address
      |checkout-ship-to = Ship to
      |checkout-ship-same-billing = Billing address
      |checkout-ship-same-billing-desc = Deliver to the billing address above
      |checkout-ship-new = Different address
      |checkout-ship-new-desc = Enter a one-off shipping address
      |checkout-free-badge = FREE
      |checkout-pickup-badge = Pickup
      |checkout-courier-badge = Courier
      |checkout-pay-qr = Bank Transfer / QR Payment
      |checkout-pay-qr-desc = Instant Czech SPD 1.0 QR code & IBAN instructions
      |checkout-pay-card = Payment Card
      |checkout-pay-card-desc = Online card payment
      |checkout-pay-invoice = Invoice on Account
      |checkout-pay-invoice-desc = Deferred B2B invoice payment
      |checkout-pay-invoice-days = Net { $days } days credit terms approved
      |checkout-note-placeholder = Delivery instructions, artwork notes, or PO reference...
      |checkout-summary-title = Order Summary
      |checkout-shipping = Shipping (net)
      |checkout-place-order = Place Order
      |checkout-placing = Placing Order...
      |checkout-validation-error = Please complete all required contact and address fields.
      |checkout-dock-toggle = Show order summary
      |checkout-dock-items-one = 1 item
      |checkout-dock-items-few = { $count } items
      |checkout-dock-items-many = { $count } items
      |checkout-dock-free-shipping = Free shipping
      |
      |# Order Confirmation
      |confirm-badge = Order Confirmed
      |confirm-title = Thank you for your order!
      |confirm-order-number = Order Number
      |confirm-status = Status
      |confirm-payment-title = Payment Instructions
      |confirm-iban = IBAN
      |confirm-bic = BIC / SWIFT
      |confirm-holder = Account Holder
      |confirm-vs = Variable Symbol
      |confirm-amount = Amount Due
      |confirm-qr-title = Scan to Pay (SPD 1.0)
      |confirm-qr-payload = QR Payment Payload
      |confirm-invoice-title = B2B Invoice Scheduled
      |confirm-invoice-desc = Your order is confirmed for production. An invoice (ref. { $ref }) is payable within { $days } days.
      |confirm-card-title = Online Card Payment
      |confirm-items-title = Ordered Items
      |confirm-btn-orders = View My Orders
      |confirm-btn-order-link = View Order
      |confirm-order-link-note = We have e-mailed you a private link to this order: use it to follow the order and upload print files, no account needed.
      |confirm-btn-new = Configure Another Product
      |
      |# Authentication Modal
      |auth-title = Sign In
      |auth-subtitle = Unlock your B2B pricing tier, custom volume curves, and invoice terms.
      |auth-tab-otp = Passwordless OTP
      |auth-tab-password = Email & Password
      |auth-id-type = Identifier Type
      |auth-id-email = Email
      |auth-id-ico = Company Reg. No. (IČO)
      |auth-id-dic = VAT ID (DIČ)
      |auth-id-placeholder = Enter Email, IČO (e.g. 12345601), or DIČ
      |auth-send-otp = Send 6-Digit Code
      |auth-otp-sent = We sent a 6-digit verification code to { $dest }.
      |auth-otp-code = 6-Digit Code
      |auth-otp-verify = Verify & Sign In
      |auth-otp-back = Change Identifier
      |auth-otp-demo-title = Static Demo OTP Inbox
      |auth-otp-demo-hint = Generated code: { $code }
      |auth-otp-demo-fill = Use Demo Code
      |auth-email-label = Email Address
      |auth-password-label = Password
      |auth-submit-password = Sign In
      |auth-demo-accounts = Quick Demo Accounts (password: demo1234)
      |auth-welcome-toast = Signed in as { $name }
      |auth-welcome-dropped-toast = Signed in as { $name }. Cart items priced in another currency could not be carried over ({ $count }).
      |auth-signed-out-toast = You have been signed out
      |
      |# Account & Order History
      |account-title = My Account
      |account-profile-title = Organization & Billing Profile
      |account-tier = Pricing Tier
      |account-payment-terms = Payment Terms
      |account-prepaid = Prepaid Only
      |account-net-invoice = Net { $days } Days (Limit: { $limit })
      |account-orders-title = Order History
      |account-orders-empty = You haven't placed any orders in this session yet.
      |account-orders-cta = Start Configuring
      |account-not-signed-in = Sign in to view your B2B profile and order history.
      |account-addresses-title = Billing & Delivery Addresses
      |account-edit-addresses = Edit Addresses
      |account-save-addresses = Save Addresses
      |account-cancel-edit = Cancel
      |account-billing-address = Billing Address
      |account-delivery-addresses = Delivery Addresses
      |account-default-badge = Default
      |account-set-default = Set as Default
      |account-add-delivery = + Add Delivery Address
      |account-remove-address = Remove
      |account-addresses-saved = Addresses updated successfully
      |account-view-payment = View Payment Options
      |account-payment-modal-title = Payment Options
      |account-artwork-title = Artwork & Preflight
      |account-artwork-reupload = Re-upload Corrected File (300 DPI CMYK)
      |account-artwork-reuploaded = Corrected artwork uploaded and sent for preflight!
      |account-artwork-uploaded = Print artwork uploaded and checked!
      |account-artwork-upload-prompt = Upload print artwork for { $component }
      |account-artwork-replace-prompt = Replace artwork for { $component }
      |account-artwork-locked = Artwork uploads locked — order has already been accepted
      |account-artwork-no-files = No artwork attached to this item yet.
      |account-close = Close
      |
      |# Guest order link
      |order-link-title = Order { $number }
      |order-link-loading = Loading your order…
      |order-link-private-title = Private order link
      |order-link-private-text = You opened this order from the link in your order e-mail. Here you can follow its progress, pay and upload print files. Anyone with the link can see the order — please do not share it.
      |order-link-invalid-title = This order link is not valid
      |order-link-invalid-text = Please open the order from the link in your latest order e-mail. If it still does not work, reply to that e-mail and we will help.
      |order-link-back = Continue shopping
      |order-link-failed = The order could not be loaded
      |order-link-details = Order details
      |order-link-contact = Contact
      |order-link-billing = Billing address
      |order-link-delivery = Delivery
      |order-link-pickup = Pickup at our shop
      |order-link-claim-guest-title = Have an existing account?
      |order-link-claim-guest-text = Sign in to link this order to your account and keep it in your order history.
      |order-link-claim-sign-in = Sign in to link order
      |order-link-claim-title = Link to your account
      |order-link-claim-text = Signed in as { $name } ({ $email }). Link this order to your account to manage it under My Account. This private link will stop working once linked.
      |order-link-claim-btn = Link to my account
      |order-link-linked-toast = Order { $number } linked to your account.
      |
      |# Footer
      |footer-static-note = Running 100% client-side with Laminar + modular Scala 3 backend sample runtime (no server required).
      |""".stripMargin

  val csFtl: String =
    """# Značka & Navigace
      |brand-tagline = Zakázkový tisk a obaly
      |nav-catalog = Produkty
      |nav-builder = Konfigurátor
      |nav-design-studio = Design Studio
      |nav-account = Můj účet
      |nav-admin = Administrace
      |nav-cart = Košík
      |nav-sign-in = Přihlásit se
      |nav-sign-out = Odhlásit se
      |nav-menu = Menu
      |
      |# Hero & Katalog
      |catalog-hero-badge = Online tiskový konfigurátor
      |catalog-hero-title = Precizní tisk, okamžitá kalkulace ceny.
      |catalog-hero-subtitle = Nakonfigurujte vizitky, brožury, velkoformátové bannery, obaly i reklamní předměty se skutečnou archovou montáží a transparentními B2B slevami.
      |catalog-hero-cta = Otevřít konfigurátor
      |catalog-search-placeholder = Hledat produkty, formáty nebo materiály...
      |catalog-filter-all = Všechny produkty
      |catalog-group-sheet = Archový tisk
      |catalog-group-largeformat = Velkoformát
      |catalog-group-bound = Vazby a brožury
      |catalog-group-specialty = Speciální a obaly
      |catalog-group-promotional = Reklamní předměty
      |catalog-presets-count = { $count } šablon
      |catalog-presets-one = 1 šablona
      |catalog-presets-few = { $count } šablony
      |catalog-parts-count = { $count } částí
      |catalog-parts-few = { $count } části
      |catalog-results-count = Produktů: { $count }
      |catalog-hero-feat-pricing = Živá kalkulace
      |catalog-hero-feat-imposition = Archová montáž
      |catalog-hero-feat-b2b = B2B slevy
      |catalog-hero-browse = Procházet produkty
      |catalog-btn-details = Detail a šablony
      |catalog-btn-configure = Konfigurovat
      |catalog-empty-title = Žádné odpovídající produkty
      |catalog-empty-desc = Zkuste upravit hledaný výraz nebo přepnout kategorii.
      |catalog-clear-filters = Vymazat filtry
      |
      |# Detail produktu
      |detail-back = Zpět na produkty
      |detail-presets-title = Oblíbené konfigurace
      |detail-presets-subtitle = Oblíbené výchozí konfigurace s živou cenou — objednejte je rovnou, nebo je v konfigurátoru upravte podle sebe.
      |detail-custom-cta = Konfigurovat od začátku
      |detail-quick-order = Rychlá objednávka
      |detail-add-cart = Přidat do košíku
      |detail-loading-price = Načítám ceny…
      |detail-components-label = Komponenty
      |detail-starting-specs = Výchozí specifikace
      |detail-not-found-title = Produkt nenalezen
      |detail-unavailable-title = Produkt je dočasně nedostupný
      |detail-feat-live-price = Živá cena
      |detail-feat-preflight = Kontrola dat zdarma
      |detail-feat-design-online = Návrh online
      |detail-choose-preset = Vyberte konfiguraci
      |detail-no-presets = Tento produkt se konfiguruje individuálně — nastavte všechny parametry v konfigurátoru.
      |detail-dispatch-note = Standardní výroba, expedice za 3–5 pracovních dní. Expres je k dispozici v konfigurátoru.
      |detail-design-studio-cta = Navrhnout v Design Studiu
      |detail-trust-price-title = Transparentní ceny
      |detail-trust-price-desc = Živá kalkulace ze skutečné archové montáže
      |detail-trust-proof-title = Předtisková kontrola
      |detail-trust-proof-desc = Každý soubor před tiskem zkontrolujeme
      |detail-trust-ship-title = Rychlá expedice
      |detail-trust-ship-desc = Ekonomická, standardní nebo expresní výroba
      |detail-trust-b2b-title = B2B slevy
      |detail-trust-b2b-desc = Smluvní ceny pro firemní účty
      |detail-about-title = O produktu
      |detail-bullet-materials = Vybírejte z ověřených papírů a materiálů s profesionálními úpravami.
      |detail-bullet-artwork = Nahrajte tiskové PDF, nebo si podklady navrhněte online v Design Studiu.
      |detail-bullet-imposition = Cena se počítá ze skutečného rozložení na archu — bez skrytých příplatků.
      |detail-select = Vybrat
      |detail-selected = Vybráno
      |detail-specs-title = Specifikace
      |detail-spec-printing = Tiskové technologie
      |detail-spec-bleed = Spadávka
      |detail-how-title = Jak to funguje
      |detail-make-own-title = Vytvořte si vlastní
      |detail-configure-title = Vlastní konfigurace
      |detail-configure-desc = Zvolte formát, papír, barevnost, úpravy a náklad — cena se přepočítá při každé změně.
      |detail-configure-hint = Konfigurátor se otevře s předvyplněnou konfigurací „{ $preset }“.
      |detail-start-blank = Začít od nuly
      |detail-studio-title = Navrhněte online
      |detail-studio-desc = Připravte si podklady v Design Studiu v přesném tiskovém formátu — se šablonami, fotkami i vodítky spadávky.
      |detail-from-price = Od { $price }
      |detail-from-price-note = vč. DPH · konečná cena podle vaší konfigurace
      |detail-quick-start-title = Rychlý start: připravené konfigurace
      |detail-quantity-label = Počet kusů
      |detail-quantity-reset = Vrátit výchozí
      |detail-quick-start-desc = Nevíte, jak začít? Vyberte oblíbenou konfiguraci, nastavte počet kusů a objednejte ji rovnou.
      |detail-how-1 = Nastavte si každý parametr sami — nebo začněte z připravené konfigurace.
      |detail-how-2 = Nahrajte podklady, nebo je navrhněte v Design Studiu.
      |detail-how-3 = Soubory zkontrolujeme a v případě potřeby pošleme náhled.
      |detail-how-4 = Zakázku vytiskneme, dokončíme a odešleme.
      |studio-eyebrow = Novinka · Design Studio
      |studio-title = Nemáte podklady? Navrhněte je přímo u nás.
      |studio-subtitle = V online Design Studiu vytvoříte vizitky, letáky, plakáty, kalendáře i fotoknihy přímo v prohlížeči — připravené k tisku a v přesném formátu vaší objednávky.
      |studio-feat-templates = Hotové šablony
      |studio-feat-photos = Vlastní fotky a texty
      |studio-feat-bleed = Správný ořez a spadávka
      |studio-feat-preflight = Automatická kontrola tisku
      |studio-open = Otevřít Design Studio
      |catalog-hero-studio-cta = Design Studio
      |catalog-hero-feat-studio = Návrh online
      |
      |# Konfigurátor
      |note-production-saved = Pokyny pro výrobu uloženy.
      |note-production-badge = Pokyny přiloženy
      |cfg-artwork-none-badge = Zatím bez tiskových dat — lze nahrát po objednání
      |cfg-artwork-uploaded-toast = Tisková data byla přiložena a zkontrolována
      |cfg-design-attached-toast = Váš návrh byl připojen k produktu
      |cfg-artwork-removed-toast = Rozpracovaný soubor odebrán
      |cfg-artwork-link-copied = Odkaz na soubor zkopírován do schránky
      |matrix-preset-subtitle = Porovnejte množstevní slevy pro „{ $preset }“ — kliknutím na buňku zvolíte náklad a rychlost.
      |matrix-speed-selected = Rychlost: { $speed }
      |cfg-added-toast = Položka byla přidána do košíku
      |
      |# Košík
      |cart-title = Nákupní košík
      |cart-empty-title = Váš košík je prázdný
      |cart-empty-desc = Nakonfigurujte produkt nebo vyberte šablonu z katalogu.
      |cart-browse-cta = Prohlédnout produkty
      |cart-copies = Počet sad
      |cart-remove = Odebrat
      |cart-edit = Upravit
      |cart-copy = Kopírovat jako variantu
      |cart-add-artwork = Přidat tisková data
      |cart-artwork-missing = Chybí tisková data
      |cart-line-updated-toast = Položka v košíku byla upravena
      |cart-clear = Vyprázdnit košík
      |cart-promo-label = Slevový kód
      |cart-promo-placeholder = Zadejte kód (např. SAVE10, FREESHIP)
      |cart-promo-apply = Použít
      |cart-promo-remove = Odebrat
      |cart-promo-try = Vyzkoušejte demo kódy:
      |cart-subtotal-net = Položky bez DPH
      |cart-promo-discount = Sleva (kód)
      |cart-tax = DPH
      |cart-total-gross = Celkem s DPH
      |cart-excl-vat-summary = { $amount } bez DPH
      |cart-checkout-cta = Přejít k pokladně
      |
      |# Pokladna
      |checkout-title = Dokončení objednávky
      |checkout-back-catalog = Pokračovat v nákupu
      |checkout-quick-banner = Rychlá objednávka jedné položky — váš košík zůstane zachován.
      |checkout-step-contact = 1. Kontaktní a fakturační údaje
      |checkout-login-title = Už u nás máte účet?
      |checkout-login-hint = Přihlaste se a kontaktní údaje i adresu vyplníme za vás.
      |checkout-login-cta = Přihlásit se
      |checkout-logged-in-as = Přihlášen(a) jako { $name } — údaje jsme vyplnili z vašeho účtu.
      |checkout-step-delivery = 2. Způsob doručení
      |checkout-step-payment = 3. Způsob platby
      |checkout-step-note = 4. Slevový kód a poznámka
      |checkout-full-name = Jméno a příjmení
      |checkout-email = E-mailová adresa
      |checkout-phone = Telefon
      |checkout-company = Název firmy
      |checkout-ico = IČO
      |checkout-dic = DIČ
      |checkout-buyer-type = Nakupuji jako
      |checkout-buyer-person = Soukromá osoba
      |checkout-buyer-company = Firma
      |checkout-buyer-company-hint = Začněte IČO — název firmy, DIČ a sídlo doplníme z ARES. Vše pak můžete upravit.
      |company-id-invalid-ico = Neplatné IČO (8 číslic s platnou kontrolní číslicí).
      |company-id-invalid-dic = Neplatné DIČ (CZ a 8–10 číslic).
      |checkout-street = Ulice a číslo popisné
      |checkout-city = Město
      |checkout-postal = PSČ
      |checkout-country = Kód země
      |checkout-same-shipping = Doručovací adresa je stejná jako fakturační
      |checkout-shipping-title = Doručovací adresa
      |checkout-ship-to = Doručit na
      |checkout-ship-same-billing = Fakturační adresa
      |checkout-ship-same-billing-desc = Doručit na fakturační adresu výše
      |checkout-ship-new = Jiná adresa
      |checkout-ship-new-desc = Zadat jednorázovou doručovací adresu
      |checkout-free-badge = ZDARMA
      |checkout-pickup-badge = Osobní odběr
      |checkout-courier-badge = Kurýr
      |checkout-pay-qr = Bankovní převod / QR platba
      |checkout-pay-qr-desc = Okamžitý QR kód (SPD 1.0) a platební údaje
      |checkout-pay-card = Platební karta
      |checkout-pay-card-desc = Online platba kartou
      |checkout-pay-invoice = Faktura se splatností
      |checkout-pay-invoice-desc = B2B platba na fakturu
      |checkout-pay-invoice-days = Schválená splatnost { $days } dní
      |checkout-note-placeholder = Pokyny pro dopravce, poznámka k datům nebo číslo objednávky...
      |checkout-summary-title = Shrnutí objednávky
      |checkout-shipping = Doprava (bez DPH)
      |checkout-place-order = Odeslat objednávku
      |checkout-placing = Odesílám objednávku...
      |checkout-validation-error = Vyplňte prosím všechna povinná kontaktní a adresní pole.
      |checkout-dock-toggle = Zobrazit shrnutí objednávky
      |checkout-dock-items-one = 1 položka
      |checkout-dock-items-few = { $count } položky
      |checkout-dock-items-many = { $count } položek
      |checkout-dock-free-shipping = Doprava zdarma
      |
      |# Potvrzení objednávky
      |confirm-badge = Objednávka přijata
      |confirm-title = Děkujeme za vaši objednávku!
      |confirm-order-number = Číslo objednávky
      |confirm-status = Stav
      |confirm-payment-title = Platební instrukce
      |confirm-iban = IBAN
      |confirm-bic = BIC / SWIFT
      |confirm-holder = Majitel účtu
      |confirm-vs = Variabilní symbol
      |confirm-amount = Částka k úhradě
      |confirm-qr-title = QR platba (SPD 1.0)
      |confirm-qr-payload = Řetězec QR platby
      |confirm-invoice-title = Faktura na splatnost naplánována
      |confirm-invoice-desc = Objednávka je potvrzena do výroby. Faktura (č. { $ref }) má splatnost { $days } dní.
      |confirm-card-title = Online platba kartou
      |confirm-items-title = Objednané položky
      |confirm-btn-orders = Zobrazit moje objednávky
      |confirm-btn-order-link = Zobrazit objednávku
      |confirm-order-link-note = Poslali jsme vám e-mailem soukromý odkaz na tuto objednávku: můžete jím sledovat objednávku a nahrávat tisková data, bez účtu.
      |confirm-btn-new = Konfigurovat další produkt
      |
      |# Přihlášení
      |auth-title = Přihlášení
      |auth-subtitle = Získejte přístup k B2B ceníkům, individuálním slevám a platbě na fakturu.
      |auth-tab-otp = Kód bez hesla (OTP)
      |auth-tab-password = E-mail a heslo
      |auth-id-type = Identifikátor
      |auth-id-email = E-mail
      |auth-id-ico = IČO
      |auth-id-dic = DIČ
      |auth-id-placeholder = Zadejte e-mail, IČO (např. 12345601) nebo DIČ
      |auth-send-otp = Poslat 6místný kód
      |auth-otp-sent = 6místný ověřovací kód jsme odeslali na { $dest }.
      |auth-otp-code = 6místný kód
      |auth-otp-verify = Ověřit a přihlásit
      |auth-otp-back = Změnit identifikátor
      |auth-otp-demo-title = Demo OTP schránka
      |auth-otp-demo-hint = Vygenerovaný kód: { $code }
      |auth-otp-demo-fill = Použít demo kód
      |auth-email-label = E-mailová adresa
      |auth-password-label = Heslo
      |auth-submit-password = Přihlásit se
      |auth-demo-accounts = Rychlé demo účty (heslo: demo1234)
      |auth-welcome-toast = Přihlášeno jako { $name }
      |auth-welcome-dropped-toast = Přihlášeno jako { $name }. Položky košíku v jiné měně nešlo přenést (počet: { $count }).
      |auth-signed-out-toast = Byl(a) jste odhlášen(a)
      |
      |# Můj účet a historie objednávek
      |account-title = Můj účet
      |account-profile-title = Firemní a fakturační profil
      |account-tier = Cenová úroveň
      |account-payment-terms = Platební podmínky
      |account-prepaid = Platba předem
      |account-net-invoice = Faktura { $days } dní (Limit: { $limit })
      |account-orders-title = Historie objednávek
      |account-orders-empty = V této relaci jste zatím nevytvořil(a) žádnou objednávku.
      |account-orders-cta = Začít konfigurovat
      |account-not-signed-in = Přihlaste se pro zobrazení B2B profilu a historie objednávek.
      |account-addresses-title = Fakturační a doručovací adresy
      |account-edit-addresses = Upravit adresy
      |account-save-addresses = Uložit adresy
      |account-cancel-edit = Zrušit
      |account-billing-address = Fakturační adresa
      |account-delivery-addresses = Doručovací adresy
      |account-default-badge = Výchozí
      |account-set-default = Nastavit jako výchozí
      |account-add-delivery = + Přidat doručovací adresu
      |account-remove-address = Odebrat
      |account-addresses-saved = Adresy byly úspěšně uloženy
      |account-view-payment = Zobrazit možnosti platby
      |account-payment-modal-title = Možnosti platby
      |account-artwork-title = Tisková data a preflight
      |account-artwork-reupload = Nahrát opravený soubor (300 DPI CMYK)
      |account-artwork-reuploaded = Opravená tisková data byla nahrána a odeslána na preflight!
      |account-artwork-uploaded = Tisková data byla nahrána a zkontrolována!
      |account-artwork-upload-prompt = Nahrát tisková data pro { $component }
      |account-artwork-replace-prompt = Nahradit soubor pro { $component }
      |account-artwork-locked = Nahrávání tiskových dat uzamčeno — objednávka již byla přijata
      |account-artwork-no-files = K této položce zatím nejsou přiložena žádná tisková data.
      |account-close = Zavřít
      |
      |# Guest order link
      |order-link-title = Objednávka { $number }
      |order-link-loading = Načítáme vaši objednávku…
      |order-link-private-title = Soukromý odkaz na objednávku
      |order-link-private-text = Objednávku jste otevřeli odkazem z e-mailu k objednávce. Můžete zde sledovat její průběh, zaplatit a nahrát tisková data. Objednávku uvidí každý, kdo má odkaz — nikomu jej proto nepřeposílejte.
      |order-link-invalid-title = Tento odkaz na objednávku není platný
      |order-link-invalid-text = Otevřete prosím objednávku odkazem z posledního e-mailu k objednávce. Pokud to stále nefunguje, odpovězte na tento e-mail a pomůžeme vám.
      |order-link-back = Pokračovat v nákupu
      |order-link-failed = Objednávku se nepodařilo načíst
      |order-link-details = Údaje objednávky
      |order-link-contact = Kontakt
      |order-link-billing = Fakturační adresa
      |order-link-delivery = Doručení
      |order-link-pickup = Osobní odběr na provozovně
      |order-link-claim-guest-title = Máte již účet?
      |order-link-claim-guest-text = Přihlaste se a propojte tuto objednávku se svým účtem, abyste ji měli v historii objednávek.
      |order-link-claim-sign-in = Přihlásit se a propojit objednávku
      |order-link-claim-title = Propojit s vaším účtem
      |order-link-claim-text = Jste přihlášeni jako { $name } ({ $email }). Propojte tuto objednávku se svým účtem, abyste ji mohli spravovat v sekci Můj účet. Soukromý odkaz po propojení přestane platit.
      |order-link-claim-btn = Propojit s mým účtem
      |order-link-linked-toast = Objednávka { $number } byla propojena s vaším účtem.
      |
      |# Patička
      |footer-static-note = Běží 100 % na klientu v Laminaru + modulární Scala 3 sample runtime (bez backendu).
      |""".stripMargin
