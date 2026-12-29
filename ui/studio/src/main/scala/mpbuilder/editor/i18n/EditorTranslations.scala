package mpbuilder.editor.i18n

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import zio.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.shared.Language
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.i18n.Languages

/** EN & CS Fluent bundles of the Visual Editor, composed with the shared bundle ([[Languages.init]]). */
object EditorTranslations:

  def init(initial: Language): UIO[AppI18n[Language]] =
    Languages.init(initial, bundles)

  lazy val bundles: Map[Locale, String] = Map(Languages.enLocale -> editorEnFtl, Languages.csLocale -> editorCsFtl)

  val editorEnFtl: String =
    """# Visual Editor — shell
      |ve-back-to-shop = Back to shop
      |ve-my-designs = My designs
      |ve-preview = Preview
      |ve-complete-default = Use this design
      |ve-complete-cart = Use this design
      |ve-cancel = Cancel
      |ve-status-unsaved = Unsaved changes
      |ve-status-saving = Saving…
      |ve-status-saved = Saved
      |ve-status-failed = Saving failed
      |ve-photos-uploading = Uploading photos ({ $done }/{ $total })…
      |ve-photos-synced = Photos synced
      |ve-photos-failed = { $count } photo(s) failed to upload — click to retry
      |
      |# Tool rail
      |ve-tab-templates = Templates
      |ve-tab-cut = Cut
      |ve-tab-text = Text
      |ve-tab-photos = Photos
      |ve-tab-elements = Elements
      |ve-tab-background = Background
      |ve-tab-layouts = Layouts
      |
      |# Cut & Finish
      |ve-cut-mode = Cut type
      |ve-cut-none = Straight
      |ve-cut-thru = Die-cut
      |ve-cut-kiss = Kiss-cut
      |ve-cut-mode-hint-none = Standard rectangular trim with no custom contour cut.
      |ve-cut-mode-hint-thru = Cuts all the way through the sticker and backing liner into the chosen shape.
      |ve-cut-mode-hint-kiss = Cuts only the top sticker film, leaving a rectangular backing liner around it.
      |ve-cut-backing = Backing margin (mm)
      |ve-cut-shape = Cut shape
      |ve-cut-standard-shape = Standard shape
      |ve-cut-shape-auto = Auto-contour from artwork
      |ve-cut-auto-short = Traces transparent PNG, WebP or SVG into a smooth cut path
      |ve-cut-corner-radius = Corner radius (mm)
      |ve-cut-sides = Polygon sides
      |ve-cut-star-points = Star points
      |ve-cut-star-inner = Inner depth
      |ve-cut-scallops = Scallops
      |ve-cut-auto-source = Trace
      |ve-cut-auto-whole = Whole design
      |ve-cut-auto-element = Selected image
      |ve-cut-auto-offset = Border width (mm)
      |ve-cut-auto-bridge = Merge gaps (mm)
      |ve-cut-auto-smooth = Smoothness (mm)
      |ve-cut-auto-holes = Cut interior holes
      |ve-cut-auto-strip-bg = Remove solid white background
      |ve-cut-auto-retrace = Retrace contour
      |ve-cut-auto-merge-btn = Merge pieces (+2 mm)
      |ve-cut-auto-status-tracing = Tracing contour…
      |ve-cut-auto-status-ready = Ready — 1 contiguous sticker
      |ve-cut-auto-status-islands = { $count } separate pieces — increase border or merge gaps
      |ve-cut-auto-status-opaque = Image has no transparency — enable background removal or pick a standard shape
      |ve-cut-auto-status-empty = Add artwork on the page to trace a contour
      |ve-cut-border-fill = Border fill
      |ve-cut-fill-material = Material
      |ve-cut-fill-bleed = Full bleed
      |ve-cut-fill-solid = Solid colour
      |ve-cut-fill-hint-material = Bare sticker material shows between your artwork and the cut line (classic white or clear border).
      |ve-cut-fill-hint-bleed = Artwork and background run past the cut line into the bleed so there is no border after cutting.
      |ve-cut-fill-hint-solid = Fills the area inside the cut shape with one solid colour behind your artwork.
      |ve-cut-preview-section = Canvas view
      |ve-cut-preview-on = Preview cut shape
      |ve-cut-preview-off = Show bleed & cut guides
      |ve-cut-preview-hint = Hides the trimmed bleed area on the canvas so you can inspect the final cut silhouette.
      |ve-cut-download-svg = Download CutContour SVG
      |
      |ve-templates-hint = Start from a ready-made layout. Your photos are moved into the new template.
      |ve-templates-confirm = Replace the current design with this template? You can undo it.
      |ve-templates-apply = Apply template
      |ve-templates-none = No templates for this product yet.
      |
      |ve-text-add-heading = Add a heading
      |ve-text-add-subheading = Add a subheading
      |ve-text-add-body = Add body text
      |ve-text-add-script = Add handwritten text
      |ve-text-hint = Double-click text on the page to edit it. Fonts are print-licensed and embedded in the final PDF.
      |
      |ve-photos-upload = Upload photos
      |ve-photos-hint = JPG, PNG, WebP or SVG. Transparent PNG/WebP/SVG images support automatic die-cut contouring.
      |ve-photos-empty = No photos yet
      |ve-photos-add-slot = Add photo frame
      |
      |ve-elements-shapes = Shapes
      |ve-elements-clipart = Decorations
      |ve-elements-calendar = Calendar
      |ve-elements-add-calendar = Add month grid
      |ve-shape-rect = Rectangle
      |ve-shape-ellipse = Ellipse
      |ve-shape-triangle = Triangle
      |ve-shape-line = Line
      |
      |ve-bg-color = Page colour
      |ve-bg-gradients = Gradients
      |ve-bg-reset = Reset to white
      |ve-bg-apply-all = Apply to all pages
      |
      |ve-layouts-hint = Arrange the photo frames of this page. Photos you already placed are kept.
      |ve-layout-full = Full bleed
      |ve-layout-framed = Framed
      |ve-layout-two-cols = Two columns
      |ve-layout-two-rows = Two rows
      |ve-layout-grid4 = Grid of four
      |ve-layout-caption = Photo + caption
      |
      |# Inspector
      |ve-insp-arrange = Arrange
      |ve-insp-to-front = To front
      |ve-insp-forward = Forward
      |ve-insp-backward = Backward
      |ve-insp-to-back = To back
      |ve-insp-position = Position & size
      |ve-insp-x = X
      |ve-insp-y = Y
      |ve-insp-w = Width
      |ve-insp-h = Height
      |ve-insp-rotation = Rotation
      |ve-insp-opacity = Opacity
      |ve-insp-text = Text
      |ve-insp-image = Photo
      |ve-insp-shape = Shape
      |ve-insp-clipart = Decoration
      |ve-insp-calendar = Month grid
      |ve-insp-locked-hint = This element is locked. Unlock it to move or edit it.
      |ve-insp-multi = Selection
      |ve-insp-multi-count = { $count } elements selected
      |ve-insp-font = Font
      |ve-insp-size = Size
      |ve-insp-line-height = Line height
      |ve-insp-valign = Vertical alignment
      |ve-insp-letter-spacing = Letter spacing
      |ve-insp-color = Colour
      |ve-insp-image-empty = This frame is empty. Upload a photo or pick one from the Photos panel.
      |ve-insp-image-remove = Remove photo
      |ve-insp-zoom = Zoom
      |ve-insp-focus-x = Horizontal crop
      |ve-insp-focus-y = Vertical crop
      |ve-insp-filter = Filter
      |ve-insp-radius = Rounded corners
      |ve-insp-border = Border
      |ve-insp-border-width = Border width
      |ve-insp-fill = Fill
      |
      |ve-cal-settings = Calendar
      |ve-cal-start-month = Starting month
      |ve-cal-month = Month
      |ve-cal-year = Year
      |ve-cal-language = Language
      |ve-cal-week-start = Week starts on
      |ve-cal-accent = Heading colour
      |ve-cal-weekend = Weekend & holiday colour
      |
      |ve-fact-format = Trim size
      |ve-fact-bleed = Bleed
      |ve-fact-safe = Safe margin
      |ve-fact-pages = Pages
      |ve-fact-cut = Cut
      |ve-legend-bleed = Bleed — trimmed off
      |ve-legend-safe = Keep text inside
      |ve-legend-cut = Die-cut line — cut through
      |ve-legend-kiss = Kiss-cut line — vinyl only
      |ve-legend-backing = Outer backing liner
      |
      |# Design checks
      |ve-checks-title = Print checks
      |ve-checks-ok = Everything looks print-ready.
      |ve-issue-very-low-res = Photo resolution too low ({ $dpi } DPI) — it will print blurry
      |ve-issue-low-res = Photo resolution is low ({ $dpi } DPI)
      |ve-issue-empty-slot = Empty photo frame
      |ve-issue-safe-area = Text is close to the edge and may be cut off
      |ve-issue-bleed = Stretch to the bleed line to avoid white edges
      |ve-issue-binding = Overlaps the binding holes
      |ve-issue-text-small = Text is very small ({ $size } pt)
      |ve-issue-empty-text = Empty text box
      |ve-issue-missing-image = Photo is missing — upload it again
      |ve-issue-not-uploaded = Photo is only stored on this device
      |ve-issue-empty-cut = Die-cut contour is empty — add artwork or choose a standard shape
      |ve-issue-cut-islands = Die-cut splits into { $count } separate pieces — increase the border or gap bridge to merge them
      |ve-issue-cut-sharp = Die-cut has a sharp corner ({ $angle }°) that may tear during cutting
      |
      |# Review
      |ve-review-title = Check your design
      |ve-review-subtitle = This is how your pages will look after trimming. Please check spelling, dates and photos.
      |ve-review-colour-note = Screens show RGB colours; printing uses CMYK inks, so very bright colours may print slightly softer.
      |ve-review-download = Download preview (PNG)
      |ve-review-back = Keep editing
      |ve-review-confirm-anyway = Use design anyway
      |
      |# Home
      |ve-home-title = Design Studio
      |ve-home-subtitle = Design business cards, posters, calendars and photo books right in your browser.
      |ve-home-subtitle-product = Design your { $product }
      |ve-home-format = Trim size { $w } × { $h } mm, plus { $bleed } mm bleed on every side.
      |ve-home-continue = Continue a design
      |ve-home-my-designs = My designs
      |ve-home-local-note = Designs are saved automatically on this device.
      |ve-home-new = Start a new design
      |ve-home-blank = Blank
      |ve-home-blank-hint = Start from an empty page
      |
      |# Delete
      |ve-delete-design-title = Delete this design?
      |ve-delete-design-text = “{ $name }” will be deleted for good. This cannot be undone.
      |ve-delete-design-confirm = Delete design
      |ve-delete-page-title = Delete this page?
      |ve-delete-page-text = “{ $page }” and everything on it will be deleted. You can undo it while you keep editing.
      |ve-delete-sheet-text = Pages are deleted by the sheet: { $count } pages go at once, including “{ $page }”. You can undo it while you keep editing.
      |ve-delete-page-confirm = Delete page
      |
      |ve-toast-not-found = That design is no longer on this device.
      |ve-toast-page-limit = This product does not allow another page change.
      |ve-toast-upload-failed = The photo could not be read.
      |ve-toast-storage-full = Your browser storage is full — delete old designs to make room.
      |ve-toast-attached = Design attached to your order.
      |ve-toast-asset-upload-required = Wait for all used photos to finish uploading before continuing.
      |ve-toast-sync-conflict = Updated on another device — both versions were kept.
      |ve-loading = Loading the design studio…
      |ve-load-failed = The design studio could not be loaded.
      |""".stripMargin

  val editorCsFtl: String =
    """# Vizuální editor — rámec
      |ve-back-to-shop = Zpět do obchodu
      |ve-my-designs = Moje návrhy
      |ve-preview = Náhled
      |ve-complete-default = Použít tento návrh
      |ve-complete-cart = Použít tento návrh
      |ve-cancel = Zrušit
      |ve-status-unsaved = Neuložené změny
      |ve-status-saving = Ukládám…
      |ve-status-saved = Uloženo
      |ve-status-failed = Uložení selhalo
      |ve-photos-uploading = Nahrávám fotky ({ $done }/{ $total })…
      |ve-photos-synced = Fotky nahrány
      |ve-photos-failed = { $count } fotek se nepodařilo nahrát — klikněte pro opakování
      |
      |ve-tab-templates = Šablony
      |ve-tab-cut = Výsek
      |ve-tab-text = Text
      |ve-tab-photos = Fotky
      |ve-tab-elements = Prvky
      |ve-tab-background = Pozadí
      |ve-tab-layouts = Rozvržení
      |
      |# Výsek a povrch
      |ve-cut-mode = Typ výseku
      |ve-cut-none = Rovný ořez
      |ve-cut-thru = Tvarový výsek
      |ve-cut-kiss = Nářez (kiss-cut)
      |ve-cut-mode-hint-none = Standardní obdélníkový ořez bez tvarové křivky.
      |ve-cut-mode-hint-thru = Prořízne samolepku i podkladový papír přesně do zvoleného tvaru.
      |ve-cut-mode-hint-kiss = Nařízne jen horní fólii samolepky a ponechá kolem ní obdélníkový podklad.
      |ve-cut-backing = Okraj podkladu (mm)
      |ve-cut-shape = Tvar výseku
      |ve-cut-standard-shape = Standardní tvar
      |ve-cut-shape-auto = Auto-obrys z grafiky
      |ve-cut-auto-short = Převede průhledné PNG, WebP nebo SVG na hladkou křivku
      |ve-cut-corner-radius = Zaoblení rohů (mm)
      |ve-cut-sides = Počet stran
      |ve-cut-star-points = Počet cípů
      |ve-cut-star-inner = Hloubka cípů
      |ve-cut-scallops = Počet obloučků
      |ve-cut-auto-source = Obrys podle
      |ve-cut-auto-whole = Celý návrh
      |ve-cut-auto-element = Vybraný obrázek
      |ve-cut-auto-offset = Šířka okraje (mm)
      |ve-cut-auto-bridge = Propojení mezer (mm)
      |ve-cut-auto-smooth = Vyhlazení (mm)
      |ve-cut-auto-holes = Vyříznout vnitřní otvory
      |ve-cut-auto-strip-bg = Odstranit jednobarevné bílé pozadí
      |ve-cut-auto-retrace = Přepočítat obrys
      |ve-cut-auto-merge-btn = Spojit části (+2 mm)
      |ve-cut-auto-status-tracing = Počítám obrys…
      |ve-cut-auto-status-ready = Připraveno — 1 souvislá samolepka
      |ve-cut-auto-status-islands = { $count } samostatné části — zvyšte okraj nebo propojení mezer
      |ve-cut-auto-status-opaque = Obrázek nemá průhlednost — zapněte odstranění pozadí nebo zvolte standardní tvar
      |ve-cut-auto-status-empty = Přidejte grafiku na stránku pro výpočet obrysu
      |ve-cut-border-fill = Výplň okraje
      |ve-cut-fill-material = Materiál
      |ve-cut-fill-bleed = Na spad
      |ve-cut-fill-solid = Plná barva
      |ve-cut-fill-hint-material = Mezi grafikou a linií řezu zůstane viditelný samotný materiál samolepky (klasický bílý či čirý okraj).
      |ve-cut-fill-hint-bleed = Grafika a pozadí přesahují až do spadávky za linií řezu, takže po výseku nevznikne žádný okraj.
      |ve-cut-fill-hint-solid = Vyplní plochu uvnitř tvaru výseku jednou plnou barvou pod vaší grafikou.
      |ve-cut-preview-section = Zobrazení plátna
      |ve-cut-preview-on = Náhled výseku
      |ve-cut-preview-off = Zobrazit spadávku a vodítka
      |ve-cut-preview-hint = Skryje ořezávanou spadávku přímo na plátně, abyste viděli výslednou siluetu samolepky.
      |ve-cut-download-svg = Stáhnout SVG s CutContour
      |
      |ve-templates-hint = Začněte z hotového rozvržení. Vaše fotky se přesunou do nové šablony.
      |ve-templates-confirm = Nahradit současný návrh touto šablonou? Lze to vrátit zpět.
      |ve-templates-apply = Použít šablonu
      |ve-templates-none = Pro tento produkt zatím nemáme šablony.
      |
      |ve-text-add-heading = Přidat nadpis
      |ve-text-add-subheading = Přidat podnadpis
      |ve-text-add-body = Přidat odstavec
      |ve-text-add-script = Přidat ručně psaný text
      |ve-text-hint = Text upravíte dvojklikem na stránce. Písma mají licenci pro tisk a vloží se do výsledného PDF.
      |
      |ve-photos-upload = Nahrát fotky
      |ve-photos-hint = JPG, PNG, WebP nebo SVG. Průhledné PNG/WebP/SVG obrázky podporují automatický tvarový výsek.
      |ve-photos-empty = Zatím žádné fotky
      |ve-photos-add-slot = Přidat rámeček na fotku
      |
      |ve-elements-shapes = Tvary
      |ve-elements-clipart = Ozdoby
      |ve-elements-calendar = Kalendář
      |ve-elements-add-calendar = Přidat kalendárium
      |ve-shape-rect = Obdélník
      |ve-shape-ellipse = Elipsa
      |ve-shape-triangle = Trojúhelník
      |ve-shape-line = Čára
      |
      |ve-bg-color = Barva stránky
      |ve-bg-gradients = Přechody
      |ve-bg-reset = Zpět na bílou
      |ve-bg-apply-all = Použít na všechny stránky
      |
      |ve-layouts-hint = Uspořádejte rámečky na fotky na této stránce. Již vložené fotky zůstanou.
      |ve-layout-full = Na spad
      |ve-layout-framed = S okrajem
      |ve-layout-two-cols = Dva sloupce
      |ve-layout-two-rows = Dva řádky
      |ve-layout-grid4 = Mřížka čtyř
      |ve-layout-caption = Fotka s popiskem
      |
      |ve-insp-arrange = Uspořádání
      |ve-insp-to-front = Navrch
      |ve-insp-forward = Dopředu
      |ve-insp-backward = Dozadu
      |ve-insp-to-back = Úplně dozadu
      |ve-insp-position = Poloha a velikost
      |ve-insp-x = X
      |ve-insp-y = Y
      |ve-insp-w = Šířka
      |ve-insp-h = Výška
      |ve-insp-rotation = Otočení
      |ve-insp-opacity = Krytí
      |ve-insp-text = Text
      |ve-insp-image = Fotka
      |ve-insp-shape = Tvar
      |ve-insp-clipart = Ozdoba
      |ve-insp-calendar = Kalendárium
      |ve-insp-locked-hint = Prvek je zamčený. Odemkněte ho, chcete-li jím pohnout nebo ho upravit.
      |ve-insp-multi = Výběr
      |ve-insp-multi-count = Vybraných prvků: { $count }
      |ve-insp-font = Písmo
      |ve-insp-size = Velikost
      |ve-insp-line-height = Řádkování
      |ve-insp-valign = Svislé zarovnání
      |ve-insp-letter-spacing = Prostrkání
      |ve-insp-color = Barva
      |ve-insp-image-empty = Rámeček je prázdný. Nahrajte fotku nebo ji vyberte v panelu Fotky.
      |ve-insp-image-remove = Odebrat fotku
      |ve-insp-zoom = Přiblížení
      |ve-insp-focus-x = Ořez vodorovně
      |ve-insp-focus-y = Ořez svisle
      |ve-insp-filter = Filtr
      |ve-insp-radius = Zaoblené rohy
      |ve-insp-border = Rámeček
      |ve-insp-border-width = Šířka rámečku
      |ve-insp-fill = Výplň
      |
      |ve-cal-settings = Kalendář
      |ve-cal-start-month = Počáteční měsíc
      |ve-cal-month = Měsíc
      |ve-cal-year = Rok
      |ve-cal-language = Jazyk
      |ve-cal-week-start = Týden začíná
      |ve-cal-accent = Barva nadpisu
      |ve-cal-weekend = Barva víkendů a svátků
      |
      |ve-fact-format = Čistý formát
      |ve-fact-bleed = Spadávka
      |ve-fact-safe = Bezpečný okraj
      |ve-fact-pages = Stran
      |ve-fact-cut = Výsek
      |ve-legend-bleed = Spadávka — odřízne se
      |ve-legend-safe = Text držte uvnitř
      |ve-legend-cut = Linie výseku — prořízne se skrz
      |ve-legend-kiss = Linie nářezu — jen horní fólie
      |ve-legend-backing = Obrys podkladového papíru
      |
      |ve-checks-title = Kontrola tisku
      |ve-checks-ok = Vše vypadá připravené k tisku.
      |ve-issue-very-low-res = Příliš nízké rozlišení fotky ({ $dpi } DPI) — vytiskne se rozmazaně
      |ve-issue-low-res = Nízké rozlišení fotky ({ $dpi } DPI)
      |ve-issue-empty-slot = Prázdný rámeček na fotku
      |ve-issue-safe-area = Text je blízko okraje a může být oříznut
      |ve-issue-bleed = Roztáhněte až ke spadávce, aby nevznikly bílé okraje
      |ve-issue-binding = Zasahuje do otvorů pro vazbu
      |ve-issue-text-small = Velmi malé písmo ({ $size } pt)
      |ve-issue-empty-text = Prázdné textové pole
      |ve-issue-missing-image = Fotka chybí — nahrajte ji znovu
      |ve-issue-not-uploaded = Fotka je uložená jen v tomto zařízení
      |ve-issue-empty-cut = Obrys výseku je prázdný — přidejte grafiku nebo vyberte standardní tvar
      |ve-issue-cut-islands = Výsek se rozpadá na { $count } samostatné části — zvyšte okraj nebo propojení mezer
      |ve-issue-cut-sharp = Výsek obsahuje ostrý roh ({ $angle }°), který se při řezání může trhat
      |
      |ve-review-title = Zkontrolujte svůj návrh
      |ve-review-subtitle = Takto budou stránky vypadat po oříznutí. Zkontrolujte prosím pravopis, data a fotky.
      |ve-review-colour-note = Obrazovka zobrazuje barvy RGB, tisk používá CMYK, takže velmi syté barvy mohou vyjít o něco jemněji.
      |ve-review-download = Stáhnout náhled (PNG)
      |ve-review-back = Pokračovat v úpravách
      |ve-review-confirm-anyway = Přesto použít
      |
      |ve-home-title = Návrhové studio
      |ve-home-subtitle = Navrhněte vizitky, plakáty, kalendáře a fotoknihy přímo v prohlížeči.
      |ve-home-subtitle-product = Navrhněte: { $product }
      |ve-home-format = Čistý formát { $w } × { $h } mm a { $bleed } mm spadávka na každé straně.
      |ve-home-continue = Pokračovat v návrhu
      |ve-home-my-designs = Moje návrhy
      |ve-home-local-note = Návrhy se automaticky ukládají v tomto zařízení.
      |ve-home-new = Nový návrh
      |ve-home-blank = Prázdný
      |ve-home-blank-hint = Začít s prázdnou stránkou
      |
      |ve-delete-design-title = Smazat tento návrh?
      |ve-delete-design-text = Návrh „{ $name }“ bude trvale smazán. Tuto akci nelze vrátit zpět.
      |ve-delete-design-confirm = Smazat návrh
      |ve-delete-page-title = Smazat tuto stránku?
      |ve-delete-page-text = „{ $page }“ se smaže i s celým obsahem. Během úprav to můžete vrátit zpět.
      |ve-delete-sheet-text = Stránky se mažou po celých listech: najednou zmizí stránky v počtu { $count }, včetně „{ $page }“. Během úprav to můžete vrátit zpět.
      |ve-delete-page-confirm = Smazat stránku
      |
      |ve-toast-not-found = Tento návrh už v zařízení není.
      |ve-toast-page-limit = Tento produkt další změnu počtu stran nedovoluje.
      |ve-toast-upload-failed = Fotku se nepodařilo načíst.
      |ve-toast-storage-full = Úložiště prohlížeče je plné — smažte staré návrhy.
      |ve-toast-attached = Návrh byl připojen k objednávce.
      |ve-toast-asset-upload-required = Počkejte prosím, než se nahrají všechny použité fotky.
      |ve-toast-sync-conflict = Návrh byl upraven na jiném zařízení — zachovali jsme obě verze.
      |ve-loading = Načítám návrhové studio…
      |ve-load-failed = Návrhové studio se nepodařilo načíst.
      |""".stripMargin
