package mpbuilder.ui.configurator

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.files.BlobLinks
import mpbuilder.ui.shared.files.UploadZone
import mpbuilder.ui.kit.components.{ComboBox, Controls, InputFilter, LoadingIndicators}
import mpbuilder.ui.shared.components.{ArtworkComponents, CommonComponents, PriceMatrixView}
import mpbuilder.ui.kit.components.Icons
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

enum ConfiguratorHost:
  case Storefront(
      /** Adds the configured product to the cart; returns whether it succeeded (drives the "Added ✓" feedback). */
      onAddToCart: (DraftConfig, ProductBuilderQuoteResult) => UIO[Boolean],
      onQuickOrder: (DraftConfig, ProductBuilderQuoteResult) => UIO[Unit],
      /** The drop zone of a component's draft artwork (uploads run in the host's background). */
      artworkUpload: ComponentKey => UploadZone,
      /** Download links of uploaded artwork files. */
      blobLinks: BlobLinks,
      onPreviewArtwork: (ArtworkSubmissionView, Option[String]) => UIO[Unit] = (_, _) => ZIO.unit,
      onLinkCopied: String => UIO[Unit] = _ => ZIO.unit,
      onArtworkRemoved: () => UIO[Unit] = () => ZIO.unit,
      /** Opens the Visual Editor (only hosts that bundle it provide this). */
      onDesignOnline: Option[DesignOnlineRequest => UIO[Unit]] = None
  )
  case Calculator(
      orderEmail: Option[String],
      onRequestEmailOrder: (DraftConfig, ProductBuilderQuoteResult) => UIO[Unit]
  )

