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
    val lastReason = VarRef[Option[String]](None)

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

      // 2. Badges & Alert Banners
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

      // 3. Toast & ConfirmDialog
      CatalogUi.demoCard(
        title = env.trNode("Toast & ConfirmDialog", "Toast notifikace a ConfirmDialog"),
        description = Some(
          env.trNode(
            "Trigger auto-dismissing ToastState notifications or open a ConfirmDialog with a required reason field.",
            "Spusťte automaticky mizející notifikaci ToastState nebo otevřete ConfirmDialog s povinným důvodem."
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
                button(
                  typ := "button",
                  cls := "mp-btn mp-btn-primary mp-btn-sm",
                  onClick.run(
                    env.toast.show(
                      env.tr("Saved changes to catalog item.", "Změny v katalogu byly uloženy.")(loc)
                    )
                  ),
                  Icons(Icon.CheckCircle, 15),
                  span(env.tr("Show Toast", "Zobrazit Toast")(loc))
                ),
                button(
                  typ := "button",
                  cls := "mp-btn mp-btn-danger mp-btn-sm",
                  onClick.run(
                    env.confirmDialog.open(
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
                          lastReason.set(reasonOpt) *> env.toast.show(
                            env.tr(
                              s"Confirmed with reason: ${reasonOpt.getOrElse("-")}",
                              s"Potvrzeno s důvodem: ${reasonOpt.getOrElse("-")}"
                            )(loc)
                          )
                      )
                    )
                  ),
                  Icons(Icon.Trash, 15),
                  span(env.tr("Open ConfirmDialog (Required Reason)", "Otevřít ConfirmDialog (povinný důvod)")(loc))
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
