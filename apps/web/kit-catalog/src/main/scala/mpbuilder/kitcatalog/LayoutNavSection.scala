package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.BadgeTone
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import zio.*

object LayoutNavSection:

  private final case class DemoJob(
      id: String,
      titleEn: String,
      titleCs: String,
      substrate: String,
      quantity: String,
      statusEn: String,
      statusCs: String,
      tone: BadgeTone
  )

  private val demoJobs: Seq[DemoJob] = Seq(
    DemoJob("PC-2048", "A5 Promo Flyers", "Reklamní letáky A5", "Silk 170 g/m²", "2,500 pcs", "In Press", "V tisku", BadgeTone.Brand),
    DemoJob("PC-2049", "Business Cards", "Vizitky 90×50 mm", "Matt 350 g/m²", "500 pcs", "Preflight OK", "Preflight OK", BadgeTone.Emerald),
    DemoJob("PC-2050", "Roll-up Banner", "Roll-up banner 85×200", "Frontlit 510 g/m²", "4 pcs", "On Hold", "Pozastaveno", BadgeTone.Amber)
  )

  def render(env: CatalogEnv): Node =
    val editingCard = VarRef(false)
    val activeStep  = VarRef(1)
    val stepOnHold  = VarRef(false)
    val selectedJob = VarRef(demoJobs.head.id)

    div(
      stackLg,
      // 1. Accordion & Details
      CatalogUi.demoCard(
        title = env.trNode("Accordion & Details", "Accordion a Details (Rozbalovací panely)"),
        description = Some(
          env.trNode(
            "Single-expand Accordion for FAQ / print specifications and standalone Details disclosure panel.",
            "Jednorázově rozbalovací Accordion pro FAQ či specifikace tisku a samostatný panel Details."
          )
        )
      )(
        div(
          stackMd,
          div(
            display.contents,
            child <-- env.locale.map { loc =>
              Accordion.render(
                items = Seq(
                  Accordion.Item(
                    id = "bleed",
                    title = span(env.tr("Bleed & safe margin requirements", "Požadavky na spadávku a bezpečnou zónu")(loc)),
                    icon = Some(Icon.Scissors),
                    badge = Some(Badges.badge("3 mm", BadgeTone.Brand)),
                    content = () =>
                      p(
                        mutedText,
                        env.tr(
                          "Extend full-bleed backgrounds 3 mm past the trim box on all four sides and keep critical text at least 4 mm inside the trim edge.",
                          "Přesah pozadí veďte 3 mm za linii ořezu ze všech čtyř stran a důležité texty umístěte alespoň 4 mm od okraje."
                        )(loc)
                      )
                  ),
                  Accordion.Item(
                    id = "color",
                    title = span(env.tr("Color space & ICC profiles", "Barevný prostor a ICC profily")(loc)),
                    icon = Some(Icon.Palette),
                    badge = Some(Badges.badge("CMYK", BadgeTone.Emerald)),
                    content = () =>
                      p(
                        mutedText,
                        env.tr(
                          "Supply CMYK PDF/X-4 artwork with Coated FOGRA39 for gloss/silk stocks or PSO Uncoated for offset papers.",
                          "Dodávejte tisková data v CMYK PDF/X-4 s profilem Coated FOGRA39 pro křídové papíry nebo PSO Uncoated pro ofset."
                        )(loc)
                      )
                  ),
                  Accordion.Item(
                    id = "spot",
                    title = span(env.tr("Spot cut contours & white ink layers", "Přímé barvy pro výsek a bílou barvu")(loc)),
                    icon = Some(Icon.Layers),
                    badge = Some(Badges.badge(env.tr("Optional", "Volitelné")(loc), BadgeTone.Neutral)),
                    content = () =>
                      p(
                        mutedText,
                        env.tr(
                          "Name vector die-cut paths `CutContour` with overprint stroke enabled so RIP workflows separate cut lines automatically.",
                          "Vektorové řezné cesty pojmenujte `CutContour` se zapnutým přetiskem tahu, aby je RIP oddělil automaticky."
                        )(loc)
                      )
                  )
                ),
                initialOpen = Set("bleed"),
                multiple = false
              )
            }
          ),
          div(
            display.contents,
            child <-- env.locale.map { loc =>
              Details.render(
                summary = span(env.tr("Standalone Details · Preflight technical checklist", "Samostatný Details · Technický checklist preflightu")(loc)),
                initialOpen = false,
                badge = Some(Badges.badge(env.tr("3 checks", "3 kontroly")(loc), BadgeTone.Neutral)),
                icon = Some(Icon.FileText)
              )(
                div(
                  stackXs,
                  span(smallText, env.tr("• All fonts outlined or embedded as subsets.", "• Všechna písma převedena na křivky nebo vložena.")(loc)),
                  span(smallText, env.tr("• Raster images >= 300 DPI at 1:1 print scale.", "• Rastrové obrázky >= 300 DPI v měřítku 1:1.")(loc)),
                  span(smallText, env.tr("• Total ink coverage (TAC) under 300%.", "• Celkové pokrytí barvou (TAC) pod 300 %.")(loc))
                )
              )
            }
          )
        )
      ),

      // 2. Card & SectionCard
      CatalogUi.demoCard(
        title = env.trNode("Card & SectionCard", "Card a SectionCard (Karty a sekce)"),
        description = Some(
          env.trNode(
            "Standard elevated Card and titled SectionCard with icon tile, live editing highlight ring, and footer action bar.",
            "Standardní karta Card a sekční karta SectionCard s ikonou, živým zvýrazněním režimu úprav a patičkou s akcemi."
          )
        )
      )(
        FormLayout.grid(columns = 2)(
          Card.render(
            title = Some(env.trNode("Standard Card", "Standardní Card")),
            subtitle = Some(env.trNode("Optional header, actions, and footer bar", "Volitelná hlavička, akce a patička")),
            actions = Badges.badge("Active", BadgeTone.Emerald),
            footer = Some(
              div(
                rowBetween,
                width := "100%",
                span(smallText, env.trNode("Updated 5 min ago", "Aktualizováno před 5 min")),
                Button.render(
                  label = env.trNode("Inspect", "Zobrazit"),
                  onClick = env.locale.current.flatMap(loc =>
                    env.toast.push(env.tr("Opened card details.", "Otevřen detail karty.")(loc), ToastTone.Info).unit
                  ),
                  variant = Button.Variant.Ghost,
                  size = Button.Size.Sm
                )
              )
            )
          )(
            p(
              mutedText,
              env.trNode(
                "Use Card.render for standalone dashboard blocks, summary widgets, and grouped content.",
                "Použijte Card.render pro samostatné bloky přehledu, souhrnné widgety a seskupený obsah."
              )
            )
          ),
          div(
            display.contents,
            child <-- editingCard.signal.combineWithFn(env.locale) { (isEditing, loc) =>
              SectionCard.render(
                icon = Icon.Settings,
                title = span(env.tr("SectionCard · Press Settings", "SectionCard · Nastavení tisku")(loc)),
                editing = isEditing,
                actions = Button.render(
                  label = span(
                    if isEditing then env.tr("Exit edit mode", "Ukončit úpravy")(loc)
                    else env.tr("Toggle editing ring", "Zapnout režim úprav")(loc)
                  ),
                  onClick = editingCard.update(!_),
                  variant = if isEditing then Button.Variant.Primary else Button.Variant.Secondary,
                  size = Button.Size.Sm,
                  icon = Some(Icon.Pencil)
                ),
                footer = Some(
                  div(
                    rowBetween,
                    width := "100%",
                    span(
                      smallText,
                      if isEditing then env.tr("Editing ring active (`editing = true`)", "Aktivní rámeček úprav (`editing = true`)")(loc)
                      else env.tr("Read mode (`editing = false`)", "Režim čtení (`editing = false`)")(loc)
                    ),
                    div(
                      rowXs,
                      Button.render(
                        label = span(env.tr("Cancel", "Zrušit")(loc)),
                        onClick = editingCard.set(false),
                        variant = Button.Variant.Ghost,
                        size = Button.Size.Sm
                      ),
                      Button.render(
                        label = span(env.tr("Save", "Uložit")(loc)),
                        onClick = editingCard.set(false) *> env.toast
                          .push(env.tr("Section settings saved.", "Nastavení sekce uloženo.")(loc), ToastTone.Success)
                          .unit,
                        variant = Button.Variant.Primary,
                        size = Button.Size.Sm,
                        icon = Some(Icon.Check)
                      )
                    )
                  )
                )
              )(
                p(
                  mutedText,
                  env.tr(
                    "SectionCard adds a tinted icon badge and an optional brand focus ring while the user edits inline.",
                    "SectionCard přidává podbarvenou ikonu v hlavičce a volitelný zvýrazněný rámeček během úprav."
                  )(loc)
                )
              )
            }
          )
        )
      ),

      // 3. Stepper (Horizontal Interactive Wizard + Vertical)
      CatalogUi.demoCard(
        title = env.trNode("Stepper (Horizontal Wizard & Vertical)", "Stepper (Horizontální průvodce a vertikální)"),
        description = Some(
          env.trNode(
            "Interactive 4-step production workflow with clickable steps, Previous / Next / Hold controls, plus a vertical timeline showing all 5 statuses.",
            "Interaktivní 4krokový průvodce zakázkou s klikatelnými kroky, ovládáním Zpět / Další / Pozastavit a vertikální osou všech 5 stavů."
          )
        )
      )(
        div(
          stackLg,
          div(
            stackMd,
            div(
              display.contents,
              child <-- activeStep.signal.combineWithFn(stepOnHold.signal, env.locale) { (idx, onHold, loc) =>
                val stepMeta = Seq(
                  (env.tr("Intake", "Příjem")(loc), env.tr("Order received", "Zakázka přijata")(loc)),
                  (env.tr("Prepress", "Předtisk")(loc), env.tr("Preflight & proof", "Kontrola a náhled")(loc)),
                  (env.tr("Press", "Tisk")(loc), env.tr("Offset / digital", "Ofset / digitál")(loc)),
                  (env.tr("Dispatch", "Expedice")(loc), env.tr("Carrier handoff", "Předání dopravci")(loc))
                )
                val steps = stepMeta.zipWithIndex.map { case ((lbl, desc), i) =>
                  val status =
                    if i < idx then Stepper.StepStatus.Done
                    else if i == idx then
                      if onHold then Stepper.StepStatus.Warning else Stepper.StepStatus.Active
                    else Stepper.StepStatus.Upcoming
                  Stepper.Step(
                    label = lbl,
                    status = status,
                    description = Some(desc),
                    onClick = Some(activeStep.set(i) *> stepOnHold.set(false))
                  )
                }
                Stepper.render(steps, vertical = false)
              }
            ),
            div(
              display.contents,
              child <-- activeStep.signal.combineWithFn(stepOnHold.signal, env.locale) { (idx, onHold, loc) =>
                div(
                  rowWrap,
                  Button.render(
                    label = span(env.tr("Previous", "Předchozí")(loc)),
                    onClick = activeStep.update(i => math.max(0, i - 1)) *> stepOnHold.set(false),
                    variant = Button.Variant.Secondary,
                    size = Button.Size.Sm,
                    icon = Some(Icon.ArrowLeft),
                    disabled = Val(idx == 0)
                  ),
                  Button.render(
                    label = span(env.tr("Next", "Další")(loc)),
                    onClick = activeStep.update(i => math.min(3, i + 1)) *> stepOnHold.set(false),
                    variant = Button.Variant.Primary,
                    size = Button.Size.Sm,
                    icon = Some(Icon.ArrowRight),
                    disabled = Val(idx == 3)
                  ),
                  Button.render(
                    label = span(
                      if onHold then env.tr("Resume step", "Obnovit krok")(loc)
                      else env.tr("Hold (Warning)", "Pozastavit (Varování)")(loc)
                    ),
                    onClick = stepOnHold.update(!_),
                    variant = if onHold then Button.Variant.Success else Button.Variant.Secondary,
                    size = Button.Size.Sm,
                    icon = Some(if onHold then Icon.Play else Icon.Pause)
                  ),
                  Button.render(
                    label = span(env.tr("Reset", "Resetovat")(loc)),
                    onClick = activeStep.set(0) *> stepOnHold.set(false),
                    variant = Button.Variant.Ghost,
                    size = Button.Size.Sm,
                    icon = Some(Icon.Refresh)
                  )
                )
              }
            )
          ),
          div(
            paddingTop := "12px",
            borderTop  := s"1px solid $edge",
            stackSm,
            span(labelStyle, env.trNode("Vertical Stepper (All 5 statuses)", "Vertikální Stepper (Všech 5 stavů)")),
            div(
              display.contents,
              child <-- env.locale.map { loc =>
                Stepper.render(
                  steps = Seq(
                    Stepper.Step(
                      env.tr("Order confirmed", "Objednávka potvrzena")(loc),
                      Stepper.StepStatus.Done,
                      Some(env.tr("Paid via invoice #2026-0412", "Uhrazeno fakturou #2026-0412")(loc))
                    ),
                    Stepper.Step(
                      env.tr("Preflight inspection", "Kontrola předtisku")(loc),
                      Stepper.StepStatus.Active,
                      Some(env.tr("Operator reviewing spot varnish mask", "Operátor kontroluje masku parciálního laku")(loc))
                    ),
                    Stepper.Step(
                      env.tr("Paper stock check", "Kontrola papíru")(loc),
                      Stepper.StepStatus.Warning,
                      Some(env.tr("Silk 300 g/m² low stock — restock at 14:00", "Silk 300 g/m² dochází — doplnění ve 14:00")(loc))
                    ),
                    Stepper.Step(
                      env.tr("Die-cut tool verification", "Ověření výsekové formy")(loc),
                      Stepper.StepStatus.Error,
                      Some(env.tr("Missing CutContour path on page 2", "Chybí cesta CutContour na straně 2")(loc))
                    ),
                    Stepper.Step(
                      env.tr("Courier dispatch", "Předání kurýrovi")(loc),
                      Stepper.StepStatus.Upcoming,
                      Some(env.tr("Scheduled after press completion", "Naplánováno po dokončení tisku")(loc))
                    )
                  ),
                  vertical = true
                )
              }
            )
          )
        )
      ),

      // 4. SplitLayout
      CatalogUi.demoCard(
        title = env.trNode("SplitLayout (Draggable & Keyboard-Resizable)", "SplitLayout (Plynule měnitelná šířka)"),
        description = Some(
          env.trNode(
            "Drag the divider or focus it and press ArrowLeft / ArrowRight (double-click resets). Persisted under splitId = \"catalog.demo\".",
            "Táhněte oddělovač myší nebo na něj přejděte klávesnicí a použijte šipky vlevo/vpravo (dvojklik resetuje). Uloženo pod splitId = \"catalog.demo\"."
          )
        )
      )(
        div(
          stackSm,
          div(
            rowBetween,
            flexWrap := "wrap",
            div(
              rowSm,
              span(smallText, env.trNode("Primary width:", "Šířka levého panelu:")),
              code(
                display         := "inline-flex",
                padding         := "2px 8px",
                borderRadius    := "6px",
                backgroundColor := surfaceAlt,
                border          := s"1px solid $edge",
                fontFamily      := monoStack,
                fontSize        := "12px",
                color           := ink,
                child.text <-- SplitRatio.current("catalog.demo").map(p => s"$p%")
              )
            ),
            Button.render(
              label = env.trNode("Reset split", "Obnovit poměr"),
              onClick = SplitRatio.reset("catalog.demo"),
              variant = Button.Variant.Ghost,
              size = Button.Size.Sm,
              icon = Some(Icon.Refresh)
            )
          ),
          SplitLayout.render(
            splitId = "catalog.demo",
            locale = env.locale,
            primary = div(
              padding         := "12px",
              borderRadius    := "12px",
              border          := s"1px solid $edge",
              backgroundColor := surfaceAlt,
              stackXs,
              span(labelStyle, env.trNode("Queue (Primary)", "Fronta (Levý panel)")),
              div(
                display.contents,
                child <-- selectedJob.signal.combineWithFn(env.locale) { (curId, loc) =>
                  div(
                    stackXs,
                    demoJobs.map { job =>
                      val active = job.id == curId
                      button(
                        typ             := "button",
                        width           := "100%",
                        padding         := "10px 12px",
                        borderRadius    := "10px",
                        border          := s"1px solid ${if active then brand else edge}",
                        backgroundColor := (if active then brandSoft else surface),
                        cursor          := "pointer",
                        textAlign       := "left",
                        rowBetween,
                        onClick.run(selectedJob.set(job.id)),
                        div(
                          stackXs,
                          span(fontWeight := "700", fontSize := "13px", color := ink, s"${job.id} · ${env.tr(job.titleEn, job.titleCs)(loc)}"),
                          span(smallText, s"${job.substrate} · ${job.quantity}")
                        ),
                        Badges.badge(env.tr(job.statusEn, job.statusCs)(loc), job.tone)
                      )
                    }
                  )
                }
              )
            ),
            secondary = div(
              padding         := "14px",
              borderRadius    := "12px",
              border          := s"1px solid $edge",
              backgroundColor := surface,
              stackSm,
              child <-- selectedJob.signal.combineWithFn(env.locale) { (curId, loc) =>
                val job = demoJobs.find(_.id == curId).getOrElse(demoJobs.head)
                div(
                  stackSm,
                  div(
                    rowBetween,
                    span(fontWeight := "800", fontSize := "15px", color := ink, s"${job.id} — ${env.tr(job.titleEn, job.titleCs)(loc)}"),
                    Badges.badge(env.tr(job.statusEn, job.statusCs)(loc), job.tone)
                  ),
                  p(
                    mutedText,
                    env.tr(
                      "Resize the divider to see both panes adapt smoothly. On viewports <= 960px, SplitLayout automatically stacks vertically.",
                      "Posunem oddělovače uvidíte plynulé přizpůsobení obou panelů. Na šířkách <= 960 px se SplitLayout automaticky poskládá pod sebe."
                    )(loc)
                  ),
                  KeyValueList.render(
                    Seq(
                      KeyValueList.Entry(span(env.tr("Substrate", "Materiál")(loc)), span(job.substrate)),
                      KeyValueList.Entry(span(env.tr("Quantity", "Náklad")(loc)), span(job.quantity))
                    )
                  )
                )
              }
            )
          )
        )
      ),

      // 5. Breadcrumbs & KeyValueList
      CatalogUi.demoCard(
        title = env.trNode("Breadcrumbs & KeyValueList", "Breadcrumbs a KeyValueList (Drobečková navigace a přehled)"),
        description = Some(
          env.trNode(
            "Accessible navigation trail with clickable ancestor links and a responsive metadata summary grid.",
            "Přístupná drobečková navigace s klikatelnými úrovněmi a responzivní mřížka metadat."
          )
        )
      )(
        div(
          stackMd,
          div(
            display.contents,
            child <-- env.locale.map { loc =>
              def navToast(en: String, cs: String): UIO[Unit] =
                env.toast.push(env.tr(s"Navigated to: $en", s"Přejito na: $cs")(loc), ToastTone.Info).unit

              Breadcrumbs.render(
                crumbs = Seq(
                  Breadcrumbs.Crumb(span(env.tr("Catalog", "Katalog")(loc)), Some(navToast("Catalog", "Katalog"))),
                  Breadcrumbs.Crumb(span(env.tr("Marketing Print", "Marketingový tisk")(loc)), Some(navToast("Marketing Print", "Marketingový tisk"))),
                  Breadcrumbs.Crumb(span(env.tr("Flyers & Leaflets", "Letáky a prospekty")(loc)), Some(navToast("Flyers & Leaflets", "Letáky a prospekty"))),
                  Breadcrumbs.Crumb(span(env.tr("A5 Silk 170 g/m²", "A5 Křída 170 g/m²")(loc)))
                ),
                ariaLabel = env.tr("Catalog breadcrumb", "Drobečková navigace katalogu")(loc)
              )
            }
          ),
          div(
            display.contents,
            child <-- env.locale.map { loc =>
              KeyValueList.render(
                entries = Seq(
                  KeyValueList.Entry(span(env.tr("Order ID", "Číslo zakázky")(loc)), CatalogUi.codeChip("ORD-2026-0148")),
                  KeyValueList.Entry(span(env.tr("Customer", "Zákazník")(loc)), span("Nordic Coffee Roasters s.r.o.")),
                  KeyValueList.Entry(span(env.tr("Substrate", "Materiál")(loc)), span("Silk Coated 170 g/m²")),
                  KeyValueList.Entry(span(env.tr("Trim format", "Čistý formát")(loc)), span("148 × 210 mm (+3 mm bleed)")),
                  KeyValueList.Entry(span(env.tr("Turnaround", "Termín výroby")(loc)), span(env.tr("Express · Next business day", "Expres · Další pracovní den")(loc))),
                  KeyValueList.Entry(
                    span(env.tr("Status", "Stav")(loc)),
                    Badges.badge(env.tr("Ready for press", "Připraveno k tisku")(loc), BadgeTone.Emerald)
                  )
                )
              )
            }
          )
        )
      )
    )
end LayoutNavSection
