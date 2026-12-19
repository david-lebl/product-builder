package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.BadgeTone
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import zio.*

object SelectionSection:

  private final case class PaperStock(
      id: String,
      name: String,
      groupEn: String,
      groupCs: String,
      weightGsm: Int,
      swatchColor: String,
      finishEn: String,
      finishCs: String
  )

  private val sampleStocks: List[PaperStock] = List(
    PaperStock("silk-300", "Silk Coated 300 g/m²", "Coated", "Křídové", 300, "#F8FAFC", "Smooth satin sheen", "Hladký saténový povrch"),
    PaperStock("gloss-170", "Gloss Coated 170 g/m²", "Coated", "Křídové", 170, "#EFF6FF", "Vibrant high-gloss", "Lesklý pro živé barvy"),
    PaperStock("matt-350", "Matt Coated 350 g/m²", "Coated", "Křídové", 350, "#F1F5F9", "Rigid card stock", "Pevný karton pro vizitky"),
    PaperStock("offset-120", "Uncoated Offset 120 g/m²", "Uncoated", "Nenatírané", 120, "#FFFBEB", "Writable natural feel", "Přirozený popisovatelný papír"),
    PaperStock("recycled-250", "Recycled Cyclus 250 g/m²", "Uncoated", "Nenatírané", 250, "#F5F5F4", "100% post-consumer fibers", "100% recyklovaná vlákna"),
    PaperStock("kraft-300", "Brown Kraft 300 g/m²", "Specialty", "Speciální", 300, "#D6B48C", "Organic unbleached board", "Přírodní nebělený karton"),
    PaperStock("cotton-350", "Cotton Letterpress 350 g/m²", "Specialty", "Speciální", 350, "#FEFCE8", "Plush cotton texture", "Luxusní bavlněná struktura")
  )

  private enum DemoTab derives CanEqual:
    case Overview, Specs, Files, Activity

  private enum ViewMode derives CanEqual:
    case Grid, List, Kanban

  def render(env: CatalogEnv): Node =
    val comboHandle      = ComboBox.Handle()
    val fieldComboHandle = ComboBox.Handle()
    val selectedStock    = VarRef[String]("silk-300")
    val fieldStock       = VarRef[Option[String]](Some("matt-350"))
    val primaryTab       = VarRef[DemoTab](DemoTab.Overview)
    val compactTab       = VarRef[DemoTab](DemoTab.Specs)
    val viewMode         = VarRef[ViewMode](ViewMode.Grid)
    val bellCount        = VarRef(3)
    val btnLoading       = VarRef(false)
    val activePeriod     = VarRef("week")

    val comboLabels = ComboBox.Labels(
      searchPlaceholder = env.trSig("Search paper stocks (e.g. silk, 300, kraft)…", "Hledat papír (např. křída, 300, kraft)…"),
      emptyTrigger = env.trSig("Select a paper stock…", "Vyberte papír…"),
      noResults = env.trSig("No matching paper stocks found.", "Žádný odpovídající papír nebyl nalezen."),
      clearSearch = env.trSig("Clear search", "Vymazat hledání"),
      keyboardHint = env.trSig("↑↓ navigate · Enter select · Esc close", "↑↓ pohyb · Enter vybrat · Esc zavřít"),
      resultCount = (shown, total) => env.trSig(s"Showing $shown of $total stocks", s"Zobrazeno $shown z $total papírů")
    )

    div(
      stackLg,
      // 1. ComboBox & ComboBox.field
      CatalogUi.demoCard(
        title = env.trNode("ComboBox & ComboBox.field (Grouped Searchable Select)", "ComboBox a ComboBox.field (Skupinový výběr)"),
        description = Some(
          env.trNode(
            "Standalone ComboBox.render alongside ComboBox.field with FieldChrome label, required indicator, tooltip, clear button, and helper text.",
            "Samostatný ComboBox.render vedle ComboBox.field s popiskem, indikátorem povinnosti, tooltipem, tlačítkem pro vymazání a nápovědou."
          )
        )
      )(
        FormLayout.grid(columns = 2)(
          div(
            stackXs,
            span(labelStyle, env.trNode("ComboBox.render (Standalone)", "ComboBox.render (Samostatný)")),
            div(
              display.contents,
              child <-- selectedStock.signal.combineWithFn(env.locale) { (selId, loc) =>
                def toItem(s: PaperStock): ComboBox.Item[String] =
                  ComboBox.Item(
                    key = s.id,
                    label = s.name,
                    group = Some(env.tr(s.groupEn, s.groupCs)(loc)),
                    leading = Some(
                      span(
                        width           := "24px",
                        height          := "24px",
                        borderRadius    := "6px",
                        backgroundColor := s.swatchColor,
                        border          := s"1px solid $edgeStrong"
                      )
                    ),
                    meta = Some(span(env.tr(s.finishEn, s.finishCs)(loc))),
                    trailing = Some(Badges.badge(s"${s.weightGsm}g", BadgeTone.Neutral))
                  )

                val allItems = sampleStocks.map(toItem)
                ComboBox.render[String](
                  handle = comboHandle,
                  selected = allItems.find(_.key == selId),
                  search = q =>
                    val terms = ComboBox.fold(q).trim.split("\\s+").toList.filter(_.nonEmpty)
                    if terms.isEmpty then allItems
                    else
                      sampleStocks
                        .filter { s =>
                          val hay = ComboBox.fold(s"${s.name} ${s.groupEn} ${s.groupCs} ${s.finishEn} ${s.finishCs} ${s.weightGsm}")
                          terms.forall(hay.contains)
                        }
                        .map(toItem),
                  totalCount = allItems.size,
                  onSelect = id =>
                    selectedStock.set(id) *> env.toast.push(
                      env.tr(s"Selected substrate: $id", s"Vybraný materiál: $id")(loc),
                      ToastTone.Info
                    ).unit,
                  labels = comboLabels,
                  ariaLabel = env.tr("Paper stock", "Papír")(loc),
                  idKey = "catalog-stocks"
                )
              }
            )
          ),
          div(
            display.contents,
            child <-- fieldStock.signal.combineWithFn(env.locale) { (selOpt, loc) =>
              def toItem(s: PaperStock): ComboBox.Item[String] =
                ComboBox.Item(
                  key = s.id,
                  label = s.name,
                  group = Some(env.tr(s.groupEn, s.groupCs)(loc)),
                  leading = Some(
                    span(
                      width           := "24px",
                      height          := "24px",
                      borderRadius    := "6px",
                      backgroundColor := s.swatchColor,
                      border          := s"1px solid $edgeStrong"
                    )
                  ),
                  meta = Some(span(env.tr(s.finishEn, s.finishCs)(loc))),
                  trailing = Some(Badges.badge(s"${s.weightGsm}g", BadgeTone.Neutral))
                )

              val allItems = sampleStocks.map(toItem)
              ComboBox.field[String](
                handle = fieldComboHandle,
                selected = selOpt.flatMap(id => allItems.find(_.key == id)),
                search = q =>
                  val terms = ComboBox.fold(q).trim.split("\\s+").toList.filter(_.nonEmpty)
                  if terms.isEmpty then allItems
                  else
                    sampleStocks
                      .filter { s =>
                        val hay = ComboBox.fold(s"${s.name} ${s.groupEn} ${s.groupCs} ${s.finishEn} ${s.finishCs} ${s.weightGsm}")
                        terms.forall(hay.contains)
                      }
                      .map(toItem),
                totalCount = allItems.size,
                onSelect = id => fieldStock.set(Some(id)),
                labels = comboLabels,
                label = Some(span(env.tr("Cover stock (ComboBox.field)", "Materiál obálky (ComboBox.field)")(loc))),
                required = true,
                tooltip = Some(
                  env.trSig(
                    "Clearable field wrapper with label, tooltip, helper text, and inline error slot.",
                    "Formulářový obal s popiskem, tooltipem, nápovědou a tlačítkem pro vymazání."
                  )
                ),
                helperText = Some(
                  span(
                    env.tr(
                      "Click × to clear the selection and test the empty trigger state.",
                      "Kliknutím na × vymažete výběr a otestujete prázdný stav."
                    )(loc)
                  )
                ),
                onClear = Some(fieldStock.set(None)),
                ariaLabel = env.tr("Cover stock", "Materiál obálky")(loc),
                idKey = "catalog-stocks-field",
                locale = env.locale
              )
            }
          )
        )
      ),

      // 2. Button & ButtonGroup
      CatalogUi.demoCard(
        title = env.trNode("Button & ButtonGroup", "Button a ButtonGroup"),
        description = Some(
          env.trNode(
            "Typed Button variants (Primary, Secondary, Ghost, Danger, Success), sizes (Sm, Md, Lg), leading/trailing icons, count pills, tooltips, live loading state, and joined ButtonGroup.",
            "Typované varianty tlačítka Button (Primary, Secondary, Ghost, Danger, Success), velikosti (Sm, Md, Lg), ikony, počítadla, tooltipy, stav načítání a seskupený ButtonGroup."
          )
        )
      )(
        div(
          stackMd,
          // Variants
          div(
            stackXs,
            span(labelStyle, env.trNode("Variants", "Varianty")),
            div(
              display.contents,
              child <-- env.locale.map { loc =>
                div(
                  rowWrap,
                  Button.render(
                    label = span(env.tr("Primary", "Primární")(loc)),
                    onClick = env.toast.push(env.tr("Primary action triggered.", "Spuštěna primární akce.")(loc), ToastTone.Success).unit,
                    variant = Button.Variant.Primary,
                    icon = Some(Icon.Check)
                  ),
                  Button.render(
                    label = span(env.tr("Secondary", "Sekundární")(loc)),
                    onClick = env.toast.push(env.tr("Secondary action triggered.", "Spuštěna sekundární akce.")(loc), ToastTone.Info).unit,
                    variant = Button.Variant.Secondary,
                    icon = Some(Icon.Copy)
                  ),
                  Button.render(
                    label = span(env.tr("Ghost", "Ghost")(loc)),
                    onClick = env.toast.push(env.tr("Ghost action triggered.", "Spuštěna ghost akce.")(loc), ToastTone.Info).unit,
                    variant = Button.Variant.Ghost,
                    icon = Some(Icon.Eye)
                  ),
                  Button.render(
                    label = span(env.tr("Danger", "Nebezpečná")(loc)),
                    onClick = env.toast.push(env.tr("Danger action triggered.", "Spuštěna nebezpečná akce.")(loc), ToastTone.Error).unit,
                    variant = Button.Variant.Danger,
                    icon = Some(Icon.Trash)
                  ),
                  Button.render(
                    label = span(env.tr("Success", "Úspěch")(loc)),
                    onClick = env.toast.push(env.tr("Approved for production!", "Schváleno do výroby!")(loc), ToastTone.Success).unit,
                    variant = Button.Variant.Success,
                    icon = Some(Icon.CheckCircle)
                  )
                )
              }
            )
          ),
          // Sizes, icons, count pill, tooltip & live loading toggle
          FormLayout.grid(columns = 2)(
            div(
              stackXs,
              span(labelStyle, env.trNode("Sizes (Sm, Md, Lg) & Accessories", "Velikosti (Sm, Md, Lg) a doplňky")),
              div(
                display.contents,
                child <-- env.locale.map { loc =>
                  div(
                    rowWrap,
                    alignItems := "center",
                    Button.render(
                      label = span(env.tr("Small", "Malé")(loc)),
                      onClick = ZIO.unit,
                      variant = Button.Variant.Secondary,
                      size = Button.Size.Sm
                    ),
                    Button.render(
                      label = span(env.tr("Medium", "Střední")(loc)),
                      onClick = ZIO.unit,
                      variant = Button.Variant.Secondary,
                      size = Button.Size.Md
                    ),
                    Button.render(
                      label = span(env.tr("Large", "Velké")(loc)),
                      onClick = ZIO.unit,
                      variant = Button.Variant.Primary,
                      size = Button.Size.Lg,
                      iconEnd = Some(Icon.ArrowRight)
                    ),
                    Button.render(
                      label = span(env.tr("Cart", "Košík")(loc)),
                      onClick = env.toast.push(env.tr("Opened cart with 3 items.", "Otevřen košík se 3 položkami.")(loc), ToastTone.Info).unit,
                      variant = Button.Variant.Primary,
                      icon = Some(Icon.Cart),
                      count = 3,
                      tooltip = Some(env.tr("3 print jobs ready for checkout", "3 tiskové zakázky připravené k objednání")(loc))
                    )
                  )
                }
              )
            ),
            div(
              stackXs,
              span(labelStyle, env.trNode("Live loading state & ButtonGroup", "Stav načítání a ButtonGroup")),
              div(
                stackSm,
                div(
                  rowWrap,
                  alignItems := "center",
                  Button.render(
                    label = env.trNode("Generate PDF", "Vygenerovat PDF"),
                    onClick = btnLoading.set(true),
                    variant = Button.Variant.Primary,
                    icon = Some(Icon.Printer),
                    loading = btnLoading.signal
                  ),
                  Switch.of(
                    ref = btnLoading,
                    label = env.trNode("Toggle loading", "Přepnout načítání"),
                    size = FieldSize.Sm
                  )
                ),
                div(
                  display.contents,
                  child <-- activePeriod.signal.combineWithFn(env.locale) { (cur, loc) =>
                    def periodBtn(key: String, en: String, cs: String): Node =
                      Button.render(
                        label = span(env.tr(en, cs)(loc)),
                        onClick = activePeriod.set(key),
                        variant = if cur == key then Button.Variant.Primary else Button.Variant.Secondary,
                        size = Button.Size.Sm
                      )

                    ButtonGroup.render(
                      periodBtn("day", "Today", "Dnes"),
                      periodBtn("week", "This week", "Tento týden"),
                      periodBtn("month", "This month", "Tento měsíc")
                    )
                  }
                )
              )
            )
          )
        )
      ),

      // 2. TabBar (Default & Compact)
      CatalogUi.demoCard(
        title = env.trNode("TabBar (Default & Compact)", "TabBar (Výchozí a kompaktní)"),
        description = Some(
          env.trNode(
            "Primary page-level tabs and compact inspector tabs, both with optional count pills.",
            "Hlavní stránkové záložky a kompaktní záložky pro detailní panely, oboje s volitelnými počty."
          )
        )
      )(
        div(
          stackMd,
          div(
            stackXs,
            span(labelStyle, env.trNode("Default (compact = false)", "Výchozí (compact = false)")),
            div(
              display.contents,
              child <-- primaryTab.signal.combineWithFn(env.locale) { (active, loc) =>
                TabBar.render[DemoTab](
                  items = List(
                    TabBar.TabItem(DemoTab.Overview, env.tr("Overview", "Přehled")(loc)),
                    TabBar.TabItem(DemoTab.Specs, env.tr("Specifications", "Specifikace")(loc), count = Some(6)),
                    TabBar.TabItem(DemoTab.Files, env.tr("Artwork files", "Tisková data")(loc), count = Some(2)),
                    TabBar.TabItem(DemoTab.Activity, env.tr("Audit trail", "Historie")(loc), count = Some(14))
                  ),
                  active = active,
                  onSelect = primaryTab.set,
                  compact = false
                )
              }
            )
          ),
          div(
            stackXs,
            span(labelStyle, env.trNode("Compact (compact = true)", "Kompaktní (compact = true)")),
            div(
              display.contents,
              child <-- compactTab.signal.combineWithFn(env.locale) { (active, loc) =>
                TabBar.render[DemoTab](
                  items = List(
                    TabBar.TabItem(DemoTab.Specs, env.tr("Specs", "Parametry")(loc), count = Some(4)),
                    TabBar.TabItem(DemoTab.Files, env.tr("Preflight", "Preflight")(loc), count = Some(1)),
                    TabBar.TabItem(DemoTab.Activity, env.tr("Notes", "Poznámky")(loc), count = Some(3))
                  ),
                  active = active,
                  onSelect = compactTab.set,
                  compact = true
                )
              }
            )
          )
        )
      ),

      // 3. Segmented, ActionMenu, IconButtons & Avatars
      CatalogUi.demoCard(
        title = env.trNode("Segmented, ActionMenu, IconButton & Avatar", "Segmented, ActionMenu, IconButton a Avatar"),
        description = Some(
          env.trNode(
            "Compact toolbar controls for switching modes, grouping secondary actions, badges, and user initials.",
            "Kompaktní ovládací prvky do nástrojových lišt pro přepínání režimů, nabídky akcí a iniciály uživatelů."
          )
        )
      )(
        FormLayout.grid(columns = 2)(
          div(
            stackSm,
            span(labelStyle, env.trNode("Controls.segmented", "Controls.segmented")),
            div(
              display.contents,
              child <-- viewMode.signal.combineWithFn(env.locale) { (cur, loc) =>
                Controls.segmented[ViewMode](
                  options = Seq(
                    ViewMode.Grid   -> div(rowXs, Icons(Icon.Grid, 14), span(env.tr("Grid", "Mřížka")(loc))),
                    ViewMode.List   -> div(rowXs, Icons(Icon.Menu, 14), span(env.tr("List", "Seznam")(loc))),
                    ViewMode.Kanban -> div(rowXs, Icons(Icon.Layers, 14), span(env.tr("Board", "Nástěnka")(loc)))
                  ),
                  current = cur,
                  onSelect = viewMode.set,
                  ariaLabel = env.tr("View mode", "Režim zobrazení")(loc)
                )
              }
            )
          ),
          div(
            stackSm,
            span(labelStyle, env.trNode("ActionMenu", "ActionMenu (rozbalovací nabídka)")),
            div(
              rowSm,
              child <-- env.locale.map { loc =>
                env.actionMenu.render(
                  key = "catalog-demo-menu",
                  buttonLabel = span(env.tr("Order Actions", "Akce zakázky")(loc)),
                  items = List(
                    ActionMenu.Item(
                      label = span(Icons(Icon.CheckCircle, 14), span(env.tr("Accept into production", "Přijmout do výroby")(loc))),
                      onClick = () => env.toast.show(env.tr("Order accepted.", "Zakázka přijata.")(loc)),
                      tone = ActionMenu.ItemTone.Primary
                    ),
                    ActionMenu.Item(
                      label = span(Icons(Icon.Copy, 14), span(env.tr("Duplicate job", "Duplikovat zakázku")(loc))),
                      onClick = () => env.toast.show(env.tr("Job duplicated.", "Zakázka duplikována.")(loc))
                    ),
                    ActionMenu.Item(
                      label = span(Icons(Icon.Pause, 14), span(env.tr("Put on hold", "Pozastavit")(loc))),
                      onClick = () => env.toast.show(env.tr("Order placed on hold.", "Zakázka pozastavena.")(loc)),
                      tone = ActionMenu.ItemTone.Amber,
                      dividerBefore = true
                    ),
                    ActionMenu.Item(
                      label = span(Icons(Icon.Trash, 14), span(env.tr("Cancel order", "Zrušit zakázku")(loc))),
                      onClick = () => env.toast.show(env.tr("Cancellation requested.", "Požádáno o zrušení.")(loc)),
                      tone = ActionMenu.ItemTone.Danger
                    )
                  )
                )
              }
            )
          ),
          div(
            stackSm,
            span(labelStyle, env.trNode("Controls.iconButton", "Controls.iconButton")),
            div(
              display.contents,
              child <-- bellCount.signal.combineWithFn(env.locale) { (cnt, loc) =>
                div(
                  rowSm,
                  Controls.iconButton(
                    icon = Icon.Cart,
                    ariaLabel = env.tr("Cart", "Košík")(loc),
                    onClick = bellCount.update(c => if c >= 9 then 0 else c + 1),
                    count = cnt,
                    outlined = true
                  ),
                  Controls.iconButton(
                    icon = Icon.Inbox,
                    ariaLabel = env.tr("Inbox", "Doručené")(loc),
                    onClick = env.toast.show(env.tr("128 unread items (capped at 99+).", "128 nepřečtených (zobrazeno 99+).")(loc)),
                    count = 128,
                    outlined = true
                  ),
                  Controls.iconButton(
                    icon = Icon.Settings,
                    ariaLabel = env.tr("Settings", "Nastavení")(loc),
                    onClick = env.toast.show(env.tr("Settings clicked.", "Kliknuto na nastavení.")(loc))
                  ),
                  Controls.iconButton(
                    icon = Icon.Pencil,
                    ariaLabel = env.tr("Edit", "Upravit")(loc),
                    onClick = env.toast.show(env.tr("Small icon button clicked.", "Kliknuto na malé tlačítko.")(loc)),
                    outlined = true,
                    small = true
                  )
                )
              }
            )
          ),
          div(
            stackSm,
            span(labelStyle, env.trNode("Controls.avatar", "Controls.avatar")),
            div(
              rowSm,
              Controls.avatar("Jana Nováková", "sm"),
              Controls.avatar("Petr Svoboda", "md"),
              Controls.avatar("PrintCraft Studio", "lg"),
              Controls.avatar("Admin", "md")
            )
          )
        )
      ),

      // 4. EmptyState
      CatalogUi.demoCard(
        title = env.trNode("Controls.emptyState", "Controls.emptyState (prázdný stav)")
      )(
        div(
          display.contents,
          child <-- env.locale.map { loc =>
            Controls.emptyState(
              icon = Icon.Package,
              title = span(env.tr("No artwork files uploaded yet", "Zatím nejsou nahraná žádná tisková data")(loc)),
              description = span(
                env.tr(
                  "Upload a print-ready PDF with 3 mm bleed or open the Design Studio to build one from a template.",
                  "Nahrajte tiskové PDF se 3 mm spadávkou nebo otevřete Design Studio a vytvořte návrh ze šablony."
                )(loc)
              ),
              action = button(
                typ := "button",
                cls := "mp-btn mp-btn-primary mp-btn-sm",
                onClick.run(env.toast.show(env.tr("Upload dialog triggered.", "Spuštěn dialog nahrávání.")(loc))),
                Icons(Icon.Upload, 15),
                span(env.tr("Upload artwork", "Nahrát data")(loc))
              )
            )
          }
        )
      )
    )
