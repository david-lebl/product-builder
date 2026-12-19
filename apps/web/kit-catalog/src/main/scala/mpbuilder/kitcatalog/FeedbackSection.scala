package mpbuilder.kitcatalog

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Badges.BadgeTone
import mpbuilder.ui.kit.components.ConfirmDialog.DialogTone
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import zio.*

object FeedbackSection:

  def render(env: CatalogEnv): Node =
    val lastReason   = VarRef[Option[String]](None)
    val activeDialog = VarRef[Option[Dialog.Size]](None)
    val activeDrawer = VarRef[Option[Drawer.Placement]](None)

    val popStartHandle = Popover.Handle()
    val popEndHandle   = Popover.Handle()
    val alertDismissed = VarRef(false)
    val progressPct    = VarRef(45.0)
    val meterUsage     = VarRef(62.0)

    div(
      stackLg,
      // 1. Tooltips
      CatalogUi.demoCard(
        title = env.trNode("Tooltips (Tooltip.wrap & Tooltip.help)", "Tooltipy (Tooltip.wrap a Tooltip.help)"),
        description = Some(
          env.trNode(
            "Hover or focus any trigger below to test Top, Bottom, Left, and Right placements plus the compact (?) help trigger.",
            "Najeďte myší nebo přejděte klávesnicí na prvky níže pro zobrazení tooltipů ve všech směrech a ikony nápovědy (?)."
          )
        )
      )(
        div(
          stackMd,
          div(
            rowWrap,
            gap := "12px",
            Tooltip.wrap(
              env.trSig("Tooltip placed above the trigger", "Tooltip umístěný nad prvkem"),
              Tooltip.Placement.Top
            )(
              button(typ := "button", cls := "mp-btn mp-btn-secondary mp-btn-sm", env.trNode("Top", "Nahoře"))
            ),
            Tooltip.wrap(
              env.trSig("Tooltip placed below the trigger", "Tooltip umístěný pod prvkem"),
              Tooltip.Placement.Bottom
            )(
              button(typ := "button", cls := "mp-btn mp-btn-secondary mp-btn-sm", env.trNode("Bottom", "Dole"))
            ),
            Tooltip.wrap(
              env.trSig("Tooltip placed to the left", "Tooltip umístěný vlevo"),
              Tooltip.Placement.Left
            )(
              button(typ := "button", cls := "mp-btn mp-btn-secondary mp-btn-sm", env.trNode("Left", "Vlevo"))
            ),
            Tooltip.wrap(
              env.trSig("Tooltip placed to the right", "Tooltip umístěný vpravo"),
              Tooltip.Placement.Right
            )(
              button(typ := "button", cls := "mp-btn mp-btn-secondary mp-btn-sm", env.trNode("Right", "Vpravo"))
            )
          ),
          div(
            rowSm,
            span(labelStyle, env.trNode("Bleed margin (3 mm)", "Spadávka (3 mm)")),
            Tooltip.help(
              env.trSig(
                "Extend background graphics 3 mm beyond the trim edge so white slivers never appear after cutting.",
                "Přesah grafiky 3 mm za linii řezu zabrání bílým okrajům po ořezu."
              ),
              Tooltip.Placement.Top,
              env.locale
            )
          )
        )
      ),

      // 2. Popover
      CatalogUi.demoCard(
        title = env.trNode("Popover (BottomStart & BottomEnd)", "Popover (Plovoucí panely BottomStart a BottomEnd)"),
        description = Some(
          env.trNode(
            "Anchored floating panels with click-outside and Escape-key dismissal for rich filters, previews, and quick actions.",
            "Ukotvené plovoucí panely se zavíráním kliknutím mimo oblast nebo klávesou Escape pro filtry, náhledy a rychlé akce."
          )
        )
      )(
        div(
          rowBetween,
          flexWrap := "wrap",
          gap      := "12px",
          Popover.render(
            handle = popStartHandle,
            placement = Popover.Placement.BottomStart,
            trigger = h =>
              Button.render(
                label = env.trNode("BottomStart Popover", "Popover vlevo dole (BottomStart)"),
                onClick = h.toggle,
                variant = Button.Variant.Secondary,
                size = Button.Size.Sm,
                icon = Some(Icon.Filter)
              )
          ) { h =>
            div(
              stackSm,
              minWidth := "260px",
              div(
                rowBetween,
                span(fontWeight := "700", fontSize := "13.5px", color := ink, env.trNode("Quick filter presets", "Rychlé předvolby filtrů")),
                button(
                  typ := "button",
                  cls := "mp-icon-btn mp-icon-btn-sm",
                  aria.label <-- env.trSig("Close popover", "Zavřít popover"),
                  onClick.run(h.close),
                  Icons(Icon.Close, 14)
                )
              ),
              p(
                smallText,
                env.trNode(
                  "Apply a saved production queue filter or press Escape to close.",
                  "Použijte uložený filtr výrobní fronty nebo zavřete klávesou Escape."
                )
              ),
              div(
                rowWrap,
                Button.render(
                  label = env.trNode("Rush orders", "Expresní zakázky"),
                  onClick = h.close *> env.locale.current.flatMap(loc =>
                    env.toast.push(env.tr("Applied filter: Rush orders", "Použit filtr: Expresní zakázky")(loc), ToastTone.Info).unit
                  ),
                  variant = Button.Variant.Primary,
                  size = Button.Size.Sm
                ),
                Button.render(
                  label = env.trNode("Close", "Zavřít"),
                  onClick = h.close,
                  variant = Button.Variant.Ghost,
                  size = Button.Size.Sm
                )
              )
            )
          },
          Popover.render(
            handle = popEndHandle,
            placement = Popover.Placement.BottomEnd,
            trigger = h =>
              Button.render(
                label = env.trNode("BottomEnd Popover", "Popover vpravo dole (BottomEnd)"),
                onClick = h.toggle,
                variant = Button.Variant.Primary,
                size = Button.Size.Sm,
                icon = Some(Icon.Info)
              )
          ) { h =>
            div(
              stackSm,
              minWidth := "270px",
              div(
                rowBetween,
                span(fontWeight := "700", fontSize := "13.5px", color := ink, env.trNode("Job #PC-2048 Summary", "Souhrn zakázky #PC-2048")),
                Badges.badge("300 DPI", BadgeTone.Emerald)
              ),
              div(
                stackXs,
                div(rowBetween, span(smallText, env.trNode("Substrate", "Materiál")), span(fontSize := "12.5px", fontWeight := "600", "Silk 300 g/m²")),
                div(rowBetween, span(smallText, env.trNode("Quantity", "Náklad")), span(fontSize := "12.5px", fontWeight := "600", "2,500 pcs")),
                div(rowBetween, span(smallText, env.trNode("Press", "Tiskový stroj")), span(fontSize := "12.5px", fontWeight := "600", "Indigo 15K"))
              ),
              div(
                rowBetween,
                Button.render(
                  label = env.trNode("Approve proof", "Schválit náhled"),
                  onClick = h.close *> env.locale.current.flatMap(loc =>
                    env.toast.push(env.tr("Proof approved for #PC-2048.", "Náhled pro #PC-2048 schválen.")(loc), ToastTone.Success).unit
                  ),
                  variant = Button.Variant.Success,
                  size = Button.Size.Sm,
                  icon = Some(Icon.Check)
                ),
                Button.render(
                  label = env.trNode("Close", "Zavřít"),
                  onClick = h.close,
                  variant = Button.Variant.Secondary,
                  size = Button.Size.Sm
                )
              )
            )
          }
        )
      ),

      // 3. Alert (4 Tones, Dismissible, Action & Compact)
      CatalogUi.demoCard(
        title = env.trNode("Alert (Info, Success, Warning, Danger & Compact)", "Alert (Info, Success, Warning, Danger a kompaktní)"),
        description = Some(
          env.trNode(
            "Structured feedback banners with semantic icons, optional action slot, dismiss button, and compact inline density.",
            "Strukturovaná upozornění se sémantickými ikonami, volitelnou akcí, tlačítkem pro zavření a kompaktní variantou."
          )
        )
      )(
        div(
          stackSm,
          Alert.render(
            tone = Alert.Tone.Info,
            title = Some(env.trNode("ICC profile conversion enabled", "Automatická konverze ICC profilu")),
            body = p(
              smallText,
              env.trNode(
                "RGB assets are converted to Coated FOGRA39 before plate generation.",
                "Podklady v RGB budou před osvitem automaticky převedeny do profilu Coated FOGRA39."
              )
            ),
            action = Some(
              Button.render(
                label = env.trNode("Color guide", "Průvodce barvami"),
                onClick = env.locale.current.flatMap(loc =>
                  env.toast.push(env.tr("Opened color profile guide.", "Otevřen průvodce barevnými profily.")(loc), ToastTone.Info).unit
                ),
                variant = Button.Variant.Secondary,
                size = Button.Size.Sm
              )
            ),
            locale = env.locale
          ),
          Alert.render(
            tone = Alert.Tone.Success,
            title = Some(env.trNode("Preflight checks passed", "Kontrola předtisku proběhla úspěšně")),
            body = p(
              smallText,
              env.trNode(
                "All fonts are embedded, trim boxes match 90 × 50 mm, and bleed is 3 mm on all edges.",
                "Všechna písma jsou vložena, čistý formát odpovídá 90 × 50 mm a spadávka je 3 mm na všech stranách."
              )
            ),
            locale = env.locale
          ),
          div(
            display.contents,
            child <-- alertDismissed.signal.combineWithFn(env.locale) { (dismissed, loc) =>
              if dismissed then
                div(
                  rowSm,
                  span(smallText, env.tr("Warning alert dismissed.", "Varovný alert byl zavřen.")(loc)),
                  Button.render(
                    label = span(env.tr("Restore alert", "Obnovit alert")(loc)),
                    onClick = alertDismissed.set(false),
                    variant = Button.Variant.Secondary,
                    size = Button.Size.Sm,
                    icon = Some(Icon.Refresh)
                  )
                )
              else
                Alert.render(
                  tone = Alert.Tone.Warning,
                  title = Some(span(env.tr("Dismissible warning: Low image DPI", "Zavíratelné varování: Nízké DPI obrázku")(loc))),
                  body = p(
                    smallText,
                    env.tr(
                      "Hero banner on page 2 is 150 DPI. Click × to dismiss, then restore it.",
                      "Hlavní obrázek na straně 2 má 150 DPI. Kliknutím na × jej zavřete a poté můžete obnovit."
                    )(loc)
                  ),
                  onDismiss = Some(alertDismissed.set(true)),
                  locale = env.locale
                )
            }
          ),
          Alert.render(
            tone = Alert.Tone.Danger,
            title = Some(env.trNode("Upload rejected: Corrupt PDF xref table", "Nahrávání zamítnuto: Poškozený soubor PDF")),
            body = p(
              smallText,
              env.trNode(
                "Re-export the artwork as PDF/X-4 and retry the upload.",
                "Exportujte tisková data znovu jako PDF/X-4 a opakujte nahrání."
              )
            ),
            action = Some(
              Button.render(
                label = env.trNode("Retry", "Zkusit znovu"),
                onClick = env.locale.current.flatMap(loc =>
                  env.toast.push(env.tr("Retrying artwork upload…", "Opakuji nahrávání podkladů…")(loc), ToastTone.Warning).unit
                ),
                variant = Button.Variant.Danger,
                size = Button.Size.Sm,
                icon = Some(Icon.Refresh)
              )
            ),
            locale = env.locale
          ),
          Alert.render(
            tone = Alert.Tone.Info,
            body = span(
              smallText,
              env.trNode(
                "Compact inline alert variant (`compact = true`) for tight sidebars, cards, and inspector drawers.",
                "Kompaktní varianta alertu (`compact = true`) pro úzké panely, karty a inspektory."
              )
            ),
            compact = true,
            locale = env.locale
          )
        )
      ),

      // 4. ProgressBar & Meter
      CatalogUi.demoCard(
        title = env.trNode("ProgressBar & Meter", "ProgressBar a Meter (Průběh a využití)"),
        description = Some(
          env.trNode(
            "Determinate & indeterminate ProgressBar plus threshold-colored Meter (Emerald < 75%, Amber >= 75%, Rose >= 95%).",
            "Určitý a neurčitý ProgressBar a prahově barevný Meter (Emerald < 75 %, Amber >= 75 %, Rose >= 95 %)."
          )
        )
      )(
        div(
          stackMd,
          FormLayout.grid(columns = 2)(
            div(
              stackSm,
              div(
                display.contents,
                child <-- progressPct.signal.combineWithFn(env.locale) { (pct, loc) =>
                  val tone = if pct >= 100.0 then ProgressBar.Tone.Emerald else ProgressBar.Tone.Brand
                  ProgressBar.render(
                    value = Some(pct),
                    label = Some(span(env.tr("Preflight & RIP rendering", "Preflight a RIP zpracování")(loc))),
                    valueText = Some(s"${pct.toInt}%"),
                    tone = tone
                  )
                }
              ),
              div(
                rowWrap,
                Button.render(
                  label = span("−15%"),
                  onClick = progressPct.update(v => math.max(0.0, v - 15.0)),
                  variant = Button.Variant.Secondary,
                  size = Button.Size.Sm
                ),
                Button.render(
                  label = span("+15%"),
                  onClick = progressPct.update(v => math.min(100.0, v + 15.0)),
                  variant = Button.Variant.Primary,
                  size = Button.Size.Sm
                )
              ),
              ProgressBar.render(
                value = None,
                label = Some(env.trNode("Indeterminate background sync", "Neurčitá synchronizace na pozadí")),
                tone = ProgressBar.Tone.Brand,
                compact = true
              )
            ),
            div(
              stackSm,
              div(
                display.contents,
                child <-- meterUsage.signal.combineWithFn(env.locale) { (used, loc) =>
                  val statusText =
                    if used >= 95.0 then env.tr("Over limit", "Překročen limit")(loc)
                    else if used >= 75.0 then env.tr("Approaching limit", "Blíží se limitu")(loc)
                    else env.tr("Healthy", "V pořádku")(loc)
                  Meter.render(
                    value = used,
                    max = 100.0,
                    warnAt = 75.0,
                    dangerAt = 95.0,
                    label = Some(span(env.tr(s"B2B credit limit ($statusText)", s"B2B kreditní limit ($statusText)")(loc))),
                    valueText = Some(s"${used.toInt}% / 100%")
                  )
                }
              ),
              div(
                display.contents,
                child <-- env.locale.map { loc =>
                  div(
                    rowWrap,
                    Button.render(
                      label = span(env.tr("Healthy (48%)", "V pořádku (48 %)")(loc)),
                      onClick = meterUsage.set(48.0),
                      variant = Button.Variant.Secondary,
                      size = Button.Size.Sm
                    ),
                    Button.render(
                      label = span(env.tr("Warning (82%)", "Varování (82 %)")(loc)),
                      onClick = meterUsage.set(82.0),
                      variant = Button.Variant.Secondary,
                      size = Button.Size.Sm
                    ),
                    Button.render(
                      label = span(env.tr("Over-limit (98%)", "Překročeno (98 %)")(loc)),
                      onClick = meterUsage.set(98.0),
                      variant = Button.Variant.Danger,
                      size = Button.Size.Sm
                    )
                  )
                }
              )
            )
          )
        )
      ),

      // 5. Badges & Alert Banners
      CatalogUi.demoCard(
        title = env.trNode("Badges & Alert Banners", "Štítky (Badges) a upozornění (Alert Banners)"),
        description = Some(
          env.trNode(
            "All five semantic BadgeTones and structured multi-line alert banners.",
            "Všech pět sémantických tónů štítků a víceřádkové informační bannery."
          )
        )
      )(
        div(
          stackMd,
          div(
            display.contents,
            child <-- env.locale.map { loc =>
              div(
                rowWrap,
                Badges.badge(env.tr("Brand", "Značka (Brand)")(loc), BadgeTone.Brand),
                Badges.badge(env.tr("Emerald · Ready", "Emerald · Připraveno")(loc), BadgeTone.Emerald),
                Badges.badge(env.tr("Amber · On Hold", "Amber · Pozastaveno")(loc), BadgeTone.Amber),
                Badges.badge(env.tr("Rose · Action Required", "Rose · Vyžaduje akci")(loc), BadgeTone.Rose),
                Badges.badge(env.tr("Neutral · Draft", "Neutral · Koncept")(loc), BadgeTone.Neutral)
              )
            }
          ),
          div(
            display.contents,
            child <-- env.locale.map { loc =>
              FormLayout.grid(columns = 2)(
                Badges.alertBanner(
                  BadgeTone.Brand,
                  span(env.tr("Prepress notice", "Informace k předtisku")(loc)),
                  List(
                    env.tr("ICC profile Coated FOGRA39 will be applied automatically.", "Profil Coated FOGRA39 bude použit automaticky.")(loc),
                    env.tr("Spot varnish channel detected on page 1.", "Na straně 1 byl detekován parciální lak.")(loc)
                  )
                ),
                Badges.alertBanner(
                  BadgeTone.Emerald,
                  span(env.tr("Preflight passed", "Kontrola předtisku proběhla úspěšně")(loc)),
                  List(
                    env.tr("All fonts embedded, 300 DPI verified.", "Všechna písma vložena, rozlišení 300 DPI ověřeno.")(loc)
                  )
                ),
                Badges.alertBanner(
                  BadgeTone.Amber,
                  span(env.tr("Low resolution warning", "Varování nízkého rozlišení")(loc)),
                  List(
                    env.tr("Logo image is 145 DPI (recommended >= 300 DPI).", "Logo má 145 DPI (doporučeno alespoň 300 DPI).")(loc)
                  )
                ),
                Badges.alertBanner(
                  BadgeTone.Rose,
                  span(env.tr("Missing bleed area", "Chybí spadávka")(loc)),
                  List(
                    env.tr("Page 2 artwork stops at trim box; add 3 mm bleed.", "Grafika na straně 2 končí u ořezu; přidejte 3 mm spadávku.")(loc)
                  )
                )
              )
            }
          )
        )
      ),

      // 3. Stacked Multi-Tone Toast & ConfirmDialog
      CatalogUi.demoCard(
        title = env.trNode("Stacked Multi-Tone Toast & ConfirmDialog", "Víceúrovňový Toast a ConfirmDialog"),
        description = Some(
          env.trNode(
            "Push Success, Info, Warning (with Undo action), and Error toasts into Controls.toastStack, or open a ConfirmDialog with a required reason field.",
            "Přidávejte notifikace Success, Info, Warning (s tlačítkem Zpět) a Error do zásobníku Controls.toastStack nebo otevřete ConfirmDialog s povinným důvodem."
          )
        )
      )(
        div(
          stackMd,
          div(
            display.contents,
            child <-- env.locale.map { loc =>
              div(
                rowWrap,
                Button.render(
                  label = span(env.tr("Success Toast", "Úspěch (Success)")(loc)),
                  onClick = env.toast
                    .push(
                      env.tr("Saved changes to catalog item.", "Změny v katalogu byly uloženy.")(loc),
                      ToastTone.Success
                    )
                    .unit,
                  variant = Button.Variant.Success,
                  size = Button.Size.Sm,
                  icon = Some(Icon.CheckCircle)
                ),
                Button.render(
                  label = span(env.tr("Info Toast", "Informace (Info)")(loc)),
                  onClick = env.toast
                    .push(
                      env.tr("Preflight report is ready for review.", "Protokol preflightu je připraven ke kontrole.")(loc),
                      ToastTone.Info
                    )
                    .unit,
                  variant = Button.Variant.Secondary,
                  size = Button.Size.Sm,
                  icon = Some(Icon.Info)
                ),
                Button.render(
                  label = span(env.tr("Warning + Undo", "Varování + Zpět")(loc)),
                  onClick = env.toast
                    .push(
                      message = env.tr("Order #1042 moved to archive.", "Zakázka #1042 přesunuta do archivu.")(loc),
                      tone = ToastTone.Warning,
                      actionLabel = Some(env.tr("Undo", "Zpět")(loc)),
                      onAction = Some(
                        env.toast
                          .push(
                            env.tr("Order #1042 restored from archive.", "Zakázka #1042 byla obnovena z archivu.")(loc),
                            ToastTone.Success
                          )
                          .unit
                      )
                    )
                    .unit,
                  variant = Button.Variant.Secondary,
                  size = Button.Size.Sm,
                  icon = Some(Icon.AlertTriangle)
                ),
                Button.render(
                  label = span(env.tr("Error Toast", "Chyba (Error)")(loc)),
                  onClick = env.toast
                    .push(
                      env.tr("Upload failed: PDF exceeds 250 MB limit.", "Nahrávání selhalo: PDF přesahuje limit 250 MB.")(loc),
                      ToastTone.Error
                    )
                    .unit,
                  variant = Button.Variant.Danger,
                  size = Button.Size.Sm,
                  icon = Some(Icon.XCircle)
                ),
                Button.render(
                  label = span(env.tr("Dismiss all", "Zavřít vše")(loc)),
                  onClick = env.toast.dismiss,
                  variant = Button.Variant.Ghost,
                  size = Button.Size.Sm
                ),
                Button.render(
                  label = span(env.tr("Open ConfirmDialog (Required Reason)", "Otevřít ConfirmDialog (povinný důvod)")(loc)),
                  onClick = env.confirmDialog.open(
                    ConfirmDialog.Config(
                      title = env.tr("Cancel production order?", "Zrušit výrobní zakázku?")(loc),
                      message = env.tr(
                        "This will halt press scheduling and notify the customer. Please provide a reason for the audit log.",
                        "Tímto pozastavíte tisk a odešlete zákazníkovi upozornění. Uveďte prosím důvod do záznamu."
                      )(loc),
                      confirmLabel = env.tr("Cancel order", "Zrušit zakázku")(loc),
                      cancelLabel = env.tr("Keep order", "Ponechat")(loc),
                      tone = DialogTone.Danger,
                      reasonLabel = Some(env.tr("Cancellation reason", "Důvod zrušení")(loc)),
                      reasonPlaceholder = Some(env.tr("e.g. Customer requested artwork revision", "např. Zákazník požádal o opravu dat")(loc)),
                      reasonRequired = true,
                      reasonErrorText = env.tr("Please enter a cancellation reason.", "Zadejte prosím důvod zrušení.")(loc),
                      onConfirm = reasonOpt =>
                        lastReason.set(reasonOpt) *> env.toast
                          .push(
                            env.tr(
                              s"Confirmed with reason: ${reasonOpt.getOrElse("-")}",
                              s"Potvrzeno s důvodem: ${reasonOpt.getOrElse("-")}"
                            )(loc),
                            ToastTone.Success
                          )
                          .unit
                    )
                  ),
                  variant = Button.Variant.Danger,
                  size = Button.Size.Sm,
                  icon = Some(Icon.Trash)
                )
              )
            }
          ),
          div(
            display.contents,
            child <-- lastReason.signal.combineWithFn(env.locale) {
              case (Some(r), loc) =>
                div(
                  rowSm,
                  Badges.badge(env.tr("Last confirmed reason", "Poslední potvrzený důvod")(loc), BadgeTone.Emerald),
                  span(smallText, r)
                )
              case (None, _) => emptyNode
            }
          )
        )
      ),

      // 4. Dialog (Sm, Md, Lg)
      CatalogUi.demoCard(
        title = env.trNode("Dialog (Sm, Md & Lg Modals)", "Dialog (Modální okna Sm, Md a Lg)"),
        description = Some(
          env.trNode(
            "Unified accessible modal shell with header, scrollable body, footer actions, Escape-key dismissal, and backdrop click dismissal.",
            "Jednotný přístupný modální dialog s hlavičkou, posuvným obsahem, patičkou a zavíráním klávesou Escape či kliknutím mimo okno."
          )
        )
      )(
        div(
          stackMd,
          div(
            display.contents,
            child <-- env.locale.map { loc =>
              div(
                rowWrap,
                Button.render(
                  label = span(env.tr("Open Small Dialog (Sm)", "Otevřít malý dialog (Sm)")(loc)),
                  onClick = activeDialog.set(Some(Dialog.Size.Sm)),
                  variant = Button.Variant.Secondary,
                  size = Button.Size.Sm,
                  icon = Some(Icon.Layers)
                ),
                Button.render(
                  label = span(env.tr("Open Medium Dialog (Md)", "Otevřít střední dialog (Md)")(loc)),
                  onClick = activeDialog.set(Some(Dialog.Size.Md)),
                  variant = Button.Variant.Primary,
                  size = Button.Size.Sm,
                  icon = Some(Icon.Layers)
                ),
                Button.render(
                  label = span(env.tr("Open Large Dialog (Lg)", "Otevřít velký dialog (Lg)")(loc)),
                  onClick = activeDialog.set(Some(Dialog.Size.Lg)),
                  variant = Button.Variant.Secondary,
                  size = Button.Size.Sm,
                  icon = Some(Icon.Layers)
                )
              )
            }
          ),
          // Small Dialog
          Dialog.render(
            open = activeDialog.signal.map(_.contains(Dialog.Size.Sm)),
            onClose = activeDialog.set(None),
            title = env.trNode("Quick status note (Sm)", "Rychlá poznámka ke stavu (Sm)"),
            size = Dialog.Size.Sm,
            headerLeading = Some(span(color := brand, Icons(Icon.Info, 18))),
            footer = Some(
              div(
                rowSm,
                Button.render(
                  label = env.trNode("Close", "Zavřít"),
                  onClick = activeDialog.set(None),
                  variant = Button.Variant.Secondary,
                  size = Button.Size.Sm
                ),
                Button.render(
                  label = env.trNode("Confirm", "Potvrdit"),
                  onClick = activeDialog.set(None) *> env.locale.current.flatMap(loc =>
                    env.toast.push(env.tr("Small dialog confirmed.", "Malý dialog potvrzen.")(loc), ToastTone.Success).unit
                  ),
                  variant = Button.Variant.Primary,
                  size = Button.Size.Sm
                )
              )
            ),
            locale = env.locale
          )(
            p(
              mutedText,
              env.trNode(
                "Compact Sm modal for short confirmations, quick edits, or single-field prompts. Press Escape or click the backdrop to dismiss.",
                "Kompaktní Sm modální okno pro krátká potvrzení či rychlé úpravy. Stiskněte Escape nebo klikněte mimo okno pro zavření."
              )
            )
          ),
          // Medium Dialog
          Dialog.render(
            open = activeDialog.signal.map(_.contains(Dialog.Size.Md)),
            onClose = activeDialog.set(None),
            title = env.trNode("Production specification (Md)", "Výrobní specifikace (Md)"),
            size = Dialog.Size.Md,
            headerLeading = Some(span(color := brand, Icons(Icon.Printer, 18))),
            footer = Some(
              div(
                rowSm,
                Button.render(
                  label = env.trNode("Cancel", "Zrušit"),
                  onClick = activeDialog.set(None),
                  variant = Button.Variant.Secondary,
                  size = Button.Size.Sm
                ),
                Button.render(
                  label = env.trNode("Release to press", "Odeslat do tisku"),
                  onClick = activeDialog.set(None) *> env.locale.current.flatMap(loc =>
                    env.toast.push(env.tr("Job released to press queue.", "Zakázka zařazena do tiskové fronty.")(loc), ToastTone.Success).unit
                  ),
                  variant = Button.Variant.Primary,
                  size = Button.Size.Sm,
                  icon = Some(Icon.Check)
                )
              )
            ),
            locale = env.locale
          )(
            div(
              stackMd,
              p(
                mutedText,
                env.trNode(
                  "Default Md dialog width works well for forms, preflight summaries, and order review details.",
                  "Výchozí šířka Md je vhodná pro formuláře, přehledy preflightu a kontrolu detailu zakázky."
                )
              ),
              div(
                padding         := "12px 14px",
                borderRadius    := "10px",
                backgroundColor := surfaceAlt,
                border          := s"1px solid $edge",
                stackXs,
                div(rowBetween, span(smallText, env.trNode("Substrate", "Materiál")), span(fontWeight := "600", "Silk Coated 300 g/m²")),
                div(rowBetween, span(smallText, env.trNode("Trim size", "Čistý formát")), span(fontWeight := "600", "90 × 50 mm (+3 mm bleed)")),
                div(rowBetween, span(smallText, env.trNode("Color profile", "Barevný profil")), span(fontWeight := "600", "CMYK FOGRA39"))
              )
            )
          ),
          // Large Dialog
          Dialog.render(
            open = activeDialog.signal.map(_.contains(Dialog.Size.Lg)),
            onClose = activeDialog.set(None),
            title = env.trNode("Imposition & press sheet preview (Lg)", "Náhled vyřazení na tiskový arch (Lg)"),
            size = Dialog.Size.Lg,
            headerLeading = Some(span(color := brand, Icons(Icon.Grid, 18))),
            footer = Some(
              div(
                rowSm,
                Button.render(
                  label = env.trNode("Close", "Zavřít"),
                  onClick = activeDialog.set(None),
                  variant = Button.Variant.Secondary,
                  size = Button.Size.Sm
                ),
                Button.render(
                  label = env.trNode("Download imposition PDF", "Stáhnout PDF vyřazení"),
                  onClick = activeDialog.set(None) *> env.locale.current.flatMap(loc =>
                    env.toast.push(env.tr("Imposition PDF queued for download.", "PDF vyřazení připraveno ke stažení.")(loc), ToastTone.Info).unit
                  ),
                  variant = Button.Variant.Primary,
                  size = Button.Size.Sm,
                  icon = Some(Icon.Download)
                )
              )
            ),
            locale = env.locale
          )(
            div(
              stackMd,
              p(
                mutedText,
                env.trNode(
                  "Wide Lg modal for multi-column layouts, tables, or detailed artwork inspection.",
                  "Široké Lg modální okno pro vícesloupcové přehledy, tabulky nebo detailní kontrolu grafiky."
                )
              ),
              FormLayout.grid(columns = 3)(
                div(
                  padding := "12px", borderRadius := "10px", border := s"1px solid $edge", backgroundColor := surfaceAlt, stackXs,
                  span(labelStyle, env.trNode("Sheet format", "Formát archu")),
                  span(fontSize := "18px", fontWeight := "800", "SRA3 (450 × 320 mm)")
                ),
                div(
                  padding := "12px", borderRadius := "10px", border := s"1px solid $edge", backgroundColor := surfaceAlt, stackXs,
                  span(labelStyle, env.trNode("Items per sheet", "Kusů na arch")),
                  span(fontSize := "18px", fontWeight := "800", "24 up")
                ),
                div(
                  padding := "12px", borderRadius := "10px", border := s"1px solid $edge", backgroundColor := surfaceAlt, stackXs,
                  span(labelStyle, env.trNode("Sheet utilization", "Využití archu")),
                  span(fontSize := "18px", fontWeight := "800", "86.4%")
                )
              )
            )
          )
        )
      ),

      // 5. Drawer (Right, Left, Bottom)
      CatalogUi.demoCard(
        title = env.trNode("Drawer (Right, Left & Bottom Slide-Overs)", "Drawer (Výsuvné panely vpravo, vlevo a zespodu)"),
        description = Some(
          env.trNode(
            "Slide-over panels with pinned header, scrollable body, optional pinned footer, and Escape/backdrop dismissal.",
            "Výsuvné panely s pevnou hlavičkou, posuvným obsahem, volitelnou patičkou a zavíráním klávesou Escape či kliknutím mimo panel."
          )
        )
      )(
        div(
          stackMd,
          div(
            display.contents,
            child <-- env.locale.map { loc =>
              div(
                rowWrap,
                Button.render(
                  label = span(env.tr("Right Drawer", "Panel zprava (Right)")(loc)),
                  onClick = activeDrawer.set(Some(Drawer.Placement.Right)),
                  variant = Button.Variant.Primary,
                  size = Button.Size.Sm,
                  icon = Some(Icon.ArrowLeft)
                ),
                Button.render(
                  label = span(env.tr("Left Drawer", "Panel zleva (Left)")(loc)),
                  onClick = activeDrawer.set(Some(Drawer.Placement.Left)),
                  variant = Button.Variant.Secondary,
                  size = Button.Size.Sm,
                  icon = Some(Icon.ArrowRight)
                ),
                Button.render(
                  label = span(env.tr("Bottom Sheet", "Spodní panel (Bottom)")(loc)),
                  onClick = activeDrawer.set(Some(Drawer.Placement.Bottom)),
                  variant = Button.Variant.Secondary,
                  size = Button.Size.Sm,
                  icon = Some(Icon.ChevronUp)
                )
              )
            }
          ),
          // Right Drawer
          Drawer.render(
            open = activeDrawer.signal.map(_.contains(Drawer.Placement.Right)),
            onClose = activeDrawer.set(None),
            title = env.trNode("Job Inspector (Right)", "Detail zakázky (Vpravo)"),
            placement = Drawer.Placement.Right,
            headerLeading = Some(span(color := brand, Icons(Icon.FileText, 18))),
            footer = Some(
              div(
                rowBetween,
                width := "100%",
                Button.render(
                  label = env.trNode("Close", "Zavřít"),
                  onClick = activeDrawer.set(None),
                  variant = Button.Variant.Secondary,
                  size = Button.Size.Sm
                ),
                Button.render(
                  label = env.trNode("Apply changes", "Uložit změny"),
                  onClick = activeDrawer.set(None) *> env.locale.current.flatMap(loc =>
                    env.toast.push(env.tr("Inspector changes saved.", "Změny v detailu byly uloženy.")(loc), ToastTone.Success).unit
                  ),
                  variant = Button.Variant.Primary,
                  size = Button.Size.Sm,
                  icon = Some(Icon.Check)
                )
              )
            ),
            locale = env.locale
          )(
            div(
              stackMd,
              p(
                mutedText,
                env.trNode(
                  "Right-aligned drawers are ideal for detail inspectors, shopping carts, and secondary forms. The body scrolls independently while header and footer remain pinned.",
                  "Panely zprava jsou ideální pro detailní inspektory, košík a vedlejší formuláře. Obsah se posouvá nezávisle, zatímco hlavička a patička zůstávají pevné."
                )
              ),
              (1 to 8).map { idx =>
                div(
                  padding         := "12px",
                  borderRadius    := "10px",
                  border          := s"1px solid $edge",
                  backgroundColor := surfaceAlt,
                  stackXs,
                  div(
                    rowBetween,
                    span(fontWeight := "700", fontSize := "13.5px", s"Line item #$idx"),
                    Badges.badge("300 g/m²", BadgeTone.Neutral)
                  ),
                  span(smallText, env.trNode("A5 Flyers · 4/4 CMYK · Matt lamination · 1,000 pcs", "Letáky A5 · 4/4 CMYK · Matná laminace · 1 000 ks"))
                )
              }
            )
          ),
          // Left Drawer
          Drawer.render(
            open = activeDrawer.signal.map(_.contains(Drawer.Placement.Left)),
            onClose = activeDrawer.set(None),
            title = env.trNode("Navigation & Filters (Left)", "Navigace a filtry (Vlevo)"),
            placement = Drawer.Placement.Left,
            headerLeading = Some(span(color := brand, Icons(Icon.Sliders, 18))),
            footer = Some(
              Button.render(
                label = env.trNode("Done", "Hotovo"),
                onClick = activeDrawer.set(None),
                variant = Button.Variant.Primary,
                size = Button.Size.Sm,
                fullWidth = true
              )
            ),
            locale = env.locale
          )(
            div(
              stackMd,
              p(
                mutedText,
                env.trNode(
                  "Left-aligned drawers work well for mobile navigation menus and faceted catalog filters.",
                  "Panely zleva se skvěle hodí pro mobilní navigaci a fazetové filtry katalogu."
                )
              ),
              Badges.alertBanner(
                BadgeTone.Brand,
                env.trNode("Keyboard & backdrop accessible", "Ovládání klávesnicí i myší"),
                List("Press Escape or click outside the panel to close.")
              )
            )
          ),
          // Bottom Drawer
          Drawer.render(
            open = activeDrawer.signal.map(_.contains(Drawer.Placement.Bottom)),
            onClose = activeDrawer.set(None),
            title = env.trNode("Quick Actions Sheet (Bottom)", "Spodní panel rychlých akcí (Bottom)"),
            placement = Drawer.Placement.Bottom,
            headerLeading = Some(span(color := brand, Icons(Icon.Sparkles, 18))),
            footer = Some(
              Button.render(
                label = env.trNode("Dismiss sheet", "Zavřít panel"),
                onClick = activeDrawer.set(None),
                variant = Button.Variant.Secondary,
                size = Button.Size.Sm
              )
            ),
            locale = env.locale
          )(
            div(
              stackMd,
              p(
                mutedText,
                env.trNode(
                  "Bottom sheets slide up from the viewport floor — great for mobile pickers, quick summaries, and action trays.",
                  "Spodní panely vyjíždějí ze spodního okraje obrazovky — ideální pro mobilní výběry, rychlé souhrny a lišty akcí."
                )
              ),
              div(
                rowWrap,
                Badges.badge("Escape to close", BadgeTone.Brand),
                Badges.badge("Backdrop click", BadgeTone.Emerald),
                Badges.badge("Pinned footer", BadgeTone.Neutral)
              )
            )
          )
        )
      ),

      // 4. LoadingIndicators
      CatalogUi.demoCard(
        title = env.trNode("LoadingIndicators (Skeletons & Network Bar)", "Indikátory načítání (Skeletony a horní lišta)"),
        description = Some(
          env.trNode(
            "Shimmering content-shaped placeholders and the global top-of-viewport network progress bar.",
            "Placeholder bloky ve tvaru obsahu a globální indikátor síťového požadavku u horního okraje obrazovky."
          )
        )
      )(
        div(
          stackMd,
          div(
            display.contents,
            child <-- env.networkBusy.signal.combineWithFn(env.locale) { (busy, loc) =>
              val active = busy > 0
              div(
                rowWrap,
                button(
                  typ := "button",
                  cls := (if active then "mp-btn mp-btn-primary mp-btn-sm" else "mp-btn mp-btn-secondary mp-btn-sm"),
                  onClick.run(env.networkBusy.set(if active then 0 else 1)),
                  Icons(Icon.Refresh, 14),
                  span(
                    if active then env.tr("Stop top network bar", "Zastavit horní lištu načítání")(loc)
                    else env.tr("Preview top network bar", "Zobrazit horní lištu načítání")(loc)
                  )
                )
              )
            }
          ),
          FormLayout.grid(columns = 2)(
            div(
              padding         := "14px",
              borderRadius    := "12px",
              border          := s"1px solid $edge",
              backgroundColor := surfaceAlt,
              stackSm,
              span(labelStyle, env.trNode("Price Block Skeleton", "Skeleton cenového bloku")),
              LoadingIndicators.priceBlock(env.trSig("Calculating price…", "Počítám cenu…"))
            ),
            div(
              padding         := "14px",
              borderRadius    := "12px",
              border          := s"1px solid $edge",
              backgroundColor := surfaceAlt,
              stackSm,
              span(labelStyle, env.trNode("Custom Skeleton Region & Inline Price", "Vlastní region a inline cena")),
              LoadingIndicators.region(env.trSig("Loading details…", "Načítám detail…"))(
                LoadingIndicators.block("70%", 18, "mp-skel-strong"),
                LoadingIndicators.block("95%", 12),
                LoadingIndicators.block("50%", 12)
              ),
              div(
                rowSm,
                span(smallText, env.trNode("Estimated unit price:", "Odhad ceny za kus:")),
                LoadingIndicators.inlinePrice(env.trSig("Loading price", "Načítám cenu"), widthPx = 68, heightPx = 16)
              )
            )
          )
        )
      )
    )
