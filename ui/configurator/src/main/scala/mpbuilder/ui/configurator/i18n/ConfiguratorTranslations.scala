package mpbuilder.ui.configurator.i18n

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.ui.shared.i18n.Languages

/** EN & CS Fluent keys of the product configurator (`ui/configurator`), shared by the storefront and the calculator. */
object ConfiguratorTranslations:

  lazy val bundles: Map[Locale, String] = Map(Languages.enLocale -> enFtl, Languages.csLocale -> csFtl)

  val enFtl: String =
    """# Configurator
      |cfg-title = Product Configurator
      |cfg-subtitle = Real-time compatibility rules, press-sheet imposition & dynamic pricing
      |cfg-section-product = 1. Product & Preset
      |cfg-section-components = 2. Material, Print & Finishes
      |cfg-section-specs = 3. Specifications & Quantity
      |cfg-section-speed = 4. Production Speed
      |cfg-section-artwork = 5. Print Artwork (Optional)
      |cfg-artwork-subtitle = Drag & drop your print files now to run automatic preflight, or attach them later in Order History before acceptance.
      |cfg-production-note-label = Instructions for production (optional)
      |cfg-production-note-hint = Our prepress team reads this before printing. You can still change it in your orders until we accept the order.
      |cfg-artwork-attached-badge = ✓ { $count } artwork attached
      |cfg-artwork-preview = Preview
      |cfg-artwork-remove = Remove
      |cfg-artwork-replace = Replace file
      |cfg-design-online-title = No print file? Design it online
      |cfg-design-online-hint = Templates, your photos and live print checks — saved automatically on this device.
      |cfg-design-online = Design online
      |cfg-design-edit-title = Designed in the Design Studio
      |cfg-design-edit = Edit design
      |cfg-design-loading = Opening the Design Studio…
      |cfg-design-attach-failed = The design could not be attached — please try again
      |cfg-category-label = Product Category
      |cfg-presets-label = Quick-Start Presets
      |cfg-component-material = Substrate / Material
      |cfg-material-search-hint = Search by name, surface or weight, e.g. matte 300 or 200-350
      |cfg-material-weight-variants = Also available in
      |cfg-component-print-method = Printing Method
      |cfg-component-ink = Ink Configuration
      |cfg-component-finishes = Finishes & Post-Press
      |cfg-no-finishes = No compatible finishes available for this material and print method.
      |cfg-non-printable = Non-printable hardware / structural component
      |cfg-finish-side = Applied Side
      |cfg-finish-side-front = Front
      |cfg-finish-side-back = Back
      |cfg-finish-side-both = Both Sides
      |cfg-param-corners = Corners
      |cfg-param-radius = Radius
      |cfg-param-foil-color = Foil Color
      |cfg-param-spacing = Spacing (mm)
      |cfg-param-pitch = Pitch
      |cfg-param-length = Length
      |cfg-param-creases = Creases
      |cfg-param-max-hint = max { $max }
      |cfg-dimensions-label = Dimensions
      |cfg-size-presets = Standard Sizes
      |cfg-custom-option = Custom
      |cfg-width = Width
      |cfg-height = Height
      |cfg-length = Length
      |cfg-diameter = Diameter
      |cfg-error-positive = Enter a number greater than 0
      |cfg-fold-type = Fold Type
      |cfg-quantity-label = Quantity (pcs)
      |cfg-versions-label = Artwork Versions
      |cfg-versions-hint = Multiple designs sharing the same print run
      |cfg-orientation-label = Orientation
      |cfg-orientation-portrait = Portrait
      |cfg-orientation-landscape = Landscape
      |cfg-binding-method = Binding Method
      |cfg-binding-pages = Total Pages
      |cfg-binding-self-cover = Self-cover (same stock as interior)
      |cfg-delivery-format = Delivery Format
      |cfg-speed-express = Express
      |cfg-speed-standard = Standard
      |cfg-speed-economy = Economy
      |cfg-speed-express-desc = Priority queue, fastest turnaround
      |cfg-speed-standard-desc = Balanced turnaround & price
      |cfg-speed-economy-desc = Extended production window, best value
      |cfg-speed-unavailable = Unavailable
      |matrix-open-btn = Compare volume prices
      |matrix-subtitle = Compare unit prices across run sizes and turnaround speeds — click any cell to apply.
      |cfg-quote-title = Live Price Summary
      |cfg-quote-calculating = Calculating quote...
      |cfg-quote-net = Net Total (excl. VAT)
      |cfg-quote-vat = VAT ({ $rate }%)
      |cfg-quote-gross = Total incl. VAT
      |cfg-quote-unit = Per piece (net)
      |cfg-quote-walkin = Walk-in price
      |cfg-quote-savings = Your B2B discount saves { $amount } ({ $pct }%)
      |cfg-quote-volume-discount = Volume multiplier: { $mult }x
      |cfg-quote-breakdown = Price Breakdown
      |cfg-quote-imposition = Press & Weight Details
      |cfg-quote-weight = Est. total weight
      |cfg-quote-sheets = Press sheets
      |cfg-quote-pcs-sheet = pcs/sheet
      |cfg-quote-roll = Roll usage
      |cfg-warnings-title = Prepress Advisories
      |cfg-btn-add-cart = Add to Cart
      |cfg-btn-quick-order = Quick Order
      |cfg-btn-email-order = Request Quote / Order by Email
      |cfg-btn-adding = Adding…
      |cfg-btn-added = Added to cart
      |cfg-dock-add = Add to cart
      |cfg-dock-email = Order by email
      |cfg-dock-unit = { $qty } pcs · { $unit } / pc excl. VAT
      |cfg-dock-fix = Check configuration ({ $count })
      |cfg-dock-recap = Your Configuration
      |cfg-dock-recap-product = Product
      |cfg-dock-recap-size = Size
      |cfg-dock-recap-quantity = Quantity
      |cfg-dock-recap-speed = Production speed
      |cfg-dock-recap-material = Material
      |cfg-btn-save-line = Save Changes
      |cfg-btn-saving-line = Saving…
      |cfg-btn-saved-line = Saved
      |cfg-dock-save-line = Save changes
      |cfg-line-edit-title = Editing an item in your cart
      |cfg-line-edit-desc = Change anything — options, quantity, artwork or instructions — then save. The item keeps its place and number of copies in the cart.
      |cfg-line-copy-title = Alternative of an item in your cart
      |cfg-line-copy-desc = Adjust what should differ and add it to the cart as a new item. The original item stays as it is; attached artwork is copied.
      |cfg-line-cancel = Cancel
      |
      |# Standalone Calculator
      |calc-speed-express-range = 1–2 business days (indicative)
      |calc-speed-standard-range = 3–5 business days (indicative)
      |calc-speed-economy-range = 6–10 business days (indicative)
      |""".stripMargin

  val csFtl: String =
    """# Konfigurátor
      |cfg-title = Konfigurátor produktu
      |cfg-subtitle = Pravidla kompatibility, archová montáž a dynamická cenotvorba v reálném čase
      |cfg-section-product = 1. Produkt a šablona
      |cfg-section-components = 2. Materiál, tisk a dokončení
      |cfg-section-specs = 3. Rozměry, náklad a vazba
      |cfg-section-speed = 4. Rychlost výroby
      |cfg-section-artwork = 5. Tisková data (volitelné)
      |cfg-artwork-subtitle = Přetáhněte tisková data rovnou pro automatický preflight, nebo je nahrajte později v historii objednávek před přijetím zakázky.
      |cfg-production-note-label = Pokyny pro výrobu (volitelné)
      |cfg-production-note-hint = Naše předtisková příprava si je přečte před tiskem. Upravit je můžete v objednávkách, dokud zakázku nepřijmeme.
      |cfg-artwork-attached-badge = ✓ Přiloženo souborů: { $count }
      |cfg-artwork-preview = Náhled
      |cfg-artwork-remove = Odebrat
      |cfg-artwork-replace = Nahradit soubor
      |cfg-design-online-title = Nemáte tisková data? Navrhněte je online
      |cfg-design-online-hint = Šablony, vaše fotky a kontrola tisku v reálném čase — vše se ukládá v tomto zařízení.
      |cfg-design-online = Navrhnout online
      |cfg-design-edit-title = Navrženo v návrhovém studiu
      |cfg-design-edit = Upravit návrh
      |cfg-design-loading = Otevírám návrhové studio…
      |cfg-design-attach-failed = Návrh se nepodařilo připojit — zkuste to prosím znovu
      |cfg-category-label = Kategorie produktu
      |cfg-presets-label = Rychlé šablony
      |cfg-component-material = Materiál / substrát
      |cfg-material-search-hint = Hledejte podle názvu, povrchu nebo gramáže, např. matný 300 nebo 200-350
      |cfg-material-weight-variants = K dispozici také v gramáži
      |cfg-component-print-method = Technologie tisku
      |cfg-component-ink = Barevnost tisku
      |cfg-component-finishes = Dokončovací zpracování
      |cfg-no-finishes = Pro zvolený materiál a technologii tisku nejsou k dispozici žádné povrchové úpravy.
      |cfg-non-printable = Netisknutelný konstrukční / hardwarový díl
      |cfg-finish-side = Strana aplikace
      |cfg-finish-side-front = Přední
      |cfg-finish-side-back = Zadní
      |cfg-finish-side-both = Oboustranně
      |cfg-param-corners = Počet rohů
      |cfg-param-radius = Poloměr
      |cfg-param-foil-color = Barva fólie
      |cfg-param-spacing = Rozteč ok (mm)
      |cfg-param-pitch = Rozteč perforace
      |cfg-param-length = Délka
      |cfg-param-creases = Počet bigů
      |cfg-param-max-hint = max { $max }
      |cfg-dimensions-label = Rozměry
      |cfg-size-presets = Standardní formáty
      |cfg-custom-option = Vlastní
      |cfg-width = Šířka
      |cfg-height = Výška
      |cfg-length = Délka
      |cfg-diameter = Průměr
      |cfg-error-positive = Zadejte číslo větší než 0
      |cfg-fold-type = Typ skladu
      |cfg-quantity-label = Náklad (ks)
      |cfg-versions-label = Počet mutací (verzí)
      |cfg-versions-hint = Více grafických verzí v jedné zakázce
      |cfg-orientation-label = Orientace
      |cfg-orientation-portrait = Na výšku
      |cfg-orientation-landscape = Na šířku
      |cfg-binding-method = Typ vazby
      |cfg-binding-pages = Počet stran
      |cfg-binding-self-cover = Obálka ze stejného papíru (self-cover)
      |cfg-delivery-format = Formát dodání
      |cfg-speed-express = Expresní
      |cfg-speed-standard = Standardní
      |cfg-speed-economy = Ekonomická
      |cfg-speed-express-desc = Prioritní fronta, nejrychlejší dodání
      |cfg-speed-standard-desc = Vyvážený poměr ceny a termínu
      |cfg-speed-economy-desc = Delší výrobní okno, nejnižší cena
      |cfg-speed-unavailable = Nedostupné
      |matrix-open-btn = Porovnat množstevní ceny
      |matrix-subtitle = Porovnejte cenu za kus podle nákladu a rychlosti výroby — kliknutím na buňku vyberete kombinaci.
      |cfg-quote-title = Živá kalkulace ceny
      |cfg-quote-calculating = Přepočítávám...
      |cfg-quote-net = Celkem bez DPH
      |cfg-quote-vat = DPH ({ $rate } %)
      |cfg-quote-gross = Celkem s DPH
      |cfg-quote-unit = Cena za kus (bez DPH)
      |cfg-quote-walkin = Běžná cena
      |cfg-quote-savings = Vaše B2B sleva šetří { $amount } ({ $pct } %)
      |cfg-quote-volume-discount = Množstevní koeficient: { $mult }x
      |cfg-quote-breakdown = Rozpis ceny
      |cfg-quote-imposition = Archová montáž a hmotnost
      |cfg-quote-weight = Odhad hmotnosti
      |cfg-quote-sheets = Tiskových archů
      |cfg-quote-pcs-sheet = ks/arch
      |cfg-quote-roll = Spotřeba role
      |cfg-warnings-title = Doporučení předtiskové přípravy
      |cfg-btn-add-cart = Přidat do košíku
      |cfg-btn-quick-order = Rychlá objednávka
      |cfg-btn-email-order = Poptat / objednat e-mailem
      |cfg-btn-adding = Přidávám…
      |cfg-btn-added = Přidáno do košíku
      |cfg-dock-add = Do košíku
      |cfg-dock-email = Objednat e-mailem
      |cfg-dock-unit = { $qty } ks · { $unit } / ks bez DPH
      |cfg-dock-fix = Zkontrolujte konfiguraci ({ $count })
      |cfg-dock-recap = Vaše konfigurace
      |cfg-dock-recap-product = Produkt
      |cfg-dock-recap-size = Rozměr
      |cfg-dock-recap-quantity = Množství
      |cfg-dock-recap-speed = Rychlost výroby
      |cfg-dock-recap-material = Materiál
      |cfg-btn-save-line = Uložit změny
      |cfg-btn-saving-line = Ukládám…
      |cfg-btn-saved-line = Uloženo
      |cfg-dock-save-line = Uložit změny
      |cfg-line-edit-title = Upravujete položku v košíku
      |cfg-line-edit-desc = Změňte cokoliv — parametry, množství, tisková data nebo pokyny — a uložte. Položka si v košíku ponechá své místo i počet sad.
      |cfg-line-copy-title = Varianta položky z košíku
      |cfg-line-copy-desc = Upravte, co se má lišit, a přidejte ji do košíku jako novou položku. Původní položka zůstane beze změny; přiložená tisková data se zkopírují.
      |cfg-line-cancel = Zrušit
      |
      |# Samostatná kalkulačka
      |calc-speed-express-range = 1–2 pracovní dny (orientačně)
      |calc-speed-standard-range = 3–5 pracovních dnů (orientačně)
      |calc-speed-economy-range = 6–10 pracovních dnů (orientačně)
      |""".stripMargin
