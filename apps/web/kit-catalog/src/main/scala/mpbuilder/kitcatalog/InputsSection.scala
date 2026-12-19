package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.kit.validation.{FieldMessage, FieldTone}
import zio.*

import java.time.LocalDate

object InputsSection:

  private final case class PlaygroundFlags(
      required: Boolean = true,
      clearable: Boolean = true,
      readOnly: Boolean = false,
      disabled: Boolean = false,
      error: Boolean = false,
      warning: Boolean = false,
      leadingIcon: Boolean = true,
      suffix: Boolean = false,
      tooltip: Boolean = true,
      helperText: Boolean = true,
      showCounter: Boolean = true
  ) derives CanEqual

  private enum ShippingSpeed derives CanEqual:
    case Standard, Express, Overnight

  def render(env: CatalogEnv): Node =
    val playgroundValue = VarRef("PrintCraft Studio")
    val flags           = VarRef(PlaygroundFlags())

    val stateDefault  = VarRef("Business Cards A6")
    val stateIconClr  = VarRef("Jana Nováková")
    val stateInvalid  = VarRef("bad-sku")
    val stateWarning  = VarRef("custom-fold-v2")
    val stateReadOnly = VarRef("ORD-2026-0148")
    val stateDisabled = VarRef("Locked value")
    val stateCompact  = VarRef("Compact filter")

    val emailRef    = VarRef("jana@printcraft.cz")
    val phoneRef    = VarRef("+420 601 234 567")
    val passwordRef = VarRef("S3cretPass!")
    val searchRef   = VarRef("Silk 300g")
    val notesRef    = VarRef("Trim to 90×50 mm with 3 mm bleed on all sides.")

    val qtyRef   = VarRef(250)
    val widthRef = VarRef(BigDecimal("210.5"))

    val speedRef         = VarRef(ShippingSpeed.Express)
    val selectErrRef     = VarRef(ShippingSpeed.Standard)
    val selectReadOnly   = VarRef(ShippingSpeed.Overnight)
    val selectDisabled   = VarRef(ShippingSpeed.Standard)

    val today           = LocalDate.now()
    val deliveryDateRef = VarRef[Option[LocalDate]](Some(today.plusDays(3)))
    val rangeStartRef   = VarRef[Option[LocalDate]](Some(today))
    val rangeEndRef     = VarRef[Option[LocalDate]](Some(today.plusDays(7)))

    div(
      stackLg,
      // 1. Interactive TextField Playground
      CatalogUi.demoCard(
        title = env.trNode("TextField Playground", "Interaktivní hřiště TextField"),
        description = Some(
          env.trNode(
            "Toggle props live to inspect how FieldChrome composes labels, tooltips, icons, affixes, counters, and validation states.",
            "Přepínejte vlastnosti živě a prohlédněte si chování FieldChrome včetně popisků, tooltipů, ikon, počítadla a stavů."
          )
        )
      )(
        div(
          stackMd,
          div(
            display.contents,
            child <-- flags.signal.combineWithFn(env.locale) { (f, loc) =>
              def pill(en: String, cs: String, on: Boolean)(update: PlaygroundFlags => PlaygroundFlags): Node =
                CatalogUi.pillToggle(span(env.tr(en, cs)(loc)), on, flags.update(update))

              div(
                rowWrap,
                pill("required", "required", f.required)(x => x.copy(required = !x.required)),
                pill("clearable", "clearable", f.clearable)(x => x.copy(clearable = !x.clearable)),
                pill("readOnly", "readOnly", f.readOnly)(x => x.copy(readOnly = !x.readOnly)),
                pill("disabled", "disabled", f.disabled)(x => x.copy(disabled = !x.disabled)),
                pill("error", "error", f.error)(x => x.copy(error = !x.error)),
                pill("warning", "warning", f.warning)(x => x.copy(warning = !x.warning)),
                pill("leadingIcon", "leadingIcon", f.leadingIcon)(x => x.copy(leadingIcon = !x.leadingIcon)),
                pill("suffix", "suffix", f.suffix)(x => x.copy(suffix = !x.suffix)),
                pill("tooltip", "tooltip", f.tooltip)(x => x.copy(tooltip = !x.tooltip)),
                pill("helperText", "helperText", f.helperText)(x => x.copy(helperText = !x.helperText)),
                pill("showCounter", "showCounter", f.showCounter)(x => x.copy(showCounter = !x.showCounter))
              )
            }
          ),
          div(
            display.contents,
            child <-- flags.signal.combineWithFn(env.density.signal, env.locale) { (f, size, loc) =>
              val errSig: Signal[Option[String]] =
                if f.error then Val(Some(env.tr("Value does not match required format.", "Hodnota neodpovídá požadovanému formátu.")(loc)))
                else Val(None)
              val statusSig: Signal[Option[FieldMessage]] =
                if f.warning then
                  Val(
                    Some(
                      FieldMessage(
                        FieldTone.Warning,
                        env.tr("Unusual characters may require manual prepress review.", "Neobvyklé znaky mohou vyžadovat ruční kontrolu předtisku.")(loc)
                      )
                    )
                  )
                else Val(None)

              div(
                maxWidth := "520px",
                TextField.of(
                  ref = playgroundValue,
                  label = Some(span(env.tr("Project title", "Název projektu")(loc))),
                  placeholder = Val(env.tr("Enter project title…", "Zadejte název projektu…")(loc)),
                  required = f.required,
                  tooltip = Option.when(f.tooltip)(
                    Val(env.tr("Printed on job tickets and customer invoices.", "Uvádí se na zakázkovém listu a faktuře.")(loc))
                  ),
                  helperText = Option.when(f.helperText)(
                    span(env.tr("Up to 40 characters; appears in order overview.", "Maximálně 40 znaků; zobrazí se v přehledu objednávek.")(loc))
                  ),
                  error = errSig,
                  status = statusSig,
                  leadingIcon = Option.when(f.leadingIcon)(Icon.Tag),
                  suffix = Option.when(f.suffix)(span("CZ")),
                  clearable = f.clearable,
                  readOnly = Val(f.readOnly),
                  disabled = Val(f.disabled),
                  size = size,
                  maxLength = Some(40),
                  showCounter = f.showCounter,
                  locale = env.locale
                )
              )
            }
          ),
          div(
            rowSm,
            span(smallText, env.trNode("Live value:", "Aktuální hodnota:")),
            code(
              display         := "inline-flex",
              flexDirection.row,
              alignItems      := "center",
              padding         := "2px 8px",
              borderRadius    := "6px",
              backgroundColor := surfaceAlt,
              border          := s"1px solid $edge",
              fontFamily      := monoStack,
              fontSize        := "12px",
              color           := ink,
              child.text <-- playgroundValue.signal.map(v => s"\"$v\"")
            )
          )
        )
      ),

      // 2. State Matrix
      CatalogUi.demoCard(
        title = env.trNode("Field State Matrix", "Matice stavů pole"),
        description = Some(
          env.trNode(
            "Side-by-side comparison of every built-in visual state across light and dark themes.",
            "Přehled všech vestavěných vizuálních stavů ve světlém i tmavém motivu."
          )
        )
      )(
        div(
          display.contents,
          child <-- env.density.signal.combineWithFn(env.locale) { (size, loc) =>
            FormLayout.grid(columns = 2)(
              TextField.of(
                ref = stateDefault,
                label = Some(span(env.tr("Default", "Výchozí")(loc))),
                placeholder = Val(env.tr("Type something…", "Napište text…")(loc)),
                helperText = Some(span(env.tr("Standard editable field", "Standardní upravitelné pole")(loc))),
                size = size,
                locale = env.locale
              ),
              TextField.of(
                ref = stateIconClr,
                label = Some(span(env.tr("With Icon & Clear", "S ikonou a vymazáním")(loc))),
                leadingIcon = Some(Icon.User),
                clearable = true,
                size = size,
                locale = env.locale
              ),
              TextField.of(
                ref = stateInvalid,
                label = Some(span(env.tr("Invalid", "Neplatné")(loc))),
                required = true,
                error = Val(Some(env.tr("SKU must start with PC- followed by 4 digits.", "SKU musí začínat PC- a 4 číslicemi.")(loc))),
                size = size,
                locale = env.locale
              ),
              TextField.of(
                ref = stateWarning,
                label = Some(span(env.tr("Warning", "Varování")(loc))),
                status = Val(
                  Some(
                    FieldMessage(
                      FieldTone.Warning,
                      env.tr("Non-standard fold requires +1 production day.", "Nestandardní sklad přidává +1 výrobní den.")(loc)
                    )
                  )
                ),
                size = size,
                locale = env.locale
              ),
              TextField.of(
                ref = stateReadOnly,
                label = Some(span(env.tr("Read-only", "Jen pro čtení")(loc))),
                readOnly = Val(true),
                helperText = Some(span(env.tr("Selectable & copyable, not editable", "Lze označit a zkopírovat, nelze upravit")(loc))),
                size = size,
                locale = env.locale
              ),
              TextField.of(
                ref = stateDisabled,
                label = Some(span(env.tr("Disabled", "Zakázané")(loc))),
                disabled = Val(true),
                helperText = Some(span(env.tr("Unavailable in current state", "V aktuálním stavu nedostupné")(loc))),
                size = size,
                locale = env.locale
              ),
              TextField.of(
                ref = stateCompact,
                label = Some(span(env.tr("Compact (FieldSize.Sm)", "Kompaktní (FieldSize.Sm)")(loc))),
                leadingIcon = Some(Icon.Filter),
                clearable = true,
                size = FieldSize.Sm,
                helperText = Some(span(env.tr("Always 32px height for toolbars & inspectors", "Vždy výška 32px pro lišty a inspektory")(loc))),
                locale = env.locale
              )
            )
          }
        )
      ),

      // 3. Specialized Text Inputs
      CatalogUi.demoCard(
        title = env.trNode("Specialized Fields", "Specializovaná pole"),
        description = Some(
          env.trNode(
            "Purpose-built presets with semantic input types, autocomplete hints, password reveal toggle, and Escape-to-clear search.",
            "Specializované varianty se sémantickými typy vstupu, přepínačem zobrazení hesla a vyhledáváním s vymazáním přes Escape."
          )
        )
      )(
        div(
          display.contents,
          child <-- env.density.signal.combineWithFn(env.locale) { (size, loc) =>
            FormLayout.grid(columns = 2)(
              EmailField.of(
                ref = emailRef,
                label = Some(span(env.tr("EmailField", "EmailField (e-mail)")(loc))),
                clearable = true,
                size = size,
                locale = env.locale
              ),
              PhoneField.of(
                ref = phoneRef,
                label = Some(span(env.tr("PhoneField", "PhoneField (telefon)")(loc))),
                clearable = true,
                size = size,
                locale = env.locale
              ),
              PasswordField.of(
                ref = passwordRef,
                label = Some(span(env.tr("PasswordField", "PasswordField (heslo)")(loc))),
                helperText = Some(span(env.tr("Click the eye icon to reveal or hide.", "Kliknutím na ikonu oka heslo zobrazíte/skryjete.")(loc))),
                size = size,
                locale = env.locale
              ),
              SearchField.of(
                ref = searchRef,
                label = Some(span(env.tr("SearchField", "SearchField (vyhledávání)")(loc))),
                placeholder = Val(env.tr("Search substrates… (Esc clears)", "Hledat materiály… (Esc vymaže)")(loc)),
                size = size,
                locale = env.locale
              )
            )
          }
        )
      ),

      // 4. TextArea
      CatalogUi.demoCard(
        title = env.trNode("TextArea", "Víceřádkové pole (TextArea)"),
        description = Some(
          env.trNode(
            "Multi-line input with live character counter and clear button.",
            "Víceřádkový vstup s živým počítadlem znaků a tlačítkem pro vymazání."
          )
        )
      )(
        div(
          display.contents,
          child <-- env.density.signal.combineWithFn(env.locale) { (size, loc) =>
            div(
              maxWidth := "640px",
              TextArea.of(
                ref = notesRef,
                label = Some(span(env.tr("Production instructions", "Výrobní pokyny")(loc))),
                placeholder = Val(env.tr("Add bleed, cutting or packaging notes…", "Přidejte poznámky ke spadávce, ořezu nebo balení…")(loc)),
                helperText = Some(span(env.tr("Visible to prepress operators on the job ticket.", "Viditelné pro operátory předtisku na zakázce.")(loc))),
                rows = 3,
                maxLength = Some(180),
                showCounter = true,
                clearable = true,
                size = size,
                locale = env.locale
              )
            )
          }
        )
      ),

      // 5. NumberField
      CatalogUi.demoCard(
        title = env.trNode("NumberField (Int & Decimal)", "Číselná pole (NumberField)"),
        description = Some(
          env.trNode(
            "Built on text inputs with InputFilter, keyboard ArrowUp/ArrowDown stepping, unit suffixes, and Czech comma decimal support.",
            "Postaveno na textovém vstupu s InputFilterem, krokováním šipkami, jednotkami a podporou české desetinné čárky."
          )
        )
      )(
        div(
          display.contents,
          child <-- env.density.signal.combineWithFn(env.locale) { (size, loc) =>
            FormLayout.grid(columns = 2)(
              NumberField.intOf(
                ref = qtyRef,
                label = Some(span(env.tr("Print quantity (intOf)", "Náklad (intOf)")(loc))),
                min = Some(1),
                max = Some(5000),
                step = 50,
                stepButtons = true,
                unit = Some("pcs"),
                helperText = Some(span(env.tr("Range 1–5000, step 50. Try ArrowUp/ArrowDown.", "Rozsah 1–5000, krok 50. Vyzkoušejte šipky nahoru/dolů.")(loc))),
                size = size,
                locale = env.locale
              ),
              NumberField.decimalOf(
                ref = widthRef,
                label = Some(span(env.tr("Trim width (decimalOf)", "Šířka formátu (decimalOf)")(loc))),
                min = Some(BigDecimal(10)),
                max = Some(BigDecimal(2000)),
                step = BigDecimal("0.5"),
                stepButtons = true,
                unit = Some("mm"),
                helperText = Some(span(env.tr("Accepts both 210.5 and Czech 210,5 decimals.", "Přijímá 210.5 i českou desetinnou čárku 210,5.")(loc))),
                size = size,
                locale = env.locale
              )
            )
          }
        )
      ),

      // 6. SelectField
      CatalogUi.demoCard(
        title = env.trNode("SelectField", "Výběrové pole (SelectField)"),
        description = Some(
          env.trNode(
            "Typed select inside FieldChrome with leading icon, helper text, error, read-only, and disabled states.",
            "Typovaný výběr uvnitř FieldChrome s ikonou, nápovědou, chybou i stavy jen pro čtení a zakázáno."
          )
        )
      )(
        div(
          display.contents,
          child <-- env.density.signal.combineWithFn(env.locale) { (size, loc) =>
            val opts = Seq(
              SelectField.OptionItem(ShippingSpeed.Standard, env.tr("Standard (3–5 business days)", "Standardní (3–5 pracovních dnů)")(loc)),
              SelectField.OptionItem(ShippingSpeed.Express, env.tr("Express (next business day)", "Expresní (další pracovní den)")(loc)),
              SelectField.OptionItem(ShippingSpeed.Overnight, env.tr("Overnight courier", "Noční kurýr")(loc))
            )
            FormLayout.grid(columns = 2)(
              SelectField.of(
                ref = speedRef,
                options = opts,
                label = Some(span(env.tr("Turnaround speed", "Rychlost výroby")(loc))),
                leadingIcon = Some(Icon.Truck),
                helperText = Some(span(env.tr("Includes packaging and carrier handoff.", "Zahrnuje balení i předání dopravci.")(loc))),
                size = size,
                locale = env.locale
              ),
              SelectField.of(
                ref = selectErrRef,
                options = opts,
                label = Some(span(env.tr("With validation error", "S validační chybou")(loc))),
                required = true,
                leadingIcon = Some(Icon.Clock),
                error = Val(Some(env.tr("Standard speed is unavailable for rush orders.", "Standardní rychlost není pro expresní zakázky dostupná.")(loc))),
                size = size,
                locale = env.locale
              ),
              SelectField.of(
                ref = selectReadOnly,
                options = opts,
                label = Some(span(env.tr("Read-only select", "Jen pro čtení")(loc))),
                leadingIcon = Some(Icon.Lock),
                readOnly = Val(true),
                size = size,
                locale = env.locale
              ),
              SelectField.of(
                ref = selectDisabled,
                options = opts,
                label = Some(span(env.tr("Disabled select", "Zakázaný výběr")(loc))),
                disabled = Val(true),
                size = size,
                locale = env.locale
              )
            )
          }
        )
      ),

      // 7. DatePicker & DateRangePicker
      CatalogUi.demoCard(
        title = env.trNode("DatePicker & DateRangePicker", "Výběr data (DatePicker a DateRangePicker)"),
        description = Some(
          env.trNode(
            "Single date picker with min/max bounds, ISO & Czech date parsing, calendar popup, and paired DateRangePicker with automatic cross-field end >= start validation.",
            "Výběr data s omezením min/max, podporou ISO i českého formátu, kalendářem a párovým DateRangePickerem s křížovou validací konec >= začátek."
          )
        )
      )(
        div(
          stackMd,
          div(
            display.contents,
            child <-- env.density.signal.combineWithFn(env.locale) { (size, loc) =>
              val minSingle = today
              val maxSingle = today.plusMonths(3)
              div(
                stackMd,
                div(
                  maxWidth := "420px",
                  DatePicker.of(
                    ref = deliveryDateRef,
                    label = Some(span(env.tr("Target delivery date", "Požadovaný termín dodání")(loc))),
                    min = Some(minSingle),
                    max = Some(maxSingle),
                    required = true,
                    clearable = true,
                    tooltip = Some(
                      Val(
                        env.tr(
                          "Type YYYY-MM-DD or Czech D.M.YYYY, or pick from the Monday-first calendar.",
                          "Zadejte YYYY-MM-DD nebo české D.M.YYYY, případně vyberte v kalendáři."
                        )(loc)
                      )
                    ),
                    helperText = Some(
                      span(
                        env.tr(
                          s"Allowed window: ${DatePicker.formatIso(minSingle)} to ${DatePicker.formatIso(maxSingle)}.",
                          s"Povolený rozsah: ${DatePicker.formatIso(minSingle)} až ${DatePicker.formatIso(maxSingle)}."
                        )(loc)
                      )
                    ),
                    size = size,
                    locale = env.locale
                  )
                ),
                DateRangePicker.of(
                  startRef = rangeStartRef,
                  endRef = rangeEndRef,
                  label = Some(span(env.tr("Production window (DateRangePicker)", "Výrobní okno (DateRangePicker)")(loc))),
                  min = Some(today.minusMonths(1)),
                  max = Some(today.plusMonths(6)),
                  size = size,
                  locale = env.locale
                ),
                div(
                  rowWrap,
                  Button.render(
                    label = span(env.tr("Test invalid range (end < start)", "Otestovat neplatný rozsah (konec < začátek)")(loc)),
                    onClick = rangeStartRef.set(Some(today.plusDays(10))) *> rangeEndRef.set(Some(today.plusDays(2))),
                    variant = Button.Variant.Secondary,
                    size = Button.Size.Sm,
                    icon = Some(Icon.AlertTriangle)
                  ),
                  Button.render(
                    label = span(env.tr("Reset valid range", "Obnovit platný rozsah")(loc)),
                    onClick = rangeStartRef.set(Some(today)) *> rangeEndRef.set(Some(today.plusDays(7))),
                    variant = Button.Variant.Ghost,
                    size = Button.Size.Sm,
                    icon = Some(Icon.Refresh)
                  )
                )
              )
            }
          ),
          div(
            rowWrap,
            span(smallText, env.trNode("Selected delivery:", "Zvolený termín:")),
            code(
              display         := "inline-flex",
              flexDirection.row,
              alignItems      := "center",
              padding         := "2px 8px",
              borderRadius    := "6px",
              backgroundColor := surfaceAlt,
              border          := s"1px solid $edge",
              fontFamily      := monoStack,
              fontSize        := "12px",
              color           := ink,
              child.text <-- deliveryDateRef.signal.map(_.map(DatePicker.formatIso).getOrElse("—"))
            ),
            span(smallText, env.trNode("Range:", "Rozsah:")),
            code(
              display         := "inline-flex",
              flexDirection.row,
              alignItems      := "center",
              padding         := "2px 8px",
              borderRadius    := "6px",
              backgroundColor := surfaceAlt,
              border          := s"1px solid $edge",
              fontFamily      := monoStack,
              fontSize        := "12px",
              color           := ink,
              child.text <-- rangeStartRef.signal.combineWithFn(rangeEndRef.signal) { (s, e) =>
                s"${s.map(DatePicker.formatIso).getOrElse("—")} → ${e.map(DatePicker.formatIso).getOrElse("—")}"
              }
            )
          )
        )
      )
    )
