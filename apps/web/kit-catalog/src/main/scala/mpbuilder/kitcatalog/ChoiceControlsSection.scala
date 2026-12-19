package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.BadgeTone
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import zio.*

object ChoiceControlsSection:

  private enum ProofChannel derives CanEqual:
    case PdfProof, HardProof, PressCheck

  private enum PrintSide derives CanEqual:
    case SingleSided, DoubleSided, Folded

  private enum DeliveryTier derives CanEqual:
    case Economy, Standard, Express, SameDay

  private final case class FinishTag(
      id: String,
      en: String,
      cs: String,
      metaEn: String,
      metaCs: String
  )

  private val finishTags: List[FinishTag] = List(
    FinishTag("matt-lam", "Matt Lamination", "Matná laminace", "Velvet anti-glare film", "Sametová matná fólie"),
    FinishTag("gloss-lam", "Gloss Lamination", "Lesklá laminace", "High-contrast shine", "Vysoký lesk a kontrast"),
    FinishTag("soft-touch", "Soft-Touch Coating", "Soft-Touch lak", "Tactile peach-skin feel", "Hebký povrch na dotek"),
    FinishTag("spot-uv", "Spot UV Varnish", "Parciální UV lak", "Raised glossy highlights", "Zvýraznění vybraných prvků"),
    FinishTag("gold-foil", "Gold Hot Foil", "Zlatá ražba", "Metallic stamped accents", "Metalická horká ražba"),
    FinishTag("rounded", "Rounded Corners", "Zakulacené rohy", "5 mm corner radius", "Poloměr rohu 5 mm"),
    FinishTag("creasing", "Creasing & Scoring", "Bigování a rýhování", "Clean fold on heavy stock", "Čistý ohyb na silném papíru"),
    FinishTag("drilling", "Hole Drilling", "Vrtání otvorů", "6 mm hang / binder holes", "Otvory 6 mm pro zavěšení")
  )

  def render(env: CatalogEnv): Node =
    // Checkbox state
    val newsletterRef  = VarRef(true)
    val termsAccepted  = VarRef(false)
    val childChecks    = VarRef(Set("bleed"))
    val allChildKeys   = Set("bleed", "cmyk", "fonts")
    val proofChannels  = VarRef(Set(ProofChannel.PdfProof))
    val finishChecks   = VarRef(Set("matt", "rounded"))

    // RadioGroup & OptionCardGroup state
    val printSideVert  = VarRef[PrintSide](PrintSide.DoubleSided)
    val printSideHoriz = VarRef[PrintSide](PrintSide.SingleSided)
    val deliveryTier   = VarRef[DeliveryTier](DeliveryTier.Standard)

    // Switch state
    val autoPreflight  = VarRef(true)
    val compactNotify  = VarRef(false)
    val lockedSwitch   = VarRef(true)

    // MultiSelectComboBox state
    val msHandle       = MultiSelectComboBox.Handle()
    val selectedFinish = VarRef[List[String]](List("matt-lam", "spot-uv"))

    div(
      stackLg,

      // 1. Checkbox & CheckboxGroup
      CatalogUi.demoCard(
        title = env.trNode("Checkbox & CheckboxGroup", "Checkbox a CheckboxGroup"),
        description = Some(
          env.trNode(
            "Single checkboxes with descriptions, indeterminate parent state, and inline validation errors, plus vertical and horizontal CheckboxGroup.",
            "Samostatná zaškrtávací pole s popisem, neurčitým (indeterminate) stavem a chybovou hláškou, a vertikální i horizontální CheckboxGroup."
          )
        )
      )(
        div(
          stackLg,
          FormLayout.grid(columns = 2)(
            div(
              stackMd,
              span(labelStyle, env.trNode("Standalone Checkbox states", "Samostatný Checkbox")),
              Checkbox.of(
                ref = newsletterRef,
                label = env.trNode("Send production status emails", "Zasílat e-maily o stavu výroby"),
                description = Some(
                  env.trNode(
                    "Receive instant updates when preflight passes and when the parcel leaves the press.",
                    "Získáte upozornění při schválení dat i při předání zásilky dopravci."
                  )
                )
              ),
              // Indeterminate parent + child checklist
              div(
                stackSm,
                padding         := "12px",
                borderRadius    := "10px",
                backgroundColor := surfaceAlt,
                border          := s"1px solid $edge",
                child <-- childChecks.signal.combineWithFn(env.locale) { (sel, loc) =>
                  val allChecked = sel.size == allChildKeys.size
                  val isIndet    = sel.nonEmpty && !allChecked
                  div(
                    stackSm,
                    Checkbox.controlled(
                      checked = allChecked,
                      indeterminate = isIndet,
                      onChange = _ => childChecks.set(if allChecked then Set.empty else allChildKeys),
                      label = span(
                        fontWeight := "600",
                        env.tr("Select all prepress checks (Indeterminate demo)", "Vybrat všechny kontroly předtisku (Indeterminate)")(loc)
                      )
                    ),
                    div(
                      paddingLeft := "26px",
                      stackXs,
                      Checkbox.controlled(
                        checked = sel.contains("bleed"),
                        onChange = on => childChecks.update(s => if on then s + "bleed" else s - "bleed"),
                        label = span(env.tr("3 mm bleed verified", "Ověřena 3 mm spadávka")(loc))
                      ),
                      Checkbox.controlled(
                        checked = sel.contains("cmyk"),
                        onChange = on => childChecks.update(s => if on then s + "cmyk" else s - "cmyk"),
                        label = span(env.tr("CMYK FOGRA39 color space", "Barevný prostor CMYK FOGRA39")(loc))
                      ),
                      Checkbox.controlled(
                        checked = sel.contains("fonts"),
                        onChange = on => childChecks.update(s => if on then s + "fonts" else s - "fonts"),
                        label = span(env.tr("All fonts outlined or embedded", "Všechna písma převedena na křivky")(loc))
                      )
                    )
                  )
                }
              ),
              // Inline error demo
              Checkbox.of(
                ref = termsAccepted,
                label = env.trNode("I approve the print-ready proof for production", "Schvaluji náhled tiskových dat do výroby"),
                error = termsAccepted.signal.combineWithFn(env.locale) { (ok, loc) =>
                  if ok then None
                  else Some(env.tr("Approval is required before releasing the job.", "Před zahájením výroby je nutné data schválit.")(loc))
                }
              )
            ),
            div(
              stackMd,
              span(labelStyle, env.trNode("CheckboxGroup (Vertical & Horizontal)", "CheckboxGroup (vertikální a horizontální)")),
              div(
                display.contents,
                child <-- env.locale.map { loc =>
                  CheckboxGroup.of[ProofChannel](
                    ref = proofChannels,
                    items = Seq(
                      CheckboxGroup.Item(
                        value = ProofChannel.PdfProof,
                        label = span(env.tr("Soft PDF proof", "Elektronický PDF náhled")(loc)),
                        description = Some(span(env.tr("Included free with every order", "Zdarma ke každé zakázce")(loc)))
                      ),
                      CheckboxGroup.Item(
                        value = ProofChannel.HardProof,
                        label = span(env.tr("Calibrated hard-copy proof", "Kalibrovaný nátisk")(loc)),
                        description = Some(span(env.tr("Shipped within 24h for color-critical jobs", "Odesláno do 24 h pro barevně přesné zakázky")(loc)))
                      ),
                      CheckboxGroup.Item(
                        value = ProofChannel.PressCheck,
                        label = span(env.tr("On-site press check", "Osobní náhled u tisku")(loc)),
                        description = Some(span(env.tr("Offset runs over 5,000 sheets only", "Pouze pro ofset nad 5 000 archů")(loc))),
                        disabled = true
                      )
                    ),
                    label = Some(span(env.tr("Proofing options (vertical)", "Možnosti nátisku (vertikální)")(loc))),
                    required = true,
                    tooltip = Some(env.trSig("Choose at least one proofing step before print.", "Vyberte alespoň jednu formu korektury.")),
                    helperText = Some(span(env.tr("Multiple channels can be combined.", "Lze kombinovat více možností.")(loc))),
                    locale = env.locale
                  )
                }
              ),
              div(
                display.contents,
                child <-- env.locale.map { loc =>
                  CheckboxGroup.of[String](
                    ref = finishChecks,
                    items = Seq(
                      CheckboxGroup.Item("matt", span(env.tr("Matt laminate", "Matná laminace")(loc))),
                      CheckboxGroup.Item("rounded", span(env.tr("Rounded corners", "Zakulacené rohy")(loc))),
                      CheckboxGroup.Item("foil", span(env.tr("Gold foil", "Zlatá ražba")(loc)))
                    ),
                    label = Some(span(env.tr("Quick extras (horizontal)", "Rychlé doplňky (horizontální)")(loc))),
                    horizontal = true,
                    locale = env.locale
                  )
                }
              )
            )
          )
        )
      ),

      // 2. RadioGroup & OptionCardGroup
      CatalogUi.demoCard(
        title = env.trNode("RadioGroup & OptionCardGroup", "RadioGroup a OptionCardGroup"),
        description = Some(
          env.trNode(
            "Single-select RadioGroup in vertical and horizontal layouts, plus rich selectable OptionCardGroup cards with badges and disabled states.",
            "Jednovýběrový RadioGroup ve vertikálním i horizontálním rozložení a interaktivní karty OptionCardGroup se štítky a nedostupnými volbami."
          )
        )
      )(
        div(
          stackLg,
          FormLayout.grid(columns = 2)(
            div(
              display.contents,
              child <-- env.locale.map { loc =>
                RadioGroup.of[PrintSide](
                  ref = printSideVert,
                  items = Seq(
                    RadioGroup.Item(
                      value = PrintSide.SingleSided,
                      label = span(env.tr("Single-sided (4/0)", "Jednostranný tisk (4/0)")(loc)),
                      description = Some(span(env.tr("Full-color front, blank back", "Plnobarevný líc, čistý rub")(loc)))
                    ),
                    RadioGroup.Item(
                      value = PrintSide.DoubleSided,
                      label = span(env.tr("Double-sided (4/4)", "Oboustranný tisk (4/4)")(loc)),
                      description = Some(span(env.tr("Full-color CMYK on both sides", "Plnobarevný CMYK z obou stran")(loc)))
                    ),
                    RadioGroup.Item(
                      value = PrintSide.Folded,
                      label = span(env.tr("Bi-fold brochure", "Skládaný leták (1× lom)")(loc)),
                      description = Some(span(env.tr("Requires stock >= 135 g/m²", "Vyžaduje papír alespoň 135 g/m²")(loc))),
                      disabled = true
                    )
                  ),
                  label = Some(span(env.tr("Print sides (vertical)", "Barevnost tisku (vertikální)")(loc))),
                  required = true,
                  tooltip = Some(env.trSig("4/0 = CMYK front only; 4/4 = CMYK both sides.", "4/0 = CMYK jen líc; 4/4 = CMYK obě strany.")),
                  locale = env.locale
                )
              }
            ),
            div(
              display.contents,
              child <-- env.locale.map { loc =>
                RadioGroup.of[PrintSide](
                  ref = printSideHoriz,
                  items = Seq(
                    RadioGroup.Item(PrintSide.SingleSided, span(env.tr("4/0 Front", "4/0 Líc")(loc))),
                    RadioGroup.Item(PrintSide.DoubleSided, span(env.tr("4/4 Both", "4/4 Oboustr.")(loc))),
                    RadioGroup.Item(PrintSide.Folded, span(env.tr("Folded", "Skládaný")(loc)))
                  ),
                  label = Some(span(env.tr("Compact layout (horizontal)", "Kompaktní rozložení (horizontální)")(loc))),
                  helperText = Some(span(env.tr("Ideal for 2–4 short mutually exclusive choices.", "Ideální pro 2–4 krátké vzájemně se vylučující volby.")(loc))),
                  horizontal = true,
                  locale = env.locale
                )
              }
            )
          ),
          div(
            display.contents,
            child <-- env.locale.map { loc =>
              OptionCardGroup.of[DeliveryTier](
                ref = deliveryTier,
                label = Some(span(env.tr("Production & delivery speed (OptionCardGroup)", "Rychlost výroby a doručení (OptionCardGroup)")(loc))),
                options = Seq(
                  OptionCardGroup.CardOption(
                    value = DeliveryTier.Economy,
                    title = span(env.tr("Economy · 5 days", "Ekonomická · 5 dnů")(loc)),
                    description = Some(span(env.tr("Ganged offset run with lowest unit price.", "Sdružený ofsetový tisk s nejnižší cenou za kus.")(loc))),
                    trailing = Some(Badges.badge(env.tr("Save 15%", "Ušetříte 15 %")(loc), BadgeTone.Emerald))
                  ),
                  OptionCardGroup.CardOption(
                    value = DeliveryTier.Standard,
                    title = span(env.tr("Standard · 3 days", "Standardní · 3 dny")(loc)),
                    description = Some(span(env.tr("Balanced turnaround with tracked courier delivery.", "Vyvážený termín se sledovanou kurýrní dopravou.")(loc))),
                    trailing = Some(Badges.badge(env.tr("Recommended", "Doporučeno")(loc), BadgeTone.Brand))
                  ),
                  OptionCardGroup.CardOption(
                    value = DeliveryTier.Express,
                    title = span(env.tr("Express · Next day", "Expres · Do druhého dne")(loc)),
                    description = Some(span(env.tr("Priority digital press slot and morning dispatch.", "Přednostní digitální tisk a ranní expedice.")(loc))),
                    trailing = Some(Badges.badge("+25%", BadgeTone.Amber))
                  ),
                  OptionCardGroup.CardOption(
                    value = DeliveryTier.SameDay,
                    title = span(env.tr("Same-day pickup", "Vyzvednutí dnes")(loc)),
                    description = Some(span(env.tr("Prague studio counter pickup before 17:00.", "Osobní odběr na pobočce Praha do 17:00.")(loc))),
                    trailing = Some(Badges.badge(env.tr("Full", "Plno")(loc), BadgeTone.Neutral)),
                    disabled = true,
                    unavailableReason = Some(
                      span(env.tr("Unavailable after 11:00 cut-off.", "Nedostupné po uzávěrce v 11:00.")(loc))
                    )
                  )
                ),
                onSelect = Some(tier =>
                  deliveryTier.set(tier) *> env.toast.push(
                    env.tr(s"Delivery speed set to $tier", s"Rychlost doručení nastavena na $tier")(loc),
                    ToastTone.Info
                  ).unit
                )
              )
            }
          )
        )
      ),

      // 3. Switch
      CatalogUi.demoCard(
        title = env.trNode("Switch (Md, Sm & Disabled)", "Switch (Md, Sm a zakázaný stav)"),
        description = Some(
          env.trNode(
            "Accessible role=\"switch\" boolean toggles in standard (Md) and compact (Sm) sizes, with optional descriptions and disabled state.",
            "Přístupné přepínače (role=\"switch\") ve standardní (Md) i kompaktní (Sm) velikosti, s popisem a zakázaným stavem."
          )
        )
      )(
        div(
          stackMd,
          FormLayout.grid(columns = 2)(
            Switch.of(
              ref = autoPreflight,
              label = env.trNode("Automatic preflight on upload (Md)", "Automatický preflight po nahrání (Md)"),
              description = Some(
                env.trNode(
                  "Immediately inspect DPI, bleed, and spot channels when a PDF is dropped.",
                  "Okamžitě zkontroluje DPI, spadávku a přímé barvy po nahrání PDF."
                )
              ),
              size = FieldSize.Md
            ),
            Switch.of(
              ref = compactNotify,
              label = env.trNode("Compact toolbar toggle (Sm)", "Kompaktní přepínač (Sm)"),
              description = Some(
                env.trNode(
                  "Fits dense inspector headers and sidebars.",
                  "Vhodný do hustých panelů a postranních lišt."
                )
              ),
              size = FieldSize.Sm
            ),
            Switch.of(
              ref = lockedSwitch,
              label = env.trNode("Enforce CMYK output profile (Disabled)", "Vynutit výstupní profil CMYK (Zakázáno)"),
              description = Some(
                env.trNode(
                  "Locked by organization print policy.",
                  "Uzamčeno tiskovou politikou organizace."
                )
              ),
              disabled = Val(true)
            ),
            div(
              padding         := "12px 14px",
              borderRadius    := "10px",
              backgroundColor := surfaceAlt,
              border          := s"1px solid $edge",
              stackXs,
              span(labelStyle, env.trNode("Live state", "Aktuální stav")),
              div(
                rowWrap,
                child <-- autoPreflight.signal.combineWithFn(compactNotify.signal, env.locale) { (ap, cn, loc) =>
                  div(
                    rowWrap,
                    Badges.badge(
                      env.tr(s"Preflight: ${if ap then "ON" else "OFF"}", s"Preflight: ${if ap then "ZAP" else "VYP"}")(loc),
                      if ap then BadgeTone.Emerald else BadgeTone.Neutral
                    ),
                    Badges.badge(
                      env.tr(s"Compact: ${if cn then "ON" else "OFF"}", s"Kompaktní: ${if cn then "ZAP" else "VYP"}")(loc),
                      if cn then BadgeTone.Brand else BadgeTone.Neutral
                    )
                  )
                }
              )
            )
          )
        )
      ),

      // 4. MultiSelectComboBox
      CatalogUi.demoCard(
        title = env.trNode("MultiSelectComboBox (Searchable Tag Multi-Select)", "MultiSelectComboBox (Vícenásobný výběr s vyhledáváním)"),
        description = Some(
          env.trNode(
            "Type to filter finishing options, toggle items with Enter or click, remove chips with Backspace or ×, and react to the top-bar Density toggle.",
            "Pište pro filtrování zušlechtění, vybírejte klávesou Enter nebo kliknutím, mažte štítky klávesou Backspace či × a vyzkoušejte přepínač Hustoty v horní liště."
          )
        )
      )(
        div(
          maxWidth := "560px",
          stackSm,
          div(
            display.contents,
            child <-- env.density.signal.combineWithFn(env.locale) { (dens, loc) =>
              val items = finishTags.map { t =>
                MultiSelectComboBox.Item(
                  key = t.id,
                  label = env.tr(t.en, t.cs)(loc),
                  meta = Some(env.tr(t.metaEn, t.metaCs)(loc))
                )
              }
              MultiSelectComboBox.of[String](
                selected = selectedFinish,
                items = items,
                handle = msHandle,
                label = Some(span(env.tr("Surface finishes & extras", "Zušlechtění a dokončování")(loc))),
                placeholder = Some(env.trSig("Search finishes (e.g. foil, UV, matt)…", "Hledat úpravy (např. ražba, UV, mat)…")),
                required = true,
                tooltip = Some(
                  env.trSig(
                    "Compatible finishes are applied in press order. Press Backspace to remove the last chip.",
                    "Kompatibilní úpravy se aplikují ve výrobním pořadí. Backspace odstraní poslední štítek."
                  )
                ),
                helperText = Some(
                  span(
                    env.tr(
                      "Supports keyboard navigation (↑↓, Enter, Esc, Backspace) and one-click Clear All.",
                      "Podporuje ovládání klávesnicí (↑↓, Enter, Esc, Backspace) a vymazání všech štítků najednou."
                    )(loc)
                  )
                ),
                clearable = true,
                size = dens,
                locale = env.locale
              )
            }
          ),
          div(
            rowSm,
            span(smallText, env.trNode("Selected keys:", "Vybrané klíče:")),
            child <-- selectedFinish.signal.map { keys =>
              if keys.isEmpty then CatalogUi.codeChip("Nil")
              else div(rowWrap, keys.map(CatalogUi.codeChip))
            }
          )
        )
      )
    )
end ChoiceControlsSection