/** Shared, fully responsive Laminar Product Configurator used by both the Storefront SPA and Standalone Calculator Widget. */
object ConfiguratorView:

  private val standardSizes: List[(String, Dimension2D)] = List(
    "85×55" -> Dimension2D(PositiveMm.unsafe(85), PositiveMm.unsafe(55)),
    "90×50" -> Dimension2D(PositiveMm.unsafe(90), PositiveMm.unsafe(50)),
    "A6"    -> Dimension2D.A6,
    "DL"    -> Dimension2D(PositiveMm.unsafe(99), PositiveMm.unsafe(210)),
    "A5"    -> Dimension2D.A5,
    "A4"    -> Dimension2D.A4,
    "A3"    -> Dimension2D.A3
  )

  private val standardQuantities: List[Int] = List(25, 50, 100, 250, 500, 1000, 2500, 5000)

  def render(
      ctrl: ConfiguratorController,
      host: ConfiguratorHost,
      showHeader: Boolean = true
  ): Node =
    val combined =
      ctrl.draft
        .combineLatest(ctrl.catalogRef)
        .combineLatest(ctrl.i18n.language)
        .combineLatest(ctrl.compatibleFinishesMap)
        .combineLatest(ctrl.finishLimitsMap)

    val quoteCombined =
      ctrl.quoteStatus
        .combineLatest(ctrl.draft)
        .combineLatest(ctrl.displayCurrency)
        .combineLatest(ctrl.i18n.language)
        .combineLatest(ctrl.cartFeedback)

    div(
      flexDirection.column,
      gap   := "20px",
      width := "100%",
      if showHeader then
        div(
          flexDirection.column,
          gap := "4px",
          h1(
            fontSize   := "26px",
            fontWeight := "800",
            margin     := "0",
            color      := ink,
            child.text <-- ctrl.i18n.t("cfg-title")
          ),
          p(mutedText, margin := "0", child.text <-- ctrl.i18n.t("cfg-subtitle"))
        )
      else emptyNode,
      lineModeBanner(ctrl),
      div(
        cls := "mp-split-layout", // Left: 5-step configuration & artwork form
        div(
          cls := "mp-split-main",
          child <-- combined.map({ case ((((d, catalog), lang), finMap), limMap) =>
            ctrl.currentCategory(d, catalog) match
              case None =>
                alertBanner(
                  BadgeTone.Rose,
                  span(if lang == Language.Cs then "Produkt není dostupný" else "Product Unavailable"),
                  List(if lang == Language.Cs then "Žádná aktivní kategorie produktu není momentálně k dispozici."
                  else "No active product category is currently available.")
                )
              case Some(cat) =>
                div(
                  flexDirection.column,
                  gap := "20px",
                  renderProductAndPresetCard(ctrl, catalog, cat, d, lang),
                  renderComponentsCard(ctrl, catalog, cat, d, finMap, limMap, lang),
                  renderSpecsCard(ctrl, cat, d, lang),
                  renderSpeedCard(ctrl, d, host, lang),
                  host match
                    case sf: ConfiguratorHost.Storefront =>
                      renderArtworkCard(ctrl, cat, d, sf, lang)
                    case _: ConfiguratorHost.Calculator =>
                      emptyNode
                )
          })
        ),
        // Right: Sticky Live Price Summary (replaced by the price dock at <= 960px)
        div(
          cls := "mp-split-aside mp-dock-aside",
          child <-- quoteCombined.map({ case ((((status, d), cur), lang), feedback) =>
            renderQuoteSidebar(ctrl, status, d, cur, lang, host, feedback)
          })
        )
      ),
      // Mobile / tablet: sticky bottom price dock (hidden on desktop)
      renderDock(ctrl, host),
      // On-demand Quantity & Speed Price Matrix popup modal
      renderPriceMatrixModal(ctrl)
    )

  // ── Step 1: Product Category & Quick-Start Presets ─────────────────────────

  private def renderProductAndPresetCard(
      ctrl: ConfiguratorController,
      catalog: ProductCatalog,
      cat: ProductCategory,
      d: DraftConfig,
      lang: Language
  ): Node =
    val orderedCategories: List[ProductCategory] =
      val showcases = catalog.showcases
      catalog.categories.values.toList
        .filter(_.enabled)
        .sortBy { c =>
          showcases.get(c.id).map(_.sortOrder).getOrElse(999)
        }

    val availablePresets = cat.presets.filter(ConfiguratorController.isPresetAvailable(_, catalog))

    div(
      cls := "mp-card",
      div(
        rowBetween,
        h2(sectionTitle, margin := "0", child.text <-- ctrl.i18n.t("cfg-section-product")),
        catalog.showcases
          .get(cat.id)
          .map(sc => badge(catalogGroupLabel(sc.group, lang), BadgeTone.Brand))
          .getOrElse(emptyNode)
      ),
      div(
        cls := "mp-field",
        label(labelStyle, child.text <-- ctrl.i18n.t("cfg-category-label")),
        select(
          cls   := "mp-input",
          value := d.categoryId.value,
          onChange.mapToValue.runWith(v => ctrl.selectCategory(CategoryId.unsafe(v))),
          orderedCategories.map { c =>
            option(value := c.id.value, selected := (c.id == d.categoryId), c.name(lang))
          }
        )
      ),
      cat.description.map(desc => p(mutedText, margin := "0", desc(lang))).getOrElse(emptyNode),
      if availablePresets.nonEmpty then
        div(
          flexDirection.column,
          gap := "8px",
          label(labelStyle, child.text <-- ctrl.i18n.t("cfg-presets-label")),
          div(
            cls := "mp-option-grid",
            availablePresets.map { preset =>
              val isActive = d.activePresetId.contains(preset.id)
              val classes  = if isActive then "mp-option-card-active" else "mp-option-card"
              button(
                cls := classes,
                onClick.run(ctrl.applyPreset(cat.id, preset.id)),
                div(fontWeight := "700", fontSize := "14px", color := ink, preset.name(lang)),
                preset.description
                  .map(desc => div(smallText, desc(lang)))
                  .getOrElse(emptyNode),
                div(
                  flexDirection.row,
                  gap      := "6px",
                  flexWrap := "wrap",
                  margin   := "4px 0 0 0",
                  badge(s"${preset.defaultSpecs.quantity.value} pcs", BadgeTone.Neutral),
                  badge(formatDimension(preset.defaultSpecs.dimensions.finishedBoundingBox), BadgeTone.Neutral)
                )
              )
            }
          )
        )
      else emptyNode
    )

  // ── Step 2: Material, Printing Method, Ink & Compatible Finishes ───────────

  private def renderComponentsCard(
      ctrl: ConfiguratorController,
      catalog: ProductCatalog,
      cat: ProductCategory,
      d: DraftConfig,
      finMap: Map[ComponentKey, List[Finish]],
      limMap: Map[ComponentKey, Map[FinishType, BigDecimal]],
      lang: Language
  ): Node =
    val activeComp = d.components.find(_.key == d.activeComponentKey).orElse(d.components.headOption)

    div(
      cls := "mp-card",
      h2(sectionTitle, margin := "0", child.text <-- ctrl.i18n.t("cfg-section-components")),
      if cat.isMultiComponent then
        div(
          flexDirection.row,
          flexWrap := "wrap",
          gap      := "8px",
          cat.components.toList.map { tpl =>
            val isActive = tpl.key == d.activeComponentKey
            button(
              cls := (if isActive then "mp-pill-active" else "mp-pill"),
              onClick.run(ctrl.selectComponentTab(tpl.key)),
              tpl.label(lang)
            )
          }
        )
      else emptyNode,
      activeComp match
        case None       => emptyNode
        case Some(comp) =>
          val tplOpt = cat.templateFor(comp.key)
          renderComponentEditor(
            ctrl,
            catalog,
            cat,
            tplOpt,
            comp,
            finMap.getOrElse(comp.key, Nil),
            limMap.getOrElse(comp.key, Map.empty),
            lang
          )
    )

  private def renderComponentEditor(
      ctrl: ConfiguratorController,
      catalog: ProductCatalog,
      cat: ProductCategory,
      tplOpt: Option[ComponentTemplate],
      comp: DraftComponent,
      compatibleFinishes: List[Finish],
      paramLimits: Map[FinishType, BigDecimal],
      lang: Language
  ): Node =
    val allowedMaterials: List[Material] =
      val ids = tplOpt.map(_.allowedMaterialIds).getOrElse(catalog.materials.keySet)
      ids.toList.flatMap(catalog.materials.get).filter(_.enabled).sortBy(_.name(lang))

    val isPrintable = tplOpt.forall(_.printable)

    val allowedMethods: List[PrintingMethod] =
      if !isPrintable then Nil
      else
        val ids  = tplOpt.flatMap(_.allowedPrintingMethodIds).getOrElse(cat.allowedPrintingMethodIds)
        val pool = if ids.nonEmpty then ids else catalog.printingMethods.keySet
        pool.toList.flatMap(catalog.printingMethods.get).filter(_.enabled).sortBy(_.name(lang))

    val activeMethod = comp.printingMethodId.flatMap(catalog.printingMethods.get).filter(_.enabled)

    div(
      flexDirection.column,
      gap := "18px", // Material selector: searchable rich combo box + one-click weight variants
      renderMaterialPicker(ctrl, allowedMaterials, comp, lang),

      // Printing method & Ink configuration
      if !isPrintable then
        div(
          padding         := "10px 12px",
          borderRadius    := "10px",
          backgroundColor := surfaceAlt,
          color           := inkSecondary,
          fontSize        := "13px",
          child.text <-- ctrl.i18n.t("cfg-non-printable")
        )
      else
        div(
          flexDirection.column,
          gap := "16px",
          div(
            flexDirection.column,
            gap := "8px",
            label(labelStyle, child.text <-- ctrl.i18n.t("cfg-component-print-method")),
            div(
              flexDirection.row,
              flexWrap := "wrap",
              gap      := "8px",
              allowedMethods.map { pm =>
                val isSel = comp.printingMethodId.contains(pm.id)
                button(
                  cls := (if isSel then "mp-pill-active" else "mp-pill"),
                  onClick.run(ctrl.updatePrintingMethod(comp.key, pm.id)),
                  pm.name(lang)
                )
              }
            )
          ),
          div(
            flexDirection.column,
            gap := "8px",
            label(labelStyle, child.text <-- ctrl.i18n.t("cfg-component-ink")),
            renderInkSelector(ctrl, comp, activeMethod, lang)
          )
        )
      ,

      // Compatible Finishes grouped by FinishCategory
      div(
        flexDirection.column,
        gap := "10px",
        label(labelStyle, child.text <-- ctrl.i18n.t("cfg-component-finishes")),
        if compatibleFinishes.isEmpty then div(mutedText, child.text <-- ctrl.i18n.t("cfg-no-finishes"))
        else
          val grouped = compatibleFinishes.groupBy(_.finishType.category).toList.sortBy(_._1.ordinal)
          div(
            flexDirection.column,
            gap := "14px",
            grouped.map { case (fCat, finishes) =>
              div(
                flexDirection.column,
                gap := "8px",
                div(
                  fontSize      := "12px",
                  fontWeight    := "700",
                  color         := inkMuted,
                  letterSpacing := "0.4px",
                  finishCategoryLabel(fCat, lang).toUpperCase
                ),
                div(
                  cls := "mp-option-grid",
                  finishes.sortBy(_.name(lang)).map { fin =>
                    renderFinishCard(ctrl, comp, fin, paramLimits.get(fin.finishType), lang)
                  }
                )
              )
            }
          )
      )
    )

  private def materialItem(mat: Material, lang: Language): ComboBox.Item[MaterialId] =
    val facets =
      surfaceCoatingLabel(mat.surfaceCoating, lang) ::
        mat.properties.toList.sortBy(_.ordinal).take(3).map(materialPropertyLabel(_, lang))
    ComboBox.Item(
      key = mat.id,
      label = mat.name(lang),
      group = Some(materialFamilyLabel(mat.family, lang)),
      leading = Some(span(cls := s"mp-combo-swatch mp-swatch-${mat.surfaceCoating.toString.toLowerCase}")),
      meta = Some(span(facets.mkString(" · "))),
      trailing = Some(span(cls := "mp-combo-weight", formatMaterialWeight(mat.weight)))
    )

  private def renderMaterialPicker(
      ctrl: ConfiguratorController,
      allowedMaterials: List[Material],
      comp: DraftComponent,
      lang: Language
  ): Node =
    val selectedMat = allowedMaterials.find(_.id == comp.materialId)
    val variants    = selectedMat.map(MaterialSearch.weightVariants(_, allowedMaterials)).getOrElse(Nil)
    val i18n        = ctrl.i18n

    div(
      flexDirection.column,
      gap := "8px",
      label(labelStyle, child.text <-- i18n.t("cfg-component-material")),
      ComboBox.render[MaterialId](
        handle = ctrl.materialPicker,
        selected = selectedMat.map(materialItem(_, lang)),
        search = q => MaterialSearch.search(allowedMaterials, q, lang).map(materialItem(_, lang)),
        totalCount = allowedMaterials.size,
        onSelect = id => ctrl.updateMaterial(comp.key, id),
        labels = ComboBox.Labels(
          searchPlaceholder = i18n.t("cfg-material-search-placeholder"),
          emptyTrigger = i18n.t("cfg-material-choose"),
          noResults = i18n.t("cfg-material-no-results"),
          clearSearch = i18n.t("cfg-material-clear-search"),
          keyboardHint = i18n.t("cfg-material-keyboard-hint"),
          resultCount =
            (shown, total) => i18n.t("cfg-material-count", Map("shown" -> shown.toString, "total" -> total.toString))
        ),
        highlightTerms = MaterialSearch.highlightTerms,
        ariaLabel = if lang == Language.Cs then "Materiál" else "Material",
        idKey = s"material-${comp.key.value}"
      ),
      if variants.size > 1 then
        div(
          cls := "mp-weight-variants",
          span(
            fontSize   := "12px",
            fontWeight := "700",
            color      := inkMuted,
            child.text <-- i18n.t("cfg-material-weight-variants")
          ),
          div(
            flexDirection.row,
            flexWrap := "wrap",
            gap      := "6px",
            variants.map { v =>
              val isSel = v.id == comp.materialId
              button(
                cls          := (if isSel then "mp-pill-active" else "mp-pill"),
                aria.pressed := isSel.toString,
                onClick.run(ctrl.updateMaterial(comp.key, v.id)),
                formatMaterialWeight(v.weight)
              )
            }
          )
        )
      else emptyNode
    )

  private def renderInkSelector(
      ctrl: ConfiguratorController,
      comp: DraftComponent,
      methodOpt: Option[PrintingMethod],
      lang: Language
  ): Node =
    val allowDouble = methodOpt.forall(_.supportsDoubleSided)
    val allowWhite  = methodOpt.exists(_.supportedSpecialInks.contains(SpecialInk.White))
    val maxColors   = methodOpt.flatMap(_.maxColorsPerSide).getOrElse(8)

    val candidates: List[(String, InkConfiguration)] = List(
      (if lang == Language.Cs then "4/0 (Plnobarevný 1str.)"
       else "4/0 (Full Color 1-sided)") -> InkConfiguration.cmyk4_0,
      (if lang == Language.Cs then "4/4 (Plnobarevný 2str.)"
       else "4/4 (Full Color 2-sided)")                                         -> InkConfiguration.cmyk4_4,
      (if lang == Language.Cs then "4/1 (Barva / ČB)" else "4/1 (Color / B&W)") -> InkConfiguration.cmyk4_1,
      (if lang == Language.Cs then "1/0 (Černobílý 1str.)"
       else "1/0 (Black & White 1-sided)") -> InkConfiguration.mono1_0,
      (if lang == Language.Cs then "1/1 (Černobílý 2str.)"
       else "1/1 (Black & White 2-sided)") -> InkConfiguration.mono1_1,
      (if lang == Language.Cs then "4+W/0 (CMYK + Bílá 1str.)"
       else "4+W/0 (CMYK + White)") -> InkConfiguration.cmyk4W_0,
      (if lang == Language.Cs then "4+W/4+W (CMYK + Bílá 2str.)"
       else "4+W/4+W (CMYK + White 2s)") -> InkConfiguration.cmyk4W_4W
    ).filter { case (_, ink) =>
      (allowDouble || ink.isSingleSided) &&
      (allowWhite || !ink.allSpecialInks.contains(SpecialInk.White)) &&
      ink.maxChannelsPerSide <= maxColors
    }

    div(
      flexDirection.row,
      flexWrap := "wrap",
      gap      := "8px",
      candidates.map { case (lbl, ink) =>
        val isSel = comp.inkConfiguration.contains(ink)
        button(cls := (if isSel then "mp-pill-active" else "mp-pill"), onClick.run(ctrl.updateInk(comp.key, ink)), lbl)
      }
    )

  private def renderFinishCard(
      ctrl: ConfiguratorController,
      comp: DraftComponent,
      finish: Finish,
      limitOpt: Option[BigDecimal],
      lang: Language
  ): Node =
    val selectionOpt = comp.finishes.find(_.finishId == finish.id)
    val isSelected   = selectionOpt.isDefined

    div(
      cls := (if isSelected then "mp-option-card-active" else "mp-option-card"),
      div(
        rowBetween,
        cursor := "pointer",
        onClick.run(ctrl.toggleFinish(comp.key, finish)),
        div(
          flexDirection.column,
          gap := "2px",
          div(fontWeight := "700", fontSize := "13px", color := ink, finish.name(lang)),
          finish.description.map(desc => div(smallText, desc(lang))).getOrElse(emptyNode)
        ),
        span(
          flexDirection.row,
          alignItems      := "center",
          justifyContent  := "center",
          width           := "24px",
          height          := "24px",
          flexShrink      := 0.0,
          borderRadius    := "999px",
          backgroundColor := (if isSelected then brand else surfaceAlt),
          color           := (if isSelected then "white" else inkMuted),
          border          := s"1px solid ${(if isSelected then brand else Palette.edge)}",
          transition      := "all 140ms ease-out",
          Icons(if isSelected then Icons.Icon.Check else Icons.Icon.Plus, 14, 2.4)
        )
      ),
      selectionOpt match
        case None      => emptyNode
        case Some(sel) =>
          div(
            flexDirection.column,
            gap       := "8px",
            margin    := "8px 0 0 0",
            padding   := "8px 0 0 0",
            borderTop := s"1px solid ${Palette.edge}", // Side selector if Selectable
            finish.sidePolicy match {
              case FinishSidePolicy.Selectable(allowed, _) =>
                div(
                  flexDirection.column,
                  gap := "4px",
                  div(smallText, fontWeight := "600", child.text <-- ctrl.i18n.t("cfg-finish-side")),
                  div(
                    flexDirection.row,
                    flexWrap := "wrap",
                    gap      := "6px",
                    allowed.toList.sortBy(_.ordinal).map { side =>
                      val activeSide = sel.requestedSide.contains(side)
                      button(
                        cls      := (if activeSide then "mp-pill-active" else "mp-pill"),
                        padding  := "4px 10px",
                        fontSize := "12px",
                        onClick.run(ctrl.updateFinishSide(comp.key, finish.id, side)),
                        finishSideLabel(side, lang)
                      )
                    }
                  )
                )
              case _ => emptyNode
            },

            // Parameter editor based on FinishParamSchema
            renderFinishParamEditor(ctrl, comp.key, finish, sel, limitOpt, lang)
          )
    )

  private def renderFinishParamEditor(
      ctrl: ConfiguratorController,
      compKey: ComponentKey,
      finish: Finish,
      sel: FinishSelection,
      limitOpt: Option[BigDecimal],
      lang: Language
  ): Node =
    finish.paramSchema match
      case FinishParamSchema.NoParams => emptyNode

      case FinishParamSchema.RoundCornersSchema(allowedCounts, minR, maxR) =>
        val (curCount, curRad) = sel.params match
          case Some(FinishParams.RoundCorners(c, r)) => (c, r)
          case _                                     => (allowedCounts.toList.sorted.lastOption.getOrElse(4), minR)
        div(
          flexDirection.column,
          gap := "6px",
          div(
            flexDirection.row,
            flexWrap   := "wrap",
            gap        := "6px",
            alignItems := "center",
            span(smallText, fontWeight := "600", child.text <-- ctrl.i18n.t("cfg-param-corners")),
            allowedCounts.toList.sorted.map { c =>
              button(
                cls      := (if c == curCount then "mp-pill-active" else "mp-pill"),
                padding  := "3px 9px",
                fontSize := "12px",
                onClick.run(ctrl.updateFinishParams(compKey, finish.id, FinishParams.RoundCorners(c, curRad))),
                c.toString
              )
            }
          ),
          div(
            flexDirection.row,
            gap        := "8px",
            alignItems := "center",
            span(smallText, fontWeight := "600", child.text <-- ctrl.i18n.t("cfg-param-radius")),
            bindIntInput(
              input(cls := "mp-input", width := "84px", padding := "5px 8px"),
              current = curRad,
              minVal = minR,
              maxVal = maxR
            )(r => ctrl.updateFinishParams(compKey, finish.id, FinishParams.RoundCorners(curCount, r)))
          )
        )

      case FinishParamSchema.FoilColorSchema(allowedColors) =>
        val curColor = sel.params match
          case Some(FinishParams.FoilStamping(c)) => c
          case _                                  => allowedColors.headOption.getOrElse(FoilColor.Gold)
        div(
          flexDirection.column,
          gap := "4px",
          div(smallText, fontWeight := "600", child.text <-- ctrl.i18n.t("cfg-param-foil-color")),
          div(
            flexDirection.row,
            flexWrap := "wrap",
            gap      := "6px",
            allowedColors.toList.sortBy(_.ordinal).map { c =>
              button(
                cls      := (if c == curColor then "mp-pill-active" else "mp-pill"),
                padding  := "3px 9px",
                fontSize := "12px",
                onClick.run(ctrl.updateFinishParams(compKey, finish.id, FinishParams.FoilStamping(c))),
                foilColorLabel(c, lang)
              )
            }
          )
        )

      case FinishParamSchema.GrommetSpacingSchema(spacings) =>
        val curSpacing = sel.params match
          case Some(FinishParams.Grommets(s)) => s
          case _                              => spacings.toList.sorted.headOption.getOrElse(500)
        div(
          flexDirection.column,
          gap := "4px",
          div(smallText, fontWeight := "600", child.text <-- ctrl.i18n.t("cfg-param-spacing")),
          div(
            flexDirection.row,
            flexWrap := "wrap",
            gap      := "6px",
            spacings.toList.sorted.map { s =>
              button(
                cls      := (if s == curSpacing then "mp-pill-active" else "mp-pill"),
                padding  := "3px 9px",
                fontSize := "12px",
                onClick.run(ctrl.updateFinishParams(compKey, finish.id, FinishParams.Grommets(s))),
                s"${s} mm"
              )
            }
          )
        )

      case FinishParamSchema.PerforationSchema(minP, maxP) =>
        val effMax = limitOpt.map(_.toInt.min(maxP)).getOrElse(maxP)
        val curP   = sel.params match
          case Some(FinishParams.Perforation(p)) => p
          case _                                 => math.max(minP, 50)
        div(
          flexDirection.row,
          gap        := "8px",
          alignItems := "center",
          span(smallText, fontWeight := "600", child.text <-- ctrl.i18n.t("cfg-param-pitch")),
          bindIntInput(
            input(cls := "mp-input", width := "90px", padding := "5px 8px"),
            current = curP,
            minVal = minP,
            maxVal = effMax
          )(p => ctrl.updateFinishParams(compKey, finish.id, FinishParams.Perforation(p)))
        )

      case FinishParamSchema.LinearLengthSchema(minM, maxM) =>
        val effMax = limitOpt.map(_.min(maxM)).getOrElse(maxM)
        val curM   = sel.params match
          case Some(FinishParams.LinearLength(m)) => m
          case _                                  => minM.max(BigDecimal(1))
        div(
          flexDirection.row,
          gap        := "8px",
          alignItems := "center",
          span(smallText, fontWeight := "600", child.text <-- ctrl.i18n.t("cfg-param-length")),
          bindDecimalInput(
            input(cls := "mp-input", width := "90px", padding := "5px 8px"),
            current = curM,
            accept = m => m >= minM && m <= effMax
          )(m => ctrl.updateFinishParams(compKey, finish.id, FinishParams.LinearLength(m)))
        )

      case FinishParamSchema.CreaseCountSchema(minC, maxC) =>
        val effMax = limitOpt.map(_.toInt.min(maxC)).getOrElse(maxC)
        val curC   = sel.params match
          case Some(FinishParams.Scoring(c)) => c
          case _                             => minC
        div(
          flexDirection.row,
          gap        := "8px",
          alignItems := "center",
          span(smallText, fontWeight := "600", child.text <-- ctrl.i18n.t("cfg-param-creases")),
          bindIntInput(
            input(cls := "mp-input", width := "84px", padding := "5px 8px"),
            current = curC,
            minVal = minC,
            maxVal = effMax
          )(c => ctrl.updateFinishParams(compKey, finish.id, FinishParams.Scoring(c))),
          span(smallText, child.text <-- ctrl.i18n.t("cfg-param-max-hint", Map("max" -> effMax.toString)))
        )

  // ── Step 3: Dimensions, Quantity, Versions, Orientation, Binding & Delivery ─

  private def renderSpecsCard(
      ctrl: ConfiguratorController,
      cat: ProductCategory,
      d: DraftConfig,
      lang: Language
  ): Node =
    val specs = d.specs
    div(
      cls := "mp-card",
      h2(sectionTitle, margin := "0", child.text <-- ctrl.i18n.t("cfg-section-specs")),

      // Dimensions editor (archetype-aware)
      renderDimensionsEditor(ctrl, specs.dimensions, lang),

      // Quantity pills + custom input + Artwork Versions
      div(
        flexDirection.column,
        gap := "8px",
        div(
          rowBetween,
          flexWrap := "wrap",
          label(labelStyle, child.text <-- ctrl.i18n.t("cfg-quantity-label")),
          button(
            cls := "mp-btn mp-btn-ghost mp-btn-sm mp-matrix-trigger",
            onClick.run(ctrl.openPriceMatrix),
            Icons(Icons.Icon.Percent, 14),
            span(child.text <-- ctrl.i18n.t("matrix-open-btn"))
          )
        ),
        div(
          flexDirection.row,
          flexWrap := "wrap",
          gap      := "6px",
          standardQuantities.map { q =>
            val active = specs.quantity.value == q
            button(
              cls     := (if active then "mp-pill-active" else "mp-pill"),
              padding := "6px 12px",
              onClick.run(ctrl.updateSpecs(_.copy(quantity = Quantity.unsafe(q)))),
              q.toString
            )
          },
          if !standardQuantities.contains(specs.quantity.value) then
            span(
              cls     := "mp-pill-active",
              padding := "6px 12px",
              cursor  := "default",
              child.text <-- ctrl.i18n.t("cfg-custom-option")
            )
          else emptyNode
        ),
        div(
          cls := "mp-field-row",
          div(
            cls := "mp-field",
            label(smallText, fontWeight := "600", child.text <-- ctrl.i18n.t("cfg-quantity-label")),
            bindIntInput(
              input(cls := "mp-input"),
              current = specs.quantity.value,
              minVal = 1,
              maxVal = 1000000
            )(q => ctrl.updateSpecs(_.copy(quantity = Quantity.unsafe(q))))
          ),
          div(
            cls := "mp-field",
            label(smallText, fontWeight := "600", child.text <-- ctrl.i18n.t("cfg-versions-label")),
            bindIntInput(
              input(cls := "mp-input"),
              current = specs.versionCount.value,
              minVal = 1,
              maxVal = 50
            )(vc => ctrl.updateSpecs(_.copy(versionCount = VersionCount.unsafe(vc)))),
            span(smallText, child.text <-- ctrl.i18n.t("cfg-versions-hint"))
          )
        )
      ),

      // Orientation (when required or present)
      if cat.specRequirements.requiresOrientation || specs.orientation.isDefined then
        val curOrient = specs.orientation.getOrElse(Orientation.Portrait)
        div(
          flexDirection.column,
          gap := "6px",
          label(labelStyle, child.text <-- ctrl.i18n.t("cfg-orientation-label")),
          div(
            flexDirection.row,
            gap := "8px",
            button(
              cls := (if curOrient == Orientation.Portrait then "mp-pill-active" else "mp-pill"),
              onClick.run(ctrl.updateSpecs(_.copy(orientation = Some(Orientation.Portrait)))),
              child.text <-- ctrl.i18n.t("cfg-orientation-portrait")
            ),
            button(
              cls := (if curOrient == Orientation.Landscape then "mp-pill-active" else "mp-pill"),
              onClick.run(ctrl.updateSpecs(_.copy(orientation = Some(Orientation.Landscape)))),
              child.text <-- ctrl.i18n.t("cfg-orientation-landscape")
            )
          )
        )
      else emptyNode,

      // Binding (when required or present)
      if cat.specRequirements.requiresBinding || specs.binding.isDefined then
        val curBind = specs.binding.getOrElse(BindingSpec(BindingMethod.SaddleStitch, 16))
        div(
          flexDirection.column,
          gap             := "10px",
          padding         := "12px",
          borderRadius    := "12px",
          backgroundColor := surfaceAlt,
          border          := s"1px solid ${Palette.edge}",
          label(labelStyle, child.text <-- ctrl.i18n.t("cfg-binding-method")),
          div(
            flexDirection.row,
            flexWrap := "wrap",
            gap      := "6px",
            BindingMethod.values.toList.map { bm =>
              button(
                cls := (if bm == curBind.method then "mp-pill-active" else "mp-pill"),
                onClick.run(ctrl.updateSpecs(_.copy(binding = Some(curBind.copy(method = bm))))),
                bindingMethodLabel(bm, lang)
              )
            }
          ),
          div(
            cls := "mp-field-row",
            div(
              cls := "mp-field",
              label(smallText, fontWeight := "600", child.text <-- ctrl.i18n.t("cfg-binding-pages")),
              bindIntInput(
                input(cls := "mp-input"),
                current = curBind.totalPages,
                minVal = 4,
                maxVal = 1000
              )(p => ctrl.updateSpecs(_.copy(binding = Some(curBind.copy(totalPages = p)))))
            ),
            div(
              flexDirection.row,
              alignItems := "center",
              gap        := "8px",
              padding    := "18px 0 0 0",
              input(
                typ     := "checkbox",
                checked := curBind.selfCover,
                onChange.mapToChecked.runWith(checked =>
                  ctrl.updateSpecs(_.copy(binding = Some(curBind.copy(selfCover = checked))))
                )
              ),
              span(fontSize := "13px", color := inkSecondary, child.text <-- ctrl.i18n.t("cfg-binding-self-cover"))
            )
          )
        )
      else emptyNode,

      // Delivery Format
      div(
        flexDirection.column,
        gap := "6px",
        label(labelStyle, child.text <-- ctrl.i18n.t("cfg-delivery-format")),
        div(
          flexDirection.row,
          flexWrap := "wrap",
          gap      := "6px",
          List(
            DeliveryFormat.CutSingles,
            DeliveryFormat.KissCutSheets,
            DeliveryFormat.RollLabels(76, 1),
            DeliveryFormat.PackedUnits
          ).map { df =>
            val isSel = specs.deliveryFormat == df
            button(
              cls := (if isSel then "mp-pill-active" else "mp-pill"),
              onClick.run(ctrl.updateSpecs(_.copy(deliveryFormat = df))),
              deliveryFormatLabel(df, lang)
            )
          }
        )
      )
    )

  private def renderDimensionsEditor(
      ctrl: ConfiguratorController,
      dims: ProductDimensions,
      lang: Language
  ): Node =
    dims match
      case ProductDimensions.Flat2D(size) =>
        val isCustomSize = !standardSizes.exists(_._2 == size)
        div(
          flexDirection.column,
          gap := "8px",
          label(labelStyle, child.text <-- ctrl.i18n.t("cfg-dimensions-label")),
          div(
            flexDirection.row,
            flexWrap := "wrap",
            gap      := "6px",
            standardSizes.map { case (lbl, dim) =>
              val active = size == dim
              button(
                cls      := (if active then "mp-pill-active" else "mp-pill"),
                padding  := "5px 10px",
                fontSize := "12px",
                onClick.run(ctrl.updateSpecs(_.copy(dimensions = ProductDimensions.Flat2D(dim)))),
                lbl
              )
            },
            if isCustomSize then
              span(
                cls      := "mp-pill-active",
                padding  := "5px 10px",
                fontSize := "12px",
                cursor   := "default",
                child.text <-- ctrl.i18n.t("cfg-custom-option")
              )
            else emptyNode
          ),
          div(
            cls := "mp-field-row",
            mmInputField(ctrl.i18n.t("cfg-width-mm"), size.width.value) { w =>
              ctrl.updateSpecs(_.copy(dimensions = ProductDimensions.Flat2D(Dimension2D(w, size.height))))
            },
            mmInputField(ctrl.i18n.t("cfg-height-mm"), size.height.value) { h =>
              ctrl.updateSpecs(_.copy(dimensions = ProductDimensions.Flat2D(Dimension2D(size.width, h))))
            }
          )
        )

      case ProductDimensions.Folded2D(size, foldType) =>
        val foldedSizes  = standardSizes.filter(e => e._1.startsWith("A") || e._1 == "DL")
        val isCustomSize = !foldedSizes.exists(_._2 == size)
        div(
          flexDirection.column,
          gap := "10px",
          label(labelStyle, child.text <-- ctrl.i18n.t("cfg-dimensions-label")),
          div(
            flexDirection.row,
            flexWrap := "wrap",
            gap      := "6px",
            foldedSizes.map { case (lbl, dim) =>
              val active = size == dim
              button(
                cls      := (if active then "mp-pill-active" else "mp-pill"),
                padding  := "5px 10px",
                fontSize := "12px",
                onClick.run(ctrl.updateSpecs(_.copy(dimensions = ProductDimensions.Folded2D(dim, foldType)))),
                lbl
              )
            },
            if isCustomSize then
              span(
                cls      := "mp-pill-active",
                padding  := "5px 10px",
                fontSize := "12px",
                cursor   := "default",
                child.text <-- ctrl.i18n.t("cfg-custom-option")
              )
            else emptyNode
          ),
          div(
            cls := "mp-field-row",
            mmInputField(ctrl.i18n.t("cfg-width-mm"), size.width.value) { w =>
              ctrl.updateSpecs(_.copy(dimensions = ProductDimensions.Folded2D(Dimension2D(w, size.height), foldType)))
            },
            mmInputField(ctrl.i18n.t("cfg-height-mm"), size.height.value) { h =>
              ctrl.updateSpecs(_.copy(dimensions = ProductDimensions.Folded2D(Dimension2D(size.width, h), foldType)))
            }
          ),
          div(
            flexDirection.column,
            gap := "6px",
            label(smallText, fontWeight := "600", child.text <-- ctrl.i18n.t("cfg-fold-type")),
            div(
              flexDirection.row,
              flexWrap := "wrap",
              gap      := "6px",
              FoldType.values.toList.map { ft =>
                button(
                  cls      := (if ft == foldType then "mp-pill-active" else "mp-pill"),
                  padding  := "5px 10px",
                  fontSize := "12px",
                  onClick.run(ctrl.updateSpecs(_.copy(dimensions = ProductDimensions.Folded2D(size, ft)))),
                  foldTypeLabel(ft, lang)
                )
              }
            )
          )
        )

      case ProductDimensions.Box3D(box, customBlank) =>
        div(
          flexDirection.column,
          gap := "8px",
          label(labelStyle, child.text <-- ctrl.i18n.t("cfg-dimensions-label")),
          div(
            cls := "mp-field-row",
            mmInputField(ctrl.i18n.t("cfg-length-mm"), box.length.value) { l =>
              ctrl.updateSpecs(_.copy(dimensions = ProductDimensions.Box3D(box.copy(length = l), customBlank)))
            },
            mmInputField(ctrl.i18n.t("cfg-width-mm"), box.width.value) { w =>
              ctrl.updateSpecs(_.copy(dimensions = ProductDimensions.Box3D(box.copy(width = w), customBlank)))
            },
            mmInputField(ctrl.i18n.t("cfg-height-mm"), box.height.value) { h =>
              ctrl.updateSpecs(_.copy(dimensions = ProductDimensions.Box3D(box.copy(height = h), customBlank)))
            }
          )
        )

      case ProductDimensions.Circular(diameter) =>
        div(
          flexDirection.column,
          gap := "8px",
          label(labelStyle, child.text <-- ctrl.i18n.t("cfg-dimensions-label")),
          div(
            cls := "mp-field-row",
            mmInputField(ctrl.i18n.t("cfg-diameter-mm"), diameter.value) { d =>
              ctrl.updateSpecs(_.copy(dimensions = ProductDimensions.Circular(d)))
            }
          )
        )

      case ProductDimensions.PrintArea(area, variantOpt) =>
        div(
          flexDirection.column,
          gap := "8px",
          div(
            rowBetween,
            label(labelStyle, child.text <-- ctrl.i18n.t("cfg-dimensions-label")),
            variantOpt.map(v => badge(v, BadgeTone.Brand)).getOrElse(emptyNode)
          ),
          div(
            cls := "mp-field-row",
            mmInputField(ctrl.i18n.t("cfg-width-mm"), area.width.value) { w =>
              ctrl.updateSpecs(
                _.copy(dimensions = ProductDimensions.PrintArea(Dimension2D(w, area.height), variantOpt))
              )
            },
            mmInputField(ctrl.i18n.t("cfg-height-mm"), area.height.value) { h =>
              ctrl.updateSpecs(_.copy(dimensions = ProductDimensions.PrintArea(Dimension2D(area.width, h), variantOpt)))
            }
          )
        )

  // Numeric fields are rendered as text inputs (with a digit / decimal keystroke filter) rather than
  // `<input type="number">`: every accepted keystroke updates the draft, which re-renders the whole
  // configurator, and the focus keeper (`FocusKeeper`) can only restore the caret on inputs exposing `selectionStart`.
  // Number inputs don't, so the refocused field came back fully selected and the next digit overwrote it.
  private def bindIntInput(
      inp: Input,
      current: Int,
      minVal: Int,
      maxVal: Int
  )(onValid: Int => UIO[Unit]): Input =
    def applyInt(raw: String): UIO[Unit] =
      raw.trim.toIntOption match
        case Some(n) if n >= minVal && n <= maxVal && n != current => onValid(n)
        case _                                                     => ZIO.unit
    inp.amend(
      value := current.toString,
      InputFilter.Digits.modifier,
      onInput.mapToValue.runWith(applyInt),
      onChange.mapToValue.runWith(applyInt)
    )

  private def bindDecimalInput(
      inp: Input,
      current: BigDecimal,
      accept: BigDecimal => Boolean
  )(onValid: BigDecimal => UIO[Unit]): Input =
    def applyBd(raw: String): UIO[Unit] =
      scala.util.Try(BigDecimal(raw.trim.replace(',', '.'))).toOption match
        case Some(bd) if accept(bd) && bd != current => onValid(bd)
        case _                                       => ZIO.unit
    inp.amend(
      value := current.bigDecimal.stripTrailingZeros.toPlainString,
      InputFilter.Decimal.modifier,
      onInput.mapToValue.runWith(applyBd),
      onChange.mapToValue.runWith(applyBd)
    )

  private def mmInputField(lbl: Signal[String], current: BigDecimal)(onValid: PositiveMm => UIO[Unit]): Node =
    div(
      cls := "mp-field",
      label(smallText, fontWeight := "600", child.text <-- lbl),
      bindDecimalInput(
        input(cls := "mp-input"),
        current = current,
        accept = _ > BigDecimal(0)
      ) { bd =>
        PositiveMm(bd).toOption match
          case Some(mm) => onValid(mm)
          case None     => ZIO.unit
      }
    )

  // ── Step 4: Production Speed Tiers ─────────────────────────────────────────

  private def renderSpeedCard(
      ctrl: ConfiguratorController,
      d: DraftConfig,
      host: ConfiguratorHost,
      lang: Language
  ): Node =
    val isCalculator = host match
      case _: ConfiguratorHost.Calculator => true
      case _                              => false

    div(
      cls := "mp-card",
      h2(sectionTitle, margin := "0", child.text <-- ctrl.i18n.t("cfg-section-speed")),
      child <-- ctrl.quoteStatus.map({ status =>
        val options: List[SpeedTierOption] = status match
          case QuoteStatus.Ready(res) if res.speedOptions.nonEmpty => res.speedOptions
          case _                                                   =>
            List(
              SpeedTierOption(
                ManufacturingSpeed.Economy,
                true,
                None,
                BigDecimal("0.85"),
                BigDecimal("0.85"),
                BigDecimal(-15)
              ),
              SpeedTierOption(
                ManufacturingSpeed.Standard,
                true,
                None,
                BigDecimal("1.00"),
                BigDecimal("1.00"),
                BigDecimal(0)
              ),
              SpeedTierOption(
                ManufacturingSpeed.Express,
                true,
                None,
                BigDecimal("1.35"),
                BigDecimal("1.35"),
                BigDecimal(35)
              )
            )

        div(
          cls := "mp-option-grid",
          options.map { opt =>
            val isSel    = d.speed == opt.speed
            val classes  = if isSel then "mp-option-card-active" else "mp-option-card"
            val pct      = opt.surchargePercent.setScale(0, BigDecimal.RoundingMode.HALF_UP)
            val pctBadge =
              if !opt.available then badge(if lang == Language.Cs then "Nedostupné" else "Unavailable", BadgeTone.Rose)
              else if pct > 0 then badge(s"+$pct%", BadgeTone.Amber)
              else if pct < 0 then badge(s"$pct%", BadgeTone.Emerald)
              else badge("0%", BadgeTone.Neutral)

            val descKey = opt.speed match
              case ManufacturingSpeed.Express =>
                if isCalculator then "calc-speed-express-range" else "cfg-speed-express-desc"
              case ManufacturingSpeed.Standard =>
                if isCalculator then "calc-speed-standard-range" else "cfg-speed-standard-desc"
              case ManufacturingSpeed.Economy =>
                if isCalculator then "calc-speed-economy-range" else "cfg-speed-economy-desc"

            button(
              cls      := classes,
              disabled := !opt.available,
              onClick.run(ctrl.updateSpeed(opt.speed)),
              div(
                rowBetween,
                span(fontWeight := "700", fontSize := "14px", color := ink, speedLabel(opt.speed, lang)),
                pctBadge
              ),
              div(smallText, child.text <-- ctrl.i18n.t(descKey)),
              opt.unavailableReason
                .map(r => div(fontSize := "12px", color := roseInk, r))
                .getOrElse(emptyNode)
            )
          }
        )
      })
    )

  // ── Quantity & Speed Price Matrix Popup Modal ──────────────────────────────

  private def renderPriceMatrixModal(ctrl: ConfiguratorController): Node =
    div(
      display.contents,
      child <-- ctrl.priceMatrixOpen
        .combineLatest(ctrl.priceMatrix)
        .combineLatest(ctrl.draft)
        .combineLatest(ctrl.quoteStatus)
        .combineLatest(ctrl.i18n.language)
        .map({ case ((((isOpen, matStatus), d), qStatus), lang) =>
          if !isOpen then emptyNode
          else
            val speedOpts = qStatus match
              case QuoteStatus.Ready(res) => res.speedOptions
              case _                      => Nil
            PriceMatrixView.renderModal(
              status = matStatus,
              selectedQuantity = d.specs.quantity,
              selectedSpeed = d.speed,
              i18n = ctrl.i18n,
              lang = lang,
              subtitle = ctrl.i18n.t("matrix-subtitle"),
              onSelect = (qty, speed) => ctrl.selectQuantityAndSpeed(qty, speed),
              onClose = ctrl.closePriceMatrix,
              speedOptions = speedOpts
            )
        })
    )

  // ── Step 5: Print Artwork Upload (Storefront Mode) ─────────────────────────

  private def renderArtworkCard(
      ctrl: ConfiguratorController,
      cat: ProductCategory,
      d: DraftConfig,
      sf: ConfiguratorHost.Storefront,
      lang: Language
  ): Node =
    val isCs           = lang == Language.Cs
    val expectedTrim   = d.specs.dimensions.finishedBoundingBox
    val printableComps = d.components.filter(c => cat.templateFor(c.key).forall(_.printable))

    if printableComps.isEmpty then emptyNode
    else
      div(
        cls := "mp-card",
        div(
          rowBetween,
          flexWrap := "wrap",
          div(
            stackXs,
            h2(sectionTitle, margin := "0", child.text <-- ctrl.i18n.t("cfg-section-artwork")),
            p(smallText, margin     := "0", child.text <-- ctrl.i18n.t("cfg-artwork-subtitle"))
          ),
          if d.artworks.nonEmpty then
            reactiveBadge(
              ctrl.i18n.t("cfg-artwork-attached-badge", Map("count" -> d.artworks.size.toString)),
              BadgeTone.Emerald
            )
          else badge(if isCs then "Volitelné" else "Optional", BadgeTone.Neutral)
        ),
        div(
          stackMd,
          printableComps.map { comp =>
            val compLabel = cat.templateFor(comp.key).map(_.label(lang)).getOrElse(comp.key.value)
            val zoneId    = s"cfg-art-${d.categoryId.value}-${comp.key.value}"
            val upload    = sf.artworkUpload(comp.key)

            div(
              stackSm,
              padding         := "12px",
              borderRadius    := "12px",
              backgroundColor := surfaceAlt,
              border          := s"1px solid ${Palette.edge}",
              if printableComps.size > 1 then
                div(
                  rowBetween,
                  span(fontSize := "13px", fontWeight := "700", color := ink, compLabel),
                  badge(formatDimension(expectedTrim), BadgeTone.Neutral)
                )
              else emptyNode,

              designOnlineAction(ctrl, sf, cat, d, comp, compLabel),
              d.artworks.get(comp.key) match
                case Some(art) =>
                  val rev    = art.latestRevision
                  val issues = rev.preflight.toList.flatMap(_.checks).collect {
                    case ch if ch.outcome.isInstanceOf[CheckOutcome.Failed] =>
                      ("rose", ch.kind.toString, ch.outcome.asInstanceOf[CheckOutcome.Failed].detail)
                    case ch if ch.outcome.isInstanceOf[CheckOutcome.Warning] =>
                      ("amber", ch.kind.toString, ch.outcome.asInstanceOf[CheckOutcome.Warning].detail)
                  }
                  div(
                    stackSm,
                    div(
                      flexDirection.row,
                      alignItems      := "center",
                      justifyContent  := "space-between",
                      gap             := "12px",
                      flexWrap        := "wrap",
                      padding         := "10px 12px",
                      borderRadius    := "10px",
                      backgroundColor := surface,
                      border          := s"1px solid ${Palette.edge}",
                      div(
                        flexDirection.row,
                        alignItems := "center",
                        gap        := "12px",
                        minWidth   := "0",
                        flexGrow   := 1.0,
                        ArtworkComponents.renderThumbnail(
                          rev,
                          sf.blobLinks,
                          sizePx = 56,
                          onClick = Some(() => sf.onPreviewArtwork(art, Some(s"${cat.name(lang)} · $compLabel")))
                        ),
                        div(
                          stackXs,
                          minWidth := "0",
                          div(
                            rowXs,
                            flexWrap := "wrap",
                            span(fontSize := "13px", fontWeight := "700", color := ink, rev.file.fileName.value),
                            artworkStatusBadge(art.status, lang)
                          ),
                          div(
                            rowXs,
                            flexWrap := "wrap",
                            span(smallText, ArtworkComponents.formatFileSize(rev.file.original.size)),
                            badge(s"${rev.extractedSpecs.resolutionDpi} DPI", BadgeTone.Neutral),
                            badge(rev.extractedSpecs.colorSpace.toString, BadgeTone.Brand),
                            badge(
                              s"${rev.extractedSpecs.bleed.value} mm ${if isCs then "spad." else "bleed"}",
                              BadgeTone.Neutral
                            )
                          )
                        )
                      ),
                      div(
                        rowXs,
                        flexWrap := "wrap",
                        button(
                          cls := "mp-btn mp-btn-secondary mp-btn-sm",
                          onClick.run(sf.onPreviewArtwork(art, Some(s"${cat.name(lang)} · $compLabel"))),
                          child.text <-- ctrl.i18n.t("cfg-artwork-preview")
                        ),
                        ArtworkComponents.downloadButton(rev, sf.blobLinks, lang),
                        ArtworkComponents.copyLinkButton(rev, sf.blobLinks, lang, onCopied = sf.onLinkCopied),
                        button(
                          cls := "mp-btn mp-btn-danger mp-btn-sm",
                          onClick.run(ctrl.removeDraftArtwork(comp.key) *> sf.onArtworkRemoved()),
                          child.text <-- ctrl.i18n.t("cfg-artwork-remove")
                        )
                      )
                    ),
                    if issues.nonEmpty then
                      div(
                        stackXs,
                        issues.map { case (tone, kind, msg) =>
                          div(
                            padding         := "6px 10px",
                            borderRadius    := "8px",
                            backgroundColor := (if tone == "rose" then roseSoft else amberSoft),
                            color           := (if tone == "rose" then roseInk else amberInk),
                            border          := s"1px solid ${(if tone == "rose" then roseBorder else amberBorder)}",
                            fontSize        := "12px",
                            s"⚠ $kind: $msg"
                          )
                        }
                      )
                    else emptyNode,
                    ArtworkComponents.dropZone(
                      zoneId = zoneId,
                      expectedTrim = expectedTrim,
                      componentKey = comp.key,
                      lang = lang,
                      upload = upload,
                      i18n = ctrl.i18n,
                      titleOpt =
                        Some(if isCs then "Přetáhněte jiný soubor pro nahrazení" else "Drop another file to replace"),
                      compact = true,
                      showDemoQuickAttach = true
                    )
                  )

                case None =>
                  ArtworkComponents.dropZone(
                    zoneId = zoneId,
                    expectedTrim = expectedTrim,
                    componentKey = comp.key,
                    lang = lang,
                    upload = upload,
                    i18n = ctrl.i18n,
                    compact = false,
                    showDemoQuickAttach = true
                  )
            )
          }
        ),
        productionNoteField(ctrl)
      )

  /** Optional free-text production instructions for this line (kept in its own ref so typing never re-renders the form). */
  private def productionNoteField(ctrl: ConfiguratorController): Node =
    div(
      cls := "mp-field mp-production-note",
      label(
        fontSize   := "13px",
        fontWeight := "700",
        color      := ink,
        child.text <-- ctrl.i18n.t("cfg-production-note-label")
      ),
      textArea(
        cls       := "mp-input",
        minHeight := "68px",
        placeholder <-- ctrl.i18n.t("cfg-production-note-placeholder"),
        value <-- ctrl.productionNote.signal,
        onInput.mapToValue --> ctrl.productionNote.writer
      ),
      span(smallText, child.text <-- ctrl.i18n.t("cfg-production-note-hint"))
    )

  /** "Design it online" call-to-action (or "Edit design" for an attached Visual Editor design). */
  private def designOnlineAction(
      ctrl: ConfiguratorController,
      sf: ConfiguratorHost.Storefront,
      cat: ProductCategory,
      d: DraftConfig,
      comp: DraftComponent,
      compLabel: String
  ): Node =
    sf.onDesignOnline match
      case None       => emptyNode
      case Some(open) =>
        val existing = d.designs.get(comp.key)
        val request  = DesignOnlineRequest(
          categoryId = cat.id,
          categoryName = cat.name(Language.En),
          componentKey = comp.key,
          componentLabel = compLabel,
          trimSize = d.specs.dimensions.finishedBoundingBox,
          pageCount = d.specs.binding.map(_.totalPages),
          designId = existing,
          finishIds = comp.finishes.map(_.finishId)
        )
        div(
          cls := "mp-design-online",
          flexDirection.row,
          alignItems      := "center",
          justifyContent  := "space-between",
          gap             := "12px",
          flexWrap        := "wrap",
          padding         := "12px 14px",
          borderRadius    := "12px",
          backgroundColor := brandSoft,
          border          := s"1px solid ${brandBorder}",
          div(
            flexDirection.row,
            alignItems := "center",
            gap        := "10px",
            minWidth   := "0",
            flexShrink := 1.0,
            span(color := brand, flexDirection.row, alignItems := "center", Icons(Icons.Icon.Palette, 22)),
            div(
              stackXs,
              minWidth := "0",
              span(
                fontSize   := "14px",
                fontWeight := "700",
                color      := ink,
                child.text <-- ctrl.i18n.t(if existing.isDefined then "cfg-design-edit-title"
                else "cfg-design-online-title")
              ),
              span(smallText, child.text <-- ctrl.i18n.t("cfg-design-online-hint"))
            )
          ),
          button(
            cls := "mp-btn mp-btn-primary mp-btn-sm",
            onClick.run(open(request)),
            Icons(if existing.isDefined then Icons.Icon.Pencil else Icons.Icon.Wand, 15),
            span(child.text <-- ctrl.i18n.t(if existing.isDefined then "cfg-design-edit" else "cfg-design-online"))
          )
        )

  // ── Sticky Right Sidebar: Live Quote, B2B Savings, Breakdown & CTAs ────────

  private def renderQuoteSidebar(
      ctrl: ConfiguratorController,
      status: QuoteStatus,
      d: DraftConfig,
      currency: Currency,
      lang: Language,
      host: ConfiguratorHost,
      feedback: CartFeedback
  ): Node =
    div(
      cls := "mp-card",
      gap := "16px",
      div(
        rowBetween,
        h2(sectionTitle, margin := "0", child.text <-- ctrl.i18n.t("cfg-quote-title")),
        currencySwitch(ctrl, currency, lang)
      ),
      status match
        case QuoteStatus.Loading =>
          quoteSkeleton(ctrl, withCtas = true)
        case QuoteStatus.Failed(err) =>
          quoteErrorBanner(ctrl, err)
        case QuoteStatus.Ready(res) =>
          div(
            flexDirection.column,
            gap := "14px",
            renderPriceBlock(ctrl, res, lang),
            renderSavingsAndBadges(ctrl, res, d, lang),
            renderCtas(ctrl, host, d, res, feedback),
            renderQuoteFootnotes(ctrl, res, lang)
          )
    )

  /** Quote panel placeholder: price block, savings line and (sidebar only) the CTA buttons' footprint. */
  private def quoteSkeleton(ctrl: ConfiguratorController, withCtas: Boolean): Node =
    div(
      flexDirection.column,
      gap := "14px",
      LoadingIndicators.priceBlock(ctrl.i18n.t("cfg-quote-calculating")),
      div(
        cls         := "mp-skel-stack",
        aria.hidden := true,
        LoadingIndicators.block("100%", 12),
        LoadingIndicators.block("70%", 12),
        if withCtas then LoadingIndicators.block("100%", 44, "mp-skel-btn") else emptyNode,
        if withCtas then LoadingIndicators.block("100%", 40, "mp-skel-btn") else emptyNode
      )
    )

  private def currencySwitch(ctrl: ConfiguratorController, currency: Currency, lang: Language): Node =
    Controls.segmented[Currency](
      List(Currency.CZK, Currency.EUR).map(c => c -> (span(c.toString): Node)),
      currency,
      c => ctrl.setDisplayCurrency(c),
      ariaLabel = if lang == Language.Cs then "Měna" else "Currency"
    )

  private def quoteErrors(err: StorefrontError): List[String] = err match
    case StorefrontError.CatalogFailure(CatalogError.ConfigurationValidationFailed(errs)) =>
      errs.toList.map(_.message)
    case other => List(other.message)

  private def quoteErrorBanner(ctrl: ConfiguratorController, err: StorefrontError): Node =
    alertBanner(BadgeTone.Rose, span(child.text <-- ctrl.i18n.t("cfg-errors-title")), quoteErrors(err))

  private def unitNetOf(res: ProductBuilderQuoteResult): Money =
    val q = res.pricing.effectiveQuote
    Money(q.netTotal.value / BigDecimal(q.quantity.value.max(1))).rounded

  /** Headline price block: optional walk-in strikethrough, gross, net, VAT & per-piece price. */
  private def renderPriceBlock(ctrl: ConfiguratorController, res: ProductBuilderQuoteResult, lang: Language): Node =
    val q      = res.pricing.effectiveQuote
    val qCur   = q.currency
    val vatPct = q.tax.rate.value.bigDecimal.stripTrailingZeros.toPlainString
    div(
      cls := "mp-num",
      flexDirection.column,
      gap             := "6px",
      padding         := "16px",
      borderRadius    := "14px",
      backgroundColor := surfaceAlt,
      border          := s"1px solid ${Palette.edge}",
      res.pricing.walkInBaseQuote match {
        case Some(walkIn) =>
          div(
            rowBetween,
            span(smallText, child.text <-- ctrl.i18n.t("cfg-quote-walkin")),
            span(smallText, textDecoration := "line-through", formatMoney(walkIn.grossTotal, qCur, lang))
          )
        case None => emptyNode
      },
      div(
        rowBetween,
        span(
          fontSize   := "13px",
          fontWeight := "600",
          color      := inkSecondary,
          child.text <-- ctrl.i18n.t("cfg-quote-gross")
        ),
        span(fontSize := "26px", fontWeight := "800", color := ink, formatMoney(q.grossTotal, qCur, lang))
      ),
      div(
        rowBetween,
        span(smallText, child.text <-- ctrl.i18n.t("cfg-quote-net")),
        span(fontSize := "13px", fontWeight := "600", color := inkSecondary, formatMoney(q.netTotal, qCur, lang))
      ),
      div(
        rowBetween,
        span(smallText, child.text <-- ctrl.i18n.t("cfg-quote-vat", Map("rate" -> vatPct))),
        span(smallText, formatMoney(q.tax.taxAmount, qCur, lang))
      ),
      div(
        rowBetween,
        span(smallText, child.text <-- ctrl.i18n.t("cfg-quote-unit")),
        span(fontSize := "13px", fontWeight := "700", color := brand, formatMoney(unitNetOf(res), qCur, lang))
      )
    )

  /** B2B savings banner plus volume-multiplier / attached-artwork badges. */
  private def renderSavingsAndBadges(
      ctrl: ConfiguratorController,
      res: ProductBuilderQuoteResult,
      d: DraftConfig,
      lang: Language
  ): Node =
    val q    = res.pricing.effectiveQuote
    val qCur = q.currency
    div(
      display.contents,
      (res.pricing.savingsNet, res.pricing.savingsPercent) match {
        case (Some(sav), Some(pct)) if sav.value > BigDecimal(0) =>
          div(
            padding         := "10px 12px",
            borderRadius    := "10px",
            backgroundColor := emeraldSoft,
            border          := s"1px solid ${emeraldBorder}",
            color           := emeraldInk,
            fontSize        := "13px",
            fontWeight      := "600",
            child.text <-- ctrl.i18n.t(
              "cfg-quote-savings",
              Map(
                "amount" -> formatMoney(sav, qCur, lang),
                "pct"    -> pct.setScale(1, BigDecimal.RoundingMode.HALF_UP).toString
              )
            )
          )
        case _ => emptyNode
      },
      if q.volumeMultiplier != BigDecimal(1) || d.artworks.nonEmpty then
        div(
          flexDirection.row,
          flexWrap := "wrap",
          gap      := "6px",
          if q.volumeMultiplier != BigDecimal(1) then
            badge(
              s"${if lang == Language.Cs then "Množstevní koef." else "Volume mult."}: ${q.volumeMultiplier}×",
              BadgeTone.Brand
            )
          else emptyNode,
          if d.artworks.nonEmpty then
            reactiveBadge(
              ctrl.i18n.t("cfg-artwork-attached-badge", Map("count" -> d.artworks.size.toString)),
              BadgeTone.Emerald
            )
          else emptyNode
        )
      else emptyNode
    )

  /** Prepress warnings, press imposition / weight and the localized price breakdown. */
  private def renderQuoteFootnotes(ctrl: ConfiguratorController, res: ProductBuilderQuoteResult, lang: Language): Node =
    val qCur = res.pricing.effectiveQuote.currency
    div(
      display.contents,
      if res.configuration.warnings.nonEmpty then
        alertBanner(
          BadgeTone.Amber,
          span(child.text <-- ctrl.i18n.t("cfg-warnings-title")),
          res.configuration.warnings.map(_.reason(lang))
        )
      else emptyNode,
      renderImpositionDetails(ctrl, res.configuration.product, lang),
      if res.localizedBreakdown.nonEmpty then
        div(
          flexDirection.column,
          gap       := "6px",
          borderTop := s"1px solid ${Palette.edge}",
          padding   := "12px 0 0 0",
          div(
            fontSize      := "12px",
            fontWeight    := "700",
            color         := inkMuted,
            letterSpacing := "0.3px",
            child.text <-- ctrl.i18n.t("cfg-quote-breakdown")
          ),
          div(
            cls := "mp-num",
            flexDirection.column,
            gap := "4px",
            res.localizedBreakdown.map { line =>
              div(
                rowBetween,
                fontSize := "12px",
                gap      := "12px",
                span(color      := inkSecondary, line.label),
                span(fontWeight := "600", color := ink, formatMoney(line.total, qCur, lang))
              )
            }
          )
        )
      else emptyNode
    )

  /** Compact "what you're ordering" recap shown in the expanded mobile sheet. */
  private def renderConfigRecap(
      ctrl: ConfiguratorController,
      res: ProductBuilderQuoteResult,
      d: DraftConfig,
      lang: Language
  ): Node =
    val prod                                       = res.configuration.product
    def row(labelKey: String, value: String): Node =
      div(
        rowBetween,
        fontSize   := "13px",
        gap        := "12px",
        alignItems := "flex-start",
        span(color      := inkSecondary, flexShrink := 0.0, child.text <-- ctrl.i18n.t(labelKey)),
        span(fontWeight := "600", color             := ink, textAlign := "right", value)
      )
    div(
      flexDirection.column,
      gap := "6px",
      div(
        fontSize      := "12px",
        fontWeight    := "700",
        color         := inkMuted,
        letterSpacing := "0.3px",
        child.text <-- ctrl.i18n.t("cfg-dock-recap")
      ),
      row("cfg-dock-recap-product", prod.categoryName(lang)),
      row("cfg-dock-recap-size", formatDimension(prod.specs.dimensions.finishedBoundingBox)),
      row("cfg-dock-recap-quantity", s"${prod.specs.quantity.value} ${if lang == Language.Cs then "ks" else "pcs"}"),
      row("cfg-dock-recap-speed", speedLabel(d.speed, lang)),
      prod.components.toList.map { c =>
        val print = c.print.map(p => s" · ${p.ink.notation}").getOrElse("")
        val fins  = if c.finishes.isEmpty then "" else " · " + c.finishes.map(_.finish.name(lang)).mkString(", ")
        div(
          rowBetween,
          fontSize   := "13px",
          gap        := "12px",
          alignItems := "flex-start",
          span(
            color      := inkSecondary,
            flexShrink := 0.0,
            child.text <-- (if prod.components.size > 1 then Val(c.key.value)
                            else ctrl.i18n.t("cfg-dock-recap-material"))
          ),
          span(fontWeight := "600", color := ink, textAlign := "right", s"${c.material.name(lang)}$print$fins")
        )
      }
    )

  /** Banner shown while a cart line is re-opened: what saving will do, and a way out. */
  private def lineModeBanner(ctrl: ConfiguratorController): Node =
    div(
      display.contents,
      child <-- ctrl.lineMode.map({
        case None       => emptyNode
        case Some(mode) =>
          val (icon, title, desc) = mode match
            case _: CartLineMode.Edit => (Icons.Icon.Pencil, "cfg-line-edit-title", "cfg-line-edit-desc")
            case _: CartLineMode.Copy => (Icons.Icon.Copy, "cfg-line-copy-title", "cfg-line-copy-desc")
          div(
            cls  := "mp-cfg-line-banner",
            role := "status",
            span(cls := "mp-cfg-line-banner-icon", Icons(icon, 18)),
            div(
              flexDirection.column,
              gap      := "2px",
              flexGrow := 1.0,
              div(fontWeight := "700", fontSize    := "14px", child.text <-- ctrl.i18n.t(title)),
              div(fontSize   := "13px", lineHeight := "1.4", child.text <-- ctrl.i18n.t(desc))
            ),
            button(
              cls := "mp-btn mp-btn-ghost mp-btn-sm",
              onClick.run(ctrl.leaveLineMode),
              child.text <-- ctrl.i18n.t("cfg-line-cancel")
            )
          )
      })
    )

  /** Add-to-cart button with idle → adding → added ✓ feedback ("Save changes" while editing a cart line). */
  private def addToCartButton(
      ctrl: ConfiguratorController,
      feedback: CartFeedback,
      size: String,
      compactLabel: Boolean,
      action: => UIO[Boolean]
  ): Node =
    div(
      display.contents,
      child <-- ctrl.lineMode.map({ mode =>
        val editing           = mode.exists(_.isInstanceOf[CartLineMode.Edit])
        val (tone, icon, key) = (feedback, editing) match
          case (CartFeedback.Idle, false) =>
            ("mp-btn-primary", Icons.Icon.Cart, if compactLabel then "cfg-dock-add" else "cfg-btn-add-cart")
          case (CartFeedback.Idle, true) =>
            ("mp-btn-primary", Icons.Icon.Check, if compactLabel then "cfg-dock-save-line" else "cfg-btn-save-line")
          case (CartFeedback.Adding, false) => ("mp-btn-primary", Icons.Icon.Clock, "cfg-btn-adding")
          case (CartFeedback.Adding, true)  => ("mp-btn-primary", Icons.Icon.Clock, "cfg-btn-saving-line")
          case (CartFeedback.Added, false)  => ("mp-btn-success", Icons.Icon.Check, "cfg-btn-added")
          case (CartFeedback.Added, true)   => ("mp-btn-success", Icons.Icon.Check, "cfg-btn-saved-line")
        button(
          cls       := s"mp-btn $tone $size",
          disabled  := (feedback == CartFeedback.Adding),
          aria.live := "polite",
          onClick.run(ctrl.runAddToCart(action)),
          Icons(icon, 18),
          span(child.text <-- ctrl.i18n.t(key))
        )
      })
    )

  /** "Quick Order" for a new product; hidden while a cart line is re-opened (it belongs in the cart). */
  private def quickOrderButton(
      ctrl: ConfiguratorController,
      extraClass: String,
      iconSize: Int,
      action: => UIO[Unit]
  ): Node =
    div(
      display.contents,
      child <-- ctrl.lineMode.map({
        case Some(_) => emptyNode
        case None    =>
          button(
            cls   := s"mp-btn mp-btn-secondary $extraClass",
            width := "100%",
            onClick.run(ctrl.collapseDock *> action),
            Icons(Icons.Icon.Zap, iconSize),
            span(child.text <-- ctrl.i18n.t("cfg-btn-quick-order"))
          )
      })
    )

  /** Host-specific call-to-action buttons (desktop sidebar & expanded mobile sheet). */
  private def renderCtas(
      ctrl: ConfiguratorController,
      host: ConfiguratorHost,
      d: DraftConfig,
      res: ProductBuilderQuoteResult,
      feedback: CartFeedback
  ): Node =
    host match
      case sf: ConfiguratorHost.Storefront =>
        div(
          flexDirection.column,
          gap := "8px",
          addToCartButton(ctrl, feedback, "mp-btn-lg mp-btn-full", compactLabel = false, sf.onAddToCart(d, res)),
          quickOrderButton(ctrl, "mp-btn-lg mp-btn-full", 17, sf.onQuickOrder(d, res))
        )
      case ConfiguratorHost.Calculator(_, onRequestEmailOrder) =>
        button(
          cls := "mp-btn mp-btn-primary mp-btn-lg mp-btn-full",
          onClick.run(onRequestEmailOrder(d, res)),
          Icons(Icons.Icon.Mail, 17),
          span(child.text <-- ctrl.i18n.t("cfg-btn-email-order"))
        )

  // ── Mobile / Tablet Price Dock ───────────────────────────────────────────
  //
  // Below 960px the sidebar is hidden and this dock sticks to the bottom of the viewport:
  // a compact bar (live gross price + per-piece + primary CTA) that expands into a sheet with the
  // full summary, configuration recap, breakdown & secondary actions. Adding to cart collapses
  // the sheet, flips the button to "Added ✓" and the cart rises from the same bottom edge.

  private def renderDock(ctrl: ConfiguratorController, host: ConfiguratorHost): Node =
    val dockSignal =
      ctrl.quoteStatus
        .combineLatest(ctrl.draft)
        .combineLatest(ctrl.displayCurrency)
        .combineLatest(ctrl.i18n.language)
        .combineLatest(ctrl.dockExpanded)
        .combineLatest(ctrl.cartFeedback)

    div(
      display.contents,
      child <-- dockSignal.map({ case (((((status, d), cur), lang), expanded), feedback) =>
        val readyOpt = status match
          case QuoteStatus.Ready(res) => Some(res)
          case _                      => None

        div(
          display.contents,
          if expanded then div(cls := "mp-dock-backdrop", aria.hidden := true, onClick.run(ctrl.collapseDock))
          else emptyNode,
          div(
            cls        := (if expanded then "mp-dock mp-dock-open" else "mp-dock"),
            role       := "region",
            aria.label := (if lang == Language.Cs then "Cena" else "Price"),
            if expanded then renderDockSheet(ctrl, status, d, cur, lang, host, feedback) else emptyNode,
            div(
              cls := "mp-dock-bar",
              button(
                cls           := "mp-dock-toggle",
                aria.expanded := expanded,
                aria.label    := (if lang == Language.Cs then "Zobrazit detail ceny" else "Show price details"),
                onClick.run(ctrl.toggleDock),
                renderDockPrice(ctrl, status, lang),
                span(
                  cls := "mp-dock-chevron",
                  Icons(if expanded then Icons.Icon.ChevronDown else Icons.Icon.ChevronUp, 18)
                )
              ),
              readyOpt match
                case Some(res) =>
                  host match
                    case sf: ConfiguratorHost.Storefront =>
                      addToCartButton(ctrl, feedback, "mp-dock-cta", compactLabel = true, sf.onAddToCart(d, res))
                    case ConfiguratorHost.Calculator(_, onRequestEmailOrder) =>
                      button(
                        cls := "mp-btn mp-btn-primary mp-dock-cta",
                        onClick.run(onRequestEmailOrder(d, res)),
                        Icons(Icons.Icon.Mail, 17),
                        span(child.text <-- ctrl.i18n.t("cfg-dock-email"))
                      )
                case None =>
                  button(
                    cls      := "mp-btn mp-btn-primary mp-dock-cta",
                    disabled := true,
                    Icons(Icons.Icon.Cart, 18),
                    span(child.text <-- ctrl.i18n.t("cfg-dock-add"))
                  )
            )
          )
        )
      })
    )

  /** Collapsed-bar price: gross total headline + per-piece / quantity subline (or loading / error state). */
  private def renderDockPrice(ctrl: ConfiguratorController, status: QuoteStatus, lang: Language): Node =
    div(
      cls := "mp-num",
      flexDirection.column,
      gap        := "1px",
      minWidth   := "0",
      flexGrow   := 1.0,
      alignItems := "flex-start",
      status match
        case QuoteStatus.Loading =>
          div(
            display.contents,
            span(cls := "mp-dock-label", child.text <-- ctrl.i18n.t("cfg-quote-gross")),
            LoadingIndicators.inlinePrice(ctrl.i18n.t("cfg-quote-calculating"), widthPx = 110, heightPx = 20),
            span(cls := "mp-skel mp-dock-sub", aria.hidden := true, width := "90px", height := "10px")
          )
        case QuoteStatus.Failed(err) =>
          div(
            display.contents,
            span(cls := "mp-dock-label", color := rose, child.text <-- ctrl.i18n.t("cfg-errors-title")),
            span(
              cls      := "mp-dock-price",
              color    := roseInk,
              fontSize := "15px",
              child.text <-- ctrl.i18n.t("cfg-dock-fix", Map("count" -> quoteErrors(err).size.toString))
            )
          )
        case QuoteStatus.Ready(res) =>
          val q          = res.pricing.effectiveQuote
          val qCur       = q.currency
          val hasSavings = res.pricing.savingsNet.exists(_.value > BigDecimal(0))
          div(
            display.contents,
            span(cls := "mp-dock-label", child.text <-- ctrl.i18n.t("cfg-quote-gross")),
            div(
              flexDirection.row,
              alignItems := "center",
              gap        := "8px",
              minWidth   := "0",
              span(cls := "mp-dock-price", formatMoney(q.grossTotal, qCur, lang)),
              res.pricing.walkInBaseQuote match
                case Some(walkIn) if hasSavings =>
                  span(
                    cls := "mp-hide-sm",
                    smallText,
                    textDecoration := "line-through",
                    formatMoney(walkIn.grossTotal, qCur, lang)
                  )
                case _ => emptyNode
            ),
            span(
              cls := "mp-dock-sub",
              child.text <-- ctrl.i18n.t(
                "cfg-dock-unit",
                Map("unit" -> formatMoney(unitNetOf(res), qCur, lang), "qty" -> q.quantity.value.toString)
              )
            )
          )
    )

  private def renderDockSheet(
      ctrl: ConfiguratorController,
      status: QuoteStatus,
      d: DraftConfig,
      cur: Currency,
      lang: Language,
      host: ConfiguratorHost,
      feedback: CartFeedback
  ): Node =
    div(
      cls := "mp-dock-sheet",
      div(cls := "mp-dock-grabber"),
      div(
        rowBetween,
        gap := "10px",
        h2(sectionTitle, margin := "0", fontSize := "16px", child.text <-- ctrl.i18n.t("cfg-quote-title")),
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "6px",
          currencySwitch(ctrl, cur, lang),
          button(
            cls        := "mp-icon-btn mp-icon-btn-sm",
            aria.label := (if lang == Language.Cs then "Zavřít" else "Close"),
            onClick.run(ctrl.collapseDock),
            Icons(Icons.Icon.Close, 16)
          )
        )
      ),
      status match
        case QuoteStatus.Loading =>
          quoteSkeleton(ctrl, withCtas = false)
        case QuoteStatus.Failed(err) =>
          quoteErrorBanner(ctrl, err)
        case QuoteStatus.Ready(res) =>
          div(
            display.contents,
            renderPriceBlock(ctrl, res, lang),
            renderSavingsAndBadges(ctrl, res, d, lang),
            renderConfigRecap(ctrl, res, d, lang),
            renderQuoteFootnotes(ctrl, res, lang),
            host match
              case sf: ConfiguratorHost.Storefront =>
                quickOrderButton(ctrl, "", 16, sf.onQuickOrder(d, res))
              case _: ConfiguratorHost.Calculator => emptyNode
          )
    )

  private def renderImpositionDetails(
      ctrl: ConfiguratorController,
      prod: ConfiguredProduct,
      lang: Language
  ): Node =
    div(
      flexDirection.column,
      gap       := "6px",
      borderTop := s"1px solid ${Palette.edge}",
      padding   := "12px 0 0 0",
      div(
        fontSize      := "12px",
        fontWeight    := "700",
        color         := inkMuted,
        letterSpacing := "0.3px",
        child.text <-- ctrl.i18n.t("cfg-quote-imposition")
      ),
      prod.weight match
        case Some(w) =>
          div(
            rowBetween,
            fontSize := "12px",
            span(color      := inkSecondary, child.text <-- ctrl.i18n.t("cfg-quote-weight")),
            span(fontWeight := "600", color := ink, formatWeight(w.totalWeight.value))
          )
        case None => emptyNode,
      prod.components.toList.map { c =>
        val summary = c.geometry.imposition match
          case ImpositionResult.SheetImposition(_, sheetSz, pcs, sheets, _, _) =>
            s"$sheets × ${formatDimension(sheetSz)} ($pcs/sh)"
          case ImpositionResult.RollImposition(_, rollW, _, linM, sqM) =>
            s"${linM.setScale(2, BigDecimal.RoundingMode.HALF_UP)} m (${sqM.value.setScale(2, BigDecimal.RoundingMode.HALF_UP)} m², ${rollW.value.intValue}mm)"
          case ImpositionResult.DiscreteUnit(units) =>
            s"$units pcs"
        div(
          rowBetween,
          fontSize := "12px",
          span(color      := inkSecondary, c.key.value),
          span(fontWeight := "600", color := ink, summary)
        )
      }
    )
