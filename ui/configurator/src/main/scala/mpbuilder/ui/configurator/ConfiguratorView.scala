package mpbuilder.ui.configurator

import kyo.*
import kyo.UI.*
import kyo.Style.{Prop as _, *}
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.shared.files.{BlobLinks, UploadZone}
import mpbuilder.ui.kit.components.{
  Button,
  ButtonSize,
  ButtonTone,
  ComboBox,
  Controls,
  FormLayout,
  IconButton,
  LoadingIndicators,
  NumberField,
  SelectField,
  TextArea
}
import mpbuilder.ui.kit.components.SignalOps.*
import mpbuilder.ui.kit.form.{FieldIssue, FieldPort, Rule, to}
import mpbuilder.ui.shared.form.DomainRules
import mpbuilder.ui.shared.components.{ArtworkComponents, CommonComponents, PriceMatrixView}
import mpbuilder.ui.kit.components.Icons
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

enum ConfiguratorHost:
  case Storefront(
      /** Adds the configured product to the cart; returns whether it succeeded (drives the "Added ✓" feedback). */
      onAddToCart: (DraftConfig, ProductBuilderQuoteResult) => Boolean < Async,
      onQuickOrder: (DraftConfig, ProductBuilderQuoteResult) => Unit < Async,
      /** The drop zone of a component's draft artwork (uploads run in the host's background). */
      artworkUpload: ComponentKey => UploadZone,
      /** Download links of uploaded artwork files. */
      blobLinks: BlobLinks,
      onPreviewArtwork: (ArtworkSubmissionView, Option[String]) => Unit < Sync = (_, _) => Kyo.unit,
      onLinkCopied: String => Unit < Async = _ => Kyo.unit,
      onArtworkRemoved: () => Unit < Async = () => Kyo.unit,
      /** Opens the Visual Editor (only hosts that bundle it provide this). */
      onDesignOnline: Option[DesignOnlineRequest => Unit < Async] = None
  )
  case Calculator(
      orderEmail: Option[String],
      onRequestEmailOrder: (DraftConfig, ProductBuilderQuoteResult) => Unit < Async
  )

/** Shared, fully responsive Kyo UI Product Configurator used by both the Storefront SPA and Standalone Calculator Widget. */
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
  ): UI =
    val quoteCombined =
      ctrl.quoteStatus
        .combineLatest(ctrl.draft)
        .combineLatest(ctrl.displayCurrency)
        .combineLatest(ctrl.i18n.language)

    div.style(Style.column.gap(20.px).width(100.pct))(
      if showHeader then
        div.style(Style.column.gap(4.px))(
          h1(ctrl.i18n.t("cfg-title")).style(Style.fontSize(26.px).fontWeight(FontWeight.w800).margin(0.px).color(ink)),
          p(ctrl.i18n.t("cfg-subtitle")).style(mutedText.margin(0.px))
        )
      else UI.empty,
      lineModeBanner(ctrl),
      div.cssClass("mp-split-layout")(
        // Left: 5-step configuration & artwork form
        div.cssClass("mp-split-main")(
          ctrl.catalogRef.combineLatest(ctrl.i18n.language).prompt.render { (catalog, lang) =>
            region(ctrl)(ctrl.currentCategory(_, catalog).isDefined) {
              case false =>
                alertBanner(
                  BadgeTone.Rose,
                  span(if lang == Language.Cs then "Produkt není dostupný" else "Product Unavailable"),
                  List(if lang == Language.Cs then "Žádná aktivní kategorie produktu není momentálně k dispozici."
                  else "No active product category is currently available.")
                )
              case true =>
                div.style(Style.column.gap(20.px))(
                  renderProductAndPresetCard(ctrl, catalog, lang),
                  region(ctrl)(ctrl.currentCategory(_, catalog)) {
                    _.fold[UI](UI.empty) { cat =>
                      UI.fragment(
                        renderComponentsCard(ctrl, catalog, cat, lang),
                        renderSpecsCard(ctrl, cat, lang),
                        renderSpeedCard(ctrl, host, lang),
                        host match
                          case sf: ConfiguratorHost.Storefront =>
                            renderArtworkCard(ctrl, cat, sf, lang)
                          case _: ConfiguratorHost.Calculator =>
                            UI.empty
                      )
                    }
                  }
                )
            }
          }
        ),
        // Right: Sticky Live Price Summary (replaced by the price dock at <= 960px)
        div.cssClass("mp-split-aside mp-dock-aside")(
          quoteCombined.render { case (((status, d), cur), lang) =>
            renderQuoteSidebar(ctrl, status, d, cur, lang, host)
          }
        )
      ),
      // Mobile / tablet: sticky bottom price dock (hidden on desktop)
      renderDock(ctrl, host),
      // On-demand Quantity & Speed Price Matrix popup modal
      renderPriceMatrixModal(ctrl)
    )

  /** A part of the page that renders again only when its `slice` of the draft changes. Every accepted keystroke changes
    * the draft, so a region with a field inside must not depend on what that field edits.
    */
  private def region[A](ctrl: ConfiguratorController)(slice: DraftConfig => A)(build: A => UI): UI =
    ctrl.draft.mapDistinct(slice).render(build)

  // ── Step 1: Product Category & Quick-Start Presets ─────────────────────────

  private def renderProductAndPresetCard(
      ctrl: ConfiguratorController,
      catalog: ProductCatalog,
      lang: Language
  ): UI =
    given AppI18n[?]                             = ctrl.i18n
    val orderedCategories: List[ProductCategory] =
      val showcases = catalog.showcases
      catalog.categories.values.toList
        .filter(_.enabled)
        .sortBy { c =>
          showcases.get(c.id).map(_.sortOrder).getOrElse(999)
        }

    def forCategory(build: ProductCategory => UI): UI =
      region(ctrl)(ctrl.currentCategory(_, catalog))(_.fold(UI.empty)(build))

    div.cssClass("mp-card")(
      div.style(rowBetween)(
        h2(ctrl.i18n.t("cfg-section-product")).style(sectionTitle.margin(0.px)),
        forCategory { cat =>
          catalog.showcases
            .get(cat.id)
            .map(sc => badge(catalogGroupLabel(sc.group, lang), BadgeTone.Brand))
            .getOrElse(UI.empty)
        }
      ),
      SelectField(
        FieldPort.of("mp-cfg-category", ctrl.draft.mapDistinct(_.categoryId), ctrl.selectCategory),
        ctrl.i18n.t("cfg-category-label")
      )(orderedCategories.map(_.id))(id => catalog.categories.get(id).fold(id.value)(_.name(lang))).compact.ui,
      forCategory(cat => cat.description.map(desc => p(desc(lang)).style(mutedText.margin(0.px))).getOrElse(UI.empty)),
      forCategory(renderPresets(ctrl, catalog, _, lang))
    )

  private def renderPresets(
      ctrl: ConfiguratorController,
      catalog: ProductCatalog,
      cat: ProductCategory,
      lang: Language
  ): UI =
    val availablePresets = cat.presets.filter(ConfiguratorController.isPresetAvailable(_, catalog))
    if availablePresets.isEmpty then UI.empty
    else
      region(ctrl)(_.activePresetId) { activeId =>
        div.style(Style.column.gap(8.px))(
          label.style(labelStyle)(ctrl.i18n.t("cfg-presets-label")),
          div.cssClass("mp-option-grid")(
            availablePresets.map { preset =>
              val isActive = activeId.contains(preset.id)
              val cls      = if isActive then "mp-option-card-active" else "mp-option-card"
              button
                .cssClass(cls)
                .onClick(ctrl.applyPreset(cat.id, preset.id))(
                  div.style(Style.fontWeight(FontWeight.w700).fontSize(14.px).color(ink))(preset.name(lang)),
                  preset.description
                    .map(desc => div.style(smallText)(desc(lang)))
                    .getOrElse(UI.empty),
                  div.style(Style.row.gap(6.px).flexWrap(FlexWrap.wrap).margin(4.px, 0.px, 0.px, 0.px))(
                    badge(s"${preset.defaultSpecs.quantity.value} pcs", BadgeTone.Neutral),
                    badge(formatDimension(preset.defaultSpecs.dimensions.finishedBoundingBox), BadgeTone.Neutral)
                  )
                )
            }*
          )
        )
      }

  // ── Step 2: Material, Printing Method, Ink & Compatible Finishes ───────────

  private def renderComponentsCard(
      ctrl: ConfiguratorController,
      catalog: ProductCatalog,
      cat: ProductCategory,
      lang: Language
  ): UI =
    div.cssClass("mp-card")(
      h2(ctrl.i18n.t("cfg-section-components")).style(sectionTitle.margin(0.px)),
      if cat.isMultiComponent then
        region(ctrl)(_.activeComponentKey) { activeKey =>
          div.style(Style.row.flexWrap(FlexWrap.wrap).gap(8.px))(
            cat.components.toList.map { tpl =>
              button
                .cssClass(if tpl.key == activeKey then "mp-pill-active" else "mp-pill")
                .onClick(ctrl.selectComponentTab(tpl.key))(
                  tpl.label(lang)
                )
            }*
          )
        }
      else UI.empty,
      region(ctrl)(d => d.components.find(_.key == d.activeComponentKey).orElse(d.components.headOption).map(_.key))(
        _.fold(UI.empty)(key => renderComponentEditor(ctrl, catalog, cat, key, lang))
      )
    )

  private def renderComponentEditor(
      ctrl: ConfiguratorController,
      catalog: ProductCatalog,
      cat: ProductCategory,
      key: ComponentKey,
      lang: Language
  ): UI =
    val tplOpt = cat.templateFor(key)

    /** The component without its finishes, whose parameters are edited in fields. */
    def forComponent(build: DraftComponent => UI): UI =
      region(ctrl)(_.component(key).map(_.copy(finishes = Nil)))(_.fold(UI.empty)(build))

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

    div.style(Style.column.gap(18.px))(
      // Material selector: searchable rich combo box + one-click weight variants
      forComponent(renderMaterialPicker(ctrl, allowedMaterials, _, lang)),

      // Printing method & Ink configuration
      if !isPrintable then
        div.style(Style.padding(10.px, 12.px).rounded(10.px).bg(surfaceAlt).color(inkSecondary).fontSize(13.px))(
          ctrl.i18n.t("cfg-non-printable")
        )
      else
        forComponent { comp =>
          val activeMethod = comp.printingMethodId.flatMap(catalog.printingMethods.get).filter(_.enabled)
          div.style(Style.column.gap(16.px))(
            div.style(Style.column.gap(8.px))(
              label.style(labelStyle)(ctrl.i18n.t("cfg-component-print-method")),
              div.style(Style.row.flexWrap(FlexWrap.wrap).gap(8.px))(
                allowedMethods.map { pm =>
                  val isSel = comp.printingMethodId.contains(pm.id)
                  button
                    .cssClass(if isSel then "mp-pill-active" else "mp-pill")
                    .onClick(ctrl.updatePrintingMethod(comp.key, pm.id))(
                      pm.name(lang)
                    )
                }*
              )
            ),
            div.style(Style.column.gap(8.px))(
              label.style(labelStyle)(ctrl.i18n.t("cfg-component-ink")),
              renderInkSelector(ctrl, comp, activeMethod, lang)
            )
          )
        }
      ,

      // Compatible Finishes grouped by FinishCategory
      div.style(Style.column.gap(10.px))(
        label.style(labelStyle)(ctrl.i18n.t("cfg-component-finishes")),
        ctrl.compatibleFinishesMap
          .combineLatest(ctrl.finishLimitsMap)
          .mapDistinct((finishes, limits) => (finishes.getOrElse(key, Nil), limits.getOrElse(key, Map.empty)))
          .prompt
          .render { (compatible, limits) =>
            if compatible.isEmpty then div.style(mutedText)(ctrl.i18n.t("cfg-no-finishes"))
            else
              val grouped = compatible.groupBy(_.finishType.category).toList.sortBy(_._1.ordinal)
              div.style(Style.column.gap(14.px))(
                grouped.map { case (fCat, finishes) =>
                  div.style(Style.column.gap(8.px))(
                    div.style(Style.fontSize(12.px).fontWeight(FontWeight.w700).color(inkMuted).letterSpacing(0.4.px))(
                      finishCategoryLabel(fCat, lang).toUpperCase
                    ),
                    div.cssClass("mp-option-grid")(
                      finishes.sortBy(_.name(lang)).map { fin =>
                        renderFinishCard(ctrl, key, fin, limits.get(fin.finishType), lang)
                      }*
                    )
                  )
                }*
              )
          }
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
      leading = Some(span.cssClass(s"mp-combo-swatch mp-swatch-${mat.surfaceCoating.toString.toLowerCase}")()),
      meta = Some(span(facets.mkString(" · "))),
      trailing = Some(span.cssClass("mp-combo-weight")(formatMaterialWeight(mat.weight)))
    )

  private def renderMaterialPicker(
      ctrl: ConfiguratorController,
      allowedMaterials: List[Material],
      comp: DraftComponent,
      lang: Language
  ): UI =
    val selectedMat = allowedMaterials.find(_.id == comp.materialId)
    val variants    = selectedMat.map(MaterialSearch.weightVariants(_, allowedMaterials)).getOrElse(Nil)
    val i18n        = ctrl.i18n

    div.style(Style.column.gap(8.px))(
      label.style(labelStyle)(i18n.t("cfg-component-material")),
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
          close = i18n.locale.map(KitLabels.of(_).close),
          keyboardHint = i18n.t("cfg-material-keyboard-hint"),
          resultCount =
            (shown, total) => i18n.t("cfg-material-count", Dict("shown" -> shown.toString, "total" -> total.toString))
        ),
        highlightTerms = MaterialSearch.highlightTerms,
        ariaLabel = if lang == Language.Cs then "Materiál" else "Material",
        idKey = s"material-${comp.key.value}"
      ),
      if variants.size > 1 then
        div.cssClass("mp-weight-variants")(
          span.style(Style.fontSize(12.px).fontWeight(FontWeight.w700).color(inkMuted))(
            i18n.t("cfg-material-weight-variants")
          ),
          div.style(Style.row.flexWrap(FlexWrap.wrap).gap(6.px))(
            variants.map { v =>
              val isSel = v.id == comp.materialId
              button
                .cssClass(if isSel then "mp-pill-active" else "mp-pill")
                .aria("pressed", isSel.toString)
                .onClick(ctrl.updateMaterial(comp.key, v.id))(formatMaterialWeight(v.weight))
            }*
          )
        )
      else UI.empty
    )

  private def renderInkSelector(
      ctrl: ConfiguratorController,
      comp: DraftComponent,
      methodOpt: Option[PrintingMethod],
      lang: Language
  ): UI =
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

    div.style(Style.row.flexWrap(FlexWrap.wrap).gap(8.px))(
      candidates.map { case (lbl, ink) =>
        val isSel = comp.inkConfiguration.contains(ink)
        button
          .cssClass(if isSel then "mp-pill-active" else "mp-pill")
          .onClick(ctrl.updateInk(comp.key, ink))(lbl)
      }*
    )

  private def renderFinishCard(
      ctrl: ConfiguratorController,
      compKey: ComponentKey,
      finish: Finish,
      limitOpt: Option[BigDecimal],
      lang: Language
  ): UI =
    region(ctrl)(_.finish(compKey, finish.id).isDefined) { isSelected =>
      div.cssClass(if isSelected then "mp-option-card-active" else "mp-option-card")(
        div
          .style(rowBetween.cursor(Cursor.pointer))
          .onClick(ctrl.toggleFinish(compKey, finish))(
            div.style(Style.column.gap(2.px))(
              div.style(Style.fontWeight(FontWeight.w700).fontSize(13.px).color(ink))(finish.name(lang)),
              finish.description.map(desc => div.style(smallText)(desc(lang))).getOrElse(UI.empty)
            ),
            span.style(
              Style.row
                .align(Alignment.center)
                .justify(Justification.center)
                .width(24.px)
                .height(24.px)
                .flexShrink(0.0)
                .rounded(999.px)
                .bg(if isSelected then brand else surfaceAlt)
                .color(if isSelected then Color.white else inkMuted)
                .border(1.px, if isSelected then brand else Palette.border)
                .transition(TransitionProperty.all, 140, Easing.easeOut)
            )(Icons(if isSelected then Icons.Icon.Check else Icons.Icon.Plus, 14, 2.4))
          ),
        if !isSelected then UI.empty
        else
          div.style(
            Style.column
              .gap(8.px)
              .margin(8.px, 0.px, 0.px, 0.px)
              .padding(8.px, 0.px, 0.px, 0.px)
              .borderTop(1.px, Palette.border)
          )(
            // Side selector if Selectable
            finish.sidePolicy match {
              case FinishSidePolicy.Selectable(allowed, _) =>
                div.style(Style.column.gap(4.px))(
                  div.style(smallText.fontWeight(FontWeight.w600))(ctrl.i18n.t("cfg-finish-side")),
                  pills(ctrl)(
                    _.finish(compKey, finish.id).flatMap(_.requestedSide),
                    allowed.toList.sortBy(_.ordinal).map(side => Some(side) -> finishSideLabel(side, lang))
                  )(_.fold(Kyo.unit: Unit < Async)(ctrl.updateFinishSide(compKey, finish.id, _)))
                )
              case _ => UI.empty
            },

            // Parameter editor based on FinishParamSchema
            renderFinishParamEditor(ctrl, compKey, finish, limitOpt, lang)
          )
      )
    }

  /** A row of small pills over one value of the draft. */
  private def pills[A](ctrl: ConfiguratorController)(current: DraftConfig => A, options: List[(A, String)])(
      onSelect: A => Unit < Async
  ): UI =
    region(ctrl)(current) { now =>
      div.style(Style.row.flexWrap(FlexWrap.wrap).gap(6.px))(
        options.map { (value, text) =>
          button
            .cssClass(if value == now then "mp-pill-active" else "mp-pill")
            .style(Style.padding(4.px, 10.px).fontSize(12.px))
            .onClick(onSelect(value))(text)
        }*
      )
    }

  private def renderFinishParamEditor(
      ctrl: ConfiguratorController,
      compKey: ComponentKey,
      finish: Finish,
      limitOpt: Option[BigDecimal],
      lang: Language
  ): UI =
    given AppI18n[?] = ctrl.i18n

    def paramsOf(d: DraftConfig): Option[FinishParams]       = d.finish(compKey, finish.id).flatMap(_.params)
    def update(params: FinishParams): Unit < Async           = ctrl.updateFinishParams(compKey, finish.id, params)
    def param[A](read: Option[FinishParams] => A): Signal[A] = ctrl.draft.mapDistinct(d => read(paramsOf(d)))
    def titled(key: String)(content: UI): UI                 =
      div.style(Style.column.gap(4.px))(
        div.style(smallText.fontWeight(FontWeight.w600))(ctrl.i18n.t(key)),
        content
      )
    def number[A: Numeric](labelKey: String, value: Signal[A], rule: Rule[String, A])(onChange: A => Unit < Async) =
      NumberField(
        ctrl.numbers(s"mp-cfg-${compKey.value}-${finish.id.value}", value, rule)(onChange),
        ctrl.i18n.t(labelKey)
      ).small

    finish.paramSchema match
      case FinishParamSchema.NoParams => UI.empty

      case FinishParamSchema.RoundCornersSchema(allowedCounts, minR, maxR) =>
        val counts                                            = allowedCounts.toList.sorted
        def corners(params: Option[FinishParams]): (Int, Int) = params match
          case Some(FinishParams.RoundCorners(c, r)) => (c, r)
          case _                                     => (counts.lastOption.getOrElse(4), minR)
        def change(f: (Int, Int) => (Int, Int)): Unit < Async =
          ctrl.draft.get.map { d =>
            val (count, radius) = f.tupled(corners(paramsOf(d)))
            update(FinishParams.RoundCorners(count, radius))
          }
        div.style(Style.column.gap(8.px))(
          titled("cfg-param-corners")(
            pills(ctrl)(d => corners(paramsOf(d))._1, counts.map(c => c -> c.toString))(c => change((_, r) => (c, r)))
          ),
          number("cfg-param-radius", param(corners(_)._2), Rule.int(Some(minR), Some(maxR)))(r =>
            change((c, _) => (c, r))
          ).whole.suffix("mm").ui
        )

      case FinishParamSchema.FoilColorSchema(allowedColors) =>
        titled("cfg-param-foil-color")(
          pills(ctrl)(
            d =>
              paramsOf(d) match
                case Some(FinishParams.FoilStamping(c)) => c
                case _                                  => allowedColors.headOption.getOrElse(FoilColor.Gold)
            ,
            allowedColors.toList.sortBy(_.ordinal).map(c => c -> foilColorLabel(c, lang))
          )(c => update(FinishParams.FoilStamping(c)))
        )

      case FinishParamSchema.GrommetSpacingSchema(spacings) =>
        val sorted = spacings.toList.sorted
        titled("cfg-param-spacing")(
          pills(ctrl)(
            d =>
              paramsOf(d) match
                case Some(FinishParams.Grommets(s)) => s
                case _                              => sorted.headOption.getOrElse(500)
            ,
            sorted.map(s => s -> s"$s mm")
          )(s => update(FinishParams.Grommets(s)))
        )

      case FinishParamSchema.PerforationSchema(minP, maxP) =>
        val effMax  = limitOpt.map(_.toInt.min(maxP)).getOrElse(maxP)
        val current = param {
          case Some(FinishParams.Perforation(p)) => p
          case _                                 => math.max(minP, 50)
        }
        number("cfg-param-pitch", current, Rule.int(Some(minP), Some(effMax)))(p =>
          update(FinishParams.Perforation(p))
        ).whole.suffix("mm").ui

      case FinishParamSchema.LinearLengthSchema(minM, maxM) =>
        val effMax  = limitOpt.map(_.min(maxM)).getOrElse(maxM)
        val current = param {
          case Some(FinishParams.LinearLength(m)) => m
          case _                                  => minM.max(BigDecimal(1))
        }
        number("cfg-param-length", current, Rule.decimal(Some(minM), Some(effMax)))(m =>
          update(FinishParams.LinearLength(m))
        ).suffix("m").ui

      case FinishParamSchema.CreaseCountSchema(minC, maxC) =>
        val effMax  = limitOpt.map(_.toInt.min(maxC)).getOrElse(maxC)
        val current = param {
          case Some(FinishParams.Scoring(c)) => c
          case _                             => minC
        }
        number("cfg-param-creases", current, Rule.int(Some(minC), Some(effMax)))(c =>
          update(FinishParams.Scoring(c))
        ).whole
          .help(ctrl.i18n.t("cfg-param-max-hint", Dict("max" -> effMax.toString)))
          .ui

  // ── Step 3: Dimensions, Quantity, Versions, Orientation, Binding & Delivery ─

  private def renderSpecsCard(ctrl: ConfiguratorController, cat: ProductCategory, lang: Language): UI =
    given AppI18n[?] = ctrl.i18n

    val quantity =
      ctrl.numbers("mp-cfg-quantity", ctrl.draft.map(_.specs.quantity.value), Rule.int(Some(1), Some(1000000)))(q =>
        ctrl.updateSpecs(_.copy(quantity = Quantity.unsafe(q)))
      )
    val versions =
      ctrl.numbers("mp-cfg-versions", ctrl.draft.map(_.specs.versionCount.value), Rule.int(Some(1), Some(50)))(v =>
        ctrl.updateSpecs(_.copy(versionCount = VersionCount.unsafe(v)))
      )

    div.cssClass("mp-card")(
      h2(ctrl.i18n.t("cfg-section-specs")).style(sectionTitle.margin(0.px)),

      // Dimensions editor (archetype-aware)
      renderDimensionsEditor(ctrl, lang),

      // Quantity pills + custom input + Artwork Versions
      div.style(Style.column.gap(8.px))(
        div.style(rowBetween.flexWrap(FlexWrap.wrap))(
          label.style(labelStyle)(ctrl.i18n.t("cfg-quantity-label")),
          Button(ctrl.i18n.t("matrix-open-btn")).ghost.small
            .icon(Icons.Icon.Percent)
            .layout("mp-matrix-trigger")
            .onClick(ctrl.openPriceMatrix)
            .ui
        ),
        region(ctrl)(_.specs.quantity.value) { current =>
          div.style(Style.row.flexWrap(FlexWrap.wrap).gap(6.px))(
            UI.fragment(
              standardQuantities.map { q =>
                button
                  .cssClass(if current == q then "mp-pill-active" else "mp-pill")
                  .style(Style.padding(6.px, 12.px))
                  .onClick(quantity.reset.andThen(ctrl.updateSpecs(_.copy(quantity = Quantity.unsafe(q)))))(q.toString)
              }*
            ),
            if standardQuantities.contains(current) then UI.empty else customPill(ctrl, Style.padding(6.px, 12.px))
          )
        },
        FormLayout.row(
          NumberField(quantity, ctrl.i18n.t("cfg-quantity-label")).whole.compact.ui,
          NumberField(versions, ctrl.i18n.t("cfg-versions-label")).whole.compact
            .help(ctrl.i18n.t("cfg-versions-hint"))
            .ui
        )
      ),

      // Orientation (when required or present)
      region(ctrl)(d =>
        (cat.specRequirements.requiresOrientation || d.specs.orientation.isDefined, d.specs.orientation)
      ) {
        case (false, _)      => UI.empty
        case (true, current) =>
          val curOrient = current.getOrElse(Orientation.Portrait)
          div.style(Style.column.gap(6.px))(
            label.style(labelStyle)(ctrl.i18n.t("cfg-orientation-label")),
            div.style(Style.row.gap(8.px))(
              List(
                Orientation.Portrait  -> "cfg-orientation-portrait",
                Orientation.Landscape -> "cfg-orientation-landscape"
              ).map { (orientation, key) =>
                button
                  .cssClass(if curOrient == orientation then "mp-pill-active" else "mp-pill")
                  .onClick(ctrl.updateSpecs(_.copy(orientation = Some(orientation))))(ctrl.i18n.t(key))
              }*
            )
          )
      },

      // Binding (when required or present)
      region(ctrl)(d => cat.specRequirements.requiresBinding || d.specs.binding.isDefined) {
        case false => UI.empty
        case true  => renderBindingEditor(ctrl, lang)
      },

      // Delivery Format
      region(ctrl)(_.specs.deliveryFormat) { current =>
        div.style(Style.column.gap(6.px))(
          label.style(labelStyle)(ctrl.i18n.t("cfg-delivery-format")),
          div.style(Style.row.flexWrap(FlexWrap.wrap).gap(6.px))(
            List(
              DeliveryFormat.CutSingles,
              DeliveryFormat.KissCutSheets,
              DeliveryFormat.RollLabels(76, 1),
              DeliveryFormat.PackedUnits
            ).map { df =>
              button
                .cssClass(if current == df then "mp-pill-active" else "mp-pill")
                .onClick(ctrl.updateSpecs(_.copy(deliveryFormat = df)))(deliveryFormatLabel(df, lang))
            }*
          )
        )
      }
    )

  /** Marks a value that is none of the standard ones. */
  private def customPill(ctrl: ConfiguratorController, style: Style): UI =
    span
      .cssClass("mp-pill-active")
      .style(style.cursor(Cursor.defaultCursor))(ctrl.i18n.t("cfg-custom-option"))

  private def renderBindingEditor(ctrl: ConfiguratorController, lang: Language): UI =
    given AppI18n[?] = ctrl.i18n

    def binding(specs: ProductSpecs): BindingSpec = specs.binding.getOrElse(BindingSpec(BindingMethod.SaddleStitch, 16))
    def update(f: BindingSpec => BindingSpec): Unit < Async =
      ctrl.updateSpecs(specs => specs.copy(binding = Some(f(binding(specs)))))
    val pages =
      ctrl.numbers("mp-cfg-pages", ctrl.draft.map(d => binding(d.specs).totalPages), Rule.int(Some(4), Some(1000)))(p =>
        update(_.copy(totalPages = p))
      )

    div.style(Style.column.gap(10.px).padding(12.px).rounded(12.px).bg(surfaceAlt).border(1.px, Palette.border))(
      label.style(labelStyle)(ctrl.i18n.t("cfg-binding-method")),
      region(ctrl)(d => binding(d.specs).method) { method =>
        div.style(Style.row.flexWrap(FlexWrap.wrap).gap(6.px))(
          BindingMethod.values.toList.map { bm =>
            button
              .cssClass(if bm == method then "mp-pill-active" else "mp-pill")
              .onClick(update(_.copy(method = bm)))(bindingMethodLabel(bm, lang))
          }*
        )
      },
      FormLayout.row(
        NumberField(pages, ctrl.i18n.t("cfg-binding-pages")).whole.compact.ui,
        div.style(Style.row.align(Alignment.center).gap(8.px).padding(18.px, 0.px, 0.px, 0.px))(
          region(ctrl)(d => binding(d.specs).selfCover) { selfCover =>
            checkbox.checked(selfCover).onChange(checked => update(_.copy(selfCover = checked)))
          },
          span(ctrl.i18n.t("cfg-binding-self-cover")).style(Style.fontSize(13.px).color(inkSecondary))
        )
      )
    )

  /** One editable measure of the product's dimensions; the name is its i18n key. */
  private enum Measure(val key: String):
    case Length   extends Measure("cfg-length")
    case Width    extends Measure("cfg-width")
    case Height   extends Measure("cfg-height")
    case Diameter extends Measure("cfg-diameter")

    /** `None` when the dimensions have no such measure. */
    def of(dims: ProductDimensions): Option[PositiveMm] = (this, dims) match
      case (Length, ProductDimensions.Box3D(box, _)) => Some(box.length)
      case (Width, ProductDimensions.Box3D(box, _))  => Some(box.width)
      case (Height, ProductDimensions.Box3D(box, _)) => Some(box.height)
      case (Diameter, ProductDimensions.Circular(d)) => Some(d)
      case (Width, other)                            => sizeOf(other).map(_.width)
      case (Height, other)                           => sizeOf(other).map(_.height)
      case _                                         => None

    def set(dims: ProductDimensions, mm: PositiveMm): ProductDimensions = (this, dims) match
      case (Length, ProductDimensions.Box3D(box, blank)) => ProductDimensions.Box3D(box.copy(length = mm), blank)
      case (Width, ProductDimensions.Box3D(box, blank))  => ProductDimensions.Box3D(box.copy(width = mm), blank)
      case (Height, ProductDimensions.Box3D(box, blank)) => ProductDimensions.Box3D(box.copy(height = mm), blank)
      case (Diameter, ProductDimensions.Circular(_))     => ProductDimensions.Circular(mm)
      case (Width, other)                                => resize(other)(_.copy(width = mm))
      case (Height, other)                               => resize(other)(_.copy(height = mm))
      case _                                             => dims

  /** The finished size of everything flat. */
  private def sizeOf(dims: ProductDimensions): Option[Dimension2D] = dims match
    case ProductDimensions.Flat2D(size)       => Some(size)
    case ProductDimensions.Folded2D(size, _)  => Some(size)
    case ProductDimensions.PrintArea(size, _) => Some(size)
    case _                                    => None

  private def resize(dims: ProductDimensions)(f: Dimension2D => Dimension2D): ProductDimensions = dims match
    case ProductDimensions.Flat2D(size)          => ProductDimensions.Flat2D(f(size))
    case ProductDimensions.Folded2D(size, fold)  => ProductDimensions.Folded2D(f(size), fold)
    case ProductDimensions.PrintArea(size, name) => ProductDimensions.PrintArea(f(size), name)
    case other                                   => other

  private val positiveMm: Rule[String, PositiveMm] =
    Rule.decimal().to(DomainRules.of(PositiveMm(_), FieldIssue.App("cfg-error-positive")))

  private def renderDimensionsEditor(ctrl: ConfiguratorController, lang: Language): UI =
    given AppI18n[?] = ctrl.i18n

    def update(f: ProductDimensions => ProductDimensions): Unit < Async =
      ctrl.updateSpecs(specs => specs.copy(dimensions = f(specs.dimensions)))

    // Which fields and presets there are, but not their values: the fields must survive typing.
    region(ctrl) { d =>
      val dims    = d.specs.dimensions
      val presets = dims match
        case _: ProductDimensions.Flat2D   => standardSizes
        case _: ProductDimensions.Folded2D => standardSizes.filter(e => e._1.startsWith("A") || e._1 == "DL")
        case _                             => Nil
      (Measure.values.toList.filter(_.of(dims).isDefined), presets, dims.foldTypeOpt.isDefined)
    } { (measures, presets, isFolded) =>
      val fields = measures.map { m =>
        // The fallback is never seen: without this measure the fields around it are replaced.
        val value = ctrl.draft.map(d => m.of(d.specs.dimensions).getOrElse(PositiveMm.unsafe(1)))
        m -> ctrl.numbers.of(s"mp-${m.key}", value, positiveMm, _.value)(mm => update(m.set(_, mm)))
      }
      val dropTyped = Kyo.foreachDiscard(fields)(_._2.reset)

      div.style(Style.column.gap(10.px))(
        div.style(rowBetween)(
          label.style(labelStyle)(ctrl.i18n.t("cfg-dimensions-label")),
          region(ctrl)(_.specs.dimensions match
            case ProductDimensions.PrintArea(_, variant) => variant
            case _                                       => None)(_.fold(UI.empty)(badge(_, BadgeTone.Brand)))
        ),
        if presets.isEmpty then UI.empty
        else
          region(ctrl)(d => sizeOf(d.specs.dimensions)) { size =>
            div.style(Style.row.flexWrap(FlexWrap.wrap).gap(6.px))(
              UI.fragment(
                presets.map { (name, dim) =>
                  button
                    .cssClass(if size.contains(dim) then "mp-pill-active" else "mp-pill")
                    .style(Style.padding(5.px, 10.px).fontSize(12.px))
                    .onClick(dropTyped.andThen(update(resize(_)(_ => dim))))(name)
                }*
              ),
              if presets.exists((_, dim) => size.contains(dim)) then UI.empty
              else customPill(ctrl, Style.padding(5.px, 10.px).fontSize(12.px))
            )
          }
        ,
        FormLayout.row(
          fields.map((m, port) => NumberField(port, ctrl.i18n.t(m.key)).suffix("mm").compact.ui)*
        ),
        if !isFolded then UI.empty
        else
          div.style(Style.column.gap(6.px))(
            label.style(smallText.fontWeight(FontWeight.w600))(ctrl.i18n.t("cfg-fold-type")),
            pills(ctrl)(
              _.specs.dimensions.foldTypeOpt,
              FoldType.values.toList.map(ft => Some(ft) -> foldTypeLabel(ft, lang))
            ) {
              case Some(ft) =>
                update {
                  case ProductDimensions.Folded2D(size, _) => ProductDimensions.Folded2D(size, ft)
                  case other                               => other
                }
              case None => Kyo.unit
            }
          )
      )
    }

  // ── Step 4: Production Speed Tiers ─────────────────────────────────────────

  private def renderSpeedCard(
      ctrl: ConfiguratorController,
      host: ConfiguratorHost,
      lang: Language
  ): UI =
    val isCalculator = host match
      case _: ConfiguratorHost.Calculator => true
      case _                              => false

    div.cssClass("mp-card")(
      h2(ctrl.i18n.t("cfg-section-speed")).style(sectionTitle.margin(0.px)),
      ctrl.quoteStatus.combineLatest(ctrl.draft.map(_.speed)).prompt.render { (status, speed) =>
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

        div.cssClass("mp-option-grid")(
          options.map { opt =>
            val isSel    = speed == opt.speed
            val cls      = if isSel then "mp-option-card-active" else "mp-option-card"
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

            button
              .cssClass(cls)
              .disabled(!opt.available)
              .onClick(ctrl.updateSpeed(opt.speed))(
                div.style(rowBetween)(
                  span(speedLabel(opt.speed, lang)).style(Style.fontWeight(FontWeight.w700).fontSize(14.px).color(ink)),
                  pctBadge
                ),
                div.style(smallText)(ctrl.i18n.t(descKey)),
                opt.unavailableReason
                  .map(r => div.style(Style.fontSize(12.px).color(roseInk))(r))
                  .getOrElse(UI.empty)
              )
          }*
        )
      }
    )

  // ── Quantity & Speed Price Matrix Popup Modal ──────────────────────────────

  private def renderPriceMatrixModal(ctrl: ConfiguratorController): UI =
    ctrl.priceMatrixOpen
      .combineLatest(ctrl.priceMatrix)
      .combineLatest(ctrl.draft)
      .combineLatest(ctrl.quoteStatus)
      .combineLatest(ctrl.i18n.language)
      .render { case ((((isOpen, matStatus), d), qStatus), lang) =>
        if !isOpen then UI.empty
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
      }

  // ── Step 5: Print Artwork Upload (Storefront Mode) ─────────────────────────

  private def renderArtworkCard(
      ctrl: ConfiguratorController,
      cat: ProductCategory,
      sf: ConfiguratorHost.Storefront,
      lang: Language
  ): UI =
    // The note is outside the region of the uploads, which change while it is being written.
    region(ctrl)(_.components.exists(c => cat.templateFor(c.key).forall(_.printable))) {
      case false => UI.empty
      case true  =>
        div.cssClass("mp-card")(
          ctrl.draft.render(renderArtworkUploads(ctrl, cat, _, sf, lang)),
          productionNoteField(ctrl)
        )
    }

  private def renderArtworkUploads(
      ctrl: ConfiguratorController,
      cat: ProductCategory,
      d: DraftConfig,
      sf: ConfiguratorHost.Storefront,
      lang: Language
  ): UI =
    val isCs           = lang == Language.Cs
    val expectedTrim   = d.specs.dimensions.finishedBoundingBox
    val printableComps = d.components.filter(c => cat.templateFor(c.key).forall(_.printable))

    UI.fragment(
      div.style(rowBetween.flexWrap(FlexWrap.wrap))(
        div.style(stackXs)(
          h2(ctrl.i18n.t("cfg-section-artwork")).style(sectionTitle.margin(0.px)),
          p(ctrl.i18n.t("cfg-artwork-subtitle")).style(smallText.margin(0.px))
        ),
        if d.artworks.nonEmpty then
          reactiveBadge(
            ctrl.i18n.t("cfg-artwork-attached-badge", Dict("count" -> d.artworks.size.toString)),
            BadgeTone.Emerald
          )
        else badge(if isCs then "Volitelné" else "Optional", BadgeTone.Neutral)
      ),
      div.style(stackMd)(
        printableComps.map { comp =>
          val compLabel = cat.templateFor(comp.key).map(_.label(lang)).getOrElse(comp.key.value)
          val zoneId    = s"cfg-art-${d.categoryId.value}-${comp.key.value}"
          val upload    = sf.artworkUpload(comp.key)

          div.style(stackSm.padding(12.px).rounded(12.px).bg(surfaceAlt).border(1.px, Palette.border))(
            if printableComps.size > 1 then
              div.style(rowBetween)(
                span(compLabel).style(Style.fontSize(13.px).fontWeight(FontWeight.w700).color(ink)),
                badge(formatDimension(expectedTrim), BadgeTone.Neutral)
              )
            else UI.empty,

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
                div.style(stackSm)(
                  div.style(
                    Style.row
                      .align(Alignment.center)
                      .justify(Justification.spaceBetween)
                      .gap(12.px)
                      .flexWrap(FlexWrap.wrap)
                      .padding(10.px, 12.px)
                      .rounded(10.px)
                      .bg(surface)
                      .border(1.px, Palette.border)
                  )(
                    div.style(Style.row.align(Alignment.center).gap(12.px).minWidth(0.px).flexGrow(1.0))(
                      ArtworkComponents.renderThumbnail(
                        rev,
                        sf.blobLinks,
                        sizePx = 56,
                        onClick = Some(() => sf.onPreviewArtwork(art, Some(s"${cat.name(lang)} · $compLabel")))
                      ),
                      div.style(stackXs.minWidth(0.px))(
                        div.style(rowXs.flexWrap(FlexWrap.wrap))(
                          span(rev.file.fileName.value)
                            .style(Style.fontSize(13.px).fontWeight(FontWeight.w700).color(ink)),
                          artworkStatusBadge(art.status, lang)
                        ),
                        div.style(rowXs.flexWrap(FlexWrap.wrap))(
                          span(ArtworkComponents.formatFileSize(rev.file.original.size)).style(smallText),
                          badge(s"${rev.extractedSpecs.resolutionDpi} DPI", BadgeTone.Neutral),
                          badge(rev.extractedSpecs.colorSpace.toString, BadgeTone.Brand),
                          badge(
                            s"${rev.extractedSpecs.bleed.value} mm ${if isCs then "spad." else "bleed"}",
                            BadgeTone.Neutral
                          )
                        )
                      )
                    ),
                    div.style(rowXs.flexWrap(FlexWrap.wrap))(
                      Button(ctrl.i18n.t("cfg-artwork-preview")).small
                        .onClick(sf.onPreviewArtwork(art, Some(s"${cat.name(lang)} · $compLabel")))
                        .ui,
                      ArtworkComponents.downloadButton(rev, sf.blobLinks, lang),
                      ArtworkComponents.copyLinkButton(rev, sf.blobLinks, lang, onCopied = sf.onLinkCopied),
                      Button(ctrl.i18n.t("cfg-artwork-remove")).danger.small
                        .onClick(ctrl.removeDraftArtwork(comp.key).andThen(sf.onArtworkRemoved()))
                        .ui
                    )
                  ),
                  if issues.nonEmpty then
                    div.style(stackXs)(
                      issues.map { case (tone, kind, msg) =>
                        div.style(
                          Style
                            .padding(6.px, 10.px)
                            .rounded(8.px)
                            .bg(if tone == "rose" then roseSoft else amberSoft)
                            .color(if tone == "rose" then roseInk else amberInk)
                            .border(1.px, if tone == "rose" then roseBorder else amberBorder)
                            .fontSize(12.px)
                        )(s"⚠ $kind: $msg")
                      }*
                    )
                  else UI.empty,
                  ArtworkComponents.dropZone(
                    zoneId = zoneId,
                    expectedTrim = expectedTrim,
                    componentKey = comp.key,
                    lang = lang,
                    upload = upload,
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
                  compact = false,
                  showDemoQuickAttach = true
                )
          )
        }*
      )
    )

  /** Optional free-text production instructions for this line (kept in its own ref so typing never re-renders the form). */
  private def productionNoteField(ctrl: ConfiguratorController): UI =
    given AppI18n[?] = ctrl.i18n
    TextArea(FieldPort.over("mp-cfg-note", ctrl.productionNote), ctrl.i18n.t("cfg-production-note-label"))
      .placeholder(ctrl.i18n.t("cfg-production-note-placeholder"))
      .help(ctrl.i18n.t("cfg-production-note-hint"))
      .compact
      .ui

  /** "Design it online" call-to-action (or "Edit design" for an attached Visual Editor design). */
  private def designOnlineAction(
      ctrl: ConfiguratorController,
      sf: ConfiguratorHost.Storefront,
      cat: ProductCategory,
      d: DraftConfig,
      comp: DraftComponent,
      compLabel: String
  ): UI =
    sf.onDesignOnline match
      case None       => UI.empty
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
        div
          .cssClass("mp-design-online")
          .style(
            Style.row
              .align(Alignment.center)
              .justify(Justification.spaceBetween)
              .gap(12.px)
              .flexWrap(FlexWrap.wrap)
              .padding(12.px, 14.px)
              .rounded(12.px)
              .bg(brandSoft)
              .border(1.px, brandBorder)
          )(
            div.style(Style.row.align(Alignment.center).gap(10.px).minWidth(0.px).flexShrink(1.0))(
              span.style(Style.color(brand).row.align(Alignment.center))(Icons(Icons.Icon.Palette, 22)),
              div.style(stackXs.minWidth(0.px))(
                span(ctrl.i18n.t(if existing.isDefined then "cfg-design-edit-title" else "cfg-design-online-title"))
                  .style(Style.fontSize(14.px).fontWeight(FontWeight.w700).color(ink)),
                span(ctrl.i18n.t("cfg-design-online-hint")).style(smallText)
              )
            ),
            Button(ctrl.i18n.t(if existing.isDefined then "cfg-design-edit" else "cfg-design-online")).primary.small
              .icon(if existing.isDefined then Icons.Icon.Pencil else Icons.Icon.Wand)
              .onClick(open(request))
              .ui
          )

  // ── Sticky Right Sidebar: Live Quote, B2B Savings, Breakdown & CTAs ────────

  private def renderQuoteSidebar(
      ctrl: ConfiguratorController,
      status: QuoteStatus,
      d: DraftConfig,
      currency: Currency,
      lang: Language,
      host: ConfiguratorHost
  ): UI =
    div
      .cssClass("mp-card")
      .style(Style.gap(16.px))(
        div.style(rowBetween)(
          h2(ctrl.i18n.t("cfg-quote-title")).style(sectionTitle.margin(0.px)),
          currencySwitch(ctrl, currency, lang)
        ),
        status match
          case QuoteStatus.Loading =>
            quoteSkeleton(ctrl, withCtas = true)
          case QuoteStatus.Failed(err) =>
            quoteErrorBanner(ctrl, err)
          case QuoteStatus.Ready(res) =>
            div.style(Style.column.gap(14.px))(
              renderPriceBlock(ctrl, res, lang),
              renderSavingsAndBadges(ctrl, res, d, lang),
              renderCtas(ctrl, host, d, res),
              renderQuoteFootnotes(ctrl, res, lang)
            )
      )

  /** Quote panel placeholder: price block, savings line and (sidebar only) the CTA buttons' footprint. */
  private def quoteSkeleton(ctrl: ConfiguratorController, withCtas: Boolean): UI =
    div.style(Style.column.gap(14.px))(
      LoadingIndicators.priceBlock(ctrl.i18n.t("cfg-quote-calculating")),
      div
        .cssClass("mp-skel-stack")
        .aria("hidden", "true")(
          LoadingIndicators.block(100.pct, 12),
          LoadingIndicators.block(70.pct, 12),
          if withCtas then LoadingIndicators.block(100.pct, 44, "mp-skel-btn") else UI.empty,
          if withCtas then LoadingIndicators.block(100.pct, 40, "mp-skel-btn") else UI.empty
        )
    )

  private def currencySwitch(ctrl: ConfiguratorController, currency: Currency, lang: Language): UI =
    Controls.segmented[Currency](
      List(Currency.CZK, Currency.EUR).map(c => c -> (span(c.toString): UI)),
      currency,
      c => ctrl.setDisplayCurrency(c),
      ariaLabel = if lang == Language.Cs then "Měna" else "Currency"
    )

  private def quoteErrors(err: StorefrontError): List[String] = err match
    case StorefrontError.CatalogFailure(CatalogError.ConfigurationValidationFailed(errs)) =>
      errs.toList.map(_.message)
    case other => List(other.message)

  private def quoteErrorBanner(ctrl: ConfiguratorController, err: StorefrontError): UI =
    alertBanner(BadgeTone.Rose, span(ctrl.i18n.t("cfg-errors-title")), quoteErrors(err))

  private def unitNetOf(res: ProductBuilderQuoteResult): Money =
    val q = res.pricing.effectiveQuote
    Money(q.netTotal.value / BigDecimal(q.quantity.value.max(1))).rounded

  /** Headline price block: optional walk-in strikethrough, gross, net, VAT & per-piece price. */
  private def renderPriceBlock(ctrl: ConfiguratorController, res: ProductBuilderQuoteResult, lang: Language): UI =
    val q      = res.pricing.effectiveQuote
    val qCur   = q.currency
    val vatPct = q.tax.rate.value.bigDecimal.stripTrailingZeros.toPlainString
    div
      .cssClass("mp-num")
      .style(Style.column.gap(6.px).padding(16.px).rounded(14.px).bg(surfaceAlt).border(1.px, Palette.border))(
        res.pricing.walkInBaseQuote match
          case Some(walkIn) =>
            div.style(rowBetween)(
              span(ctrl.i18n.t("cfg-quote-walkin")).style(smallText),
              span(formatMoney(walkIn.grossTotal, qCur, lang)).style(smallText.strikethrough)
            )
          case None => UI.empty,
        div.style(rowBetween)(
          span(ctrl.i18n.t("cfg-quote-gross"))
            .style(Style.fontSize(13.px).fontWeight(FontWeight.w600).color(inkSecondary)),
          span(formatMoney(q.grossTotal, qCur, lang))
            .style(Style.fontSize(26.px).fontWeight(FontWeight.w800).color(ink))
        ),
        div.style(rowBetween)(
          span(ctrl.i18n.t("cfg-quote-net")).style(smallText),
          span(formatMoney(q.netTotal, qCur, lang))
            .style(Style.fontSize(13.px).fontWeight(FontWeight.w600).color(inkSecondary))
        ),
        div.style(rowBetween)(
          span(ctrl.i18n.t("cfg-quote-vat", Dict("rate" -> vatPct))).style(smallText),
          span(formatMoney(q.tax.taxAmount, qCur, lang)).style(smallText)
        ),
        div.style(rowBetween)(
          span(ctrl.i18n.t("cfg-quote-unit")).style(smallText),
          span(formatMoney(unitNetOf(res), qCur, lang))
            .style(Style.fontSize(13.px).fontWeight(FontWeight.w700).color(brand))
        )
      )

  /** B2B savings banner plus volume-multiplier / attached-artwork badges. */
  private def renderSavingsAndBadges(
      ctrl: ConfiguratorController,
      res: ProductBuilderQuoteResult,
      d: DraftConfig,
      lang: Language
  ): UI =
    val q    = res.pricing.effectiveQuote
    val qCur = q.currency
    UI.fragment(
      (res.pricing.savingsNet, res.pricing.savingsPercent) match
        case (Some(sav), Some(pct)) if sav.value > BigDecimal(0) =>
          div.style(
            Style
              .padding(10.px, 12.px)
              .rounded(10.px)
              .bg(emeraldSoft)
              .border(1.px, emeraldBorder)
              .color(emeraldInk)
              .fontSize(13.px)
              .fontWeight(FontWeight.w600)
          )(
            ctrl.i18n.t(
              "cfg-quote-savings",
              Dict(
                "amount" -> formatMoney(sav, qCur, lang),
                "pct"    -> pct.setScale(1, BigDecimal.RoundingMode.HALF_UP).toString
              )
            )
          )
        case _ => UI.empty,
      if q.volumeMultiplier != BigDecimal(1) || d.artworks.nonEmpty then
        div.style(Style.row.flexWrap(FlexWrap.wrap).gap(6.px))(
          if q.volumeMultiplier != BigDecimal(1) then
            badge(
              s"${if lang == Language.Cs then "Množstevní koef." else "Volume mult."}: ${q.volumeMultiplier}×",
              BadgeTone.Brand
            )
          else UI.empty,
          if d.artworks.nonEmpty then
            reactiveBadge(
              ctrl.i18n.t("cfg-artwork-attached-badge", Dict("count" -> d.artworks.size.toString)),
              BadgeTone.Emerald
            )
          else UI.empty
        )
      else UI.empty
    )

  /** Prepress warnings, press imposition / weight and the localized price breakdown. */
  private def renderQuoteFootnotes(ctrl: ConfiguratorController, res: ProductBuilderQuoteResult, lang: Language): UI =
    val qCur = res.pricing.effectiveQuote.currency
    UI.fragment(
      if res.configuration.warnings.nonEmpty then
        alertBanner(
          BadgeTone.Amber,
          span(ctrl.i18n.t("cfg-warnings-title")),
          res.configuration.warnings.map(_.reason(lang))
        )
      else UI.empty,
      renderImpositionDetails(ctrl, res.configuration.product, lang),
      if res.localizedBreakdown.nonEmpty then
        div.style(Style.column.gap(6.px).borderTop(1.px, Palette.border).padding(12.px, 0.px, 0.px, 0.px))(
          div.style(Style.fontSize(12.px).fontWeight(FontWeight.w700).color(inkMuted).letterSpacing(0.3.px))(
            ctrl.i18n.t("cfg-quote-breakdown")
          ),
          div
            .cssClass("mp-num")
            .style(Style.column.gap(4.px))(
              res.localizedBreakdown.map { line =>
                div.style(rowBetween.fontSize(12.px).gap(12.px))(
                  span(line.label).style(Style.color(inkSecondary)),
                  span(formatMoney(line.total, qCur, lang)).style(Style.fontWeight(FontWeight.w600).color(ink))
                )
              }*
            )
        )
      else UI.empty
    )

  /** Compact "what you're ordering" recap shown in the expanded mobile sheet. */
  private def renderConfigRecap(
      ctrl: ConfiguratorController,
      res: ProductBuilderQuoteResult,
      d: DraftConfig,
      lang: Language
  ): UI =
    val prod                                     = res.configuration.product
    def row(labelKey: String, value: String): UI =
      div.style(rowBetween.fontSize(13.px).gap(12.px).align(Alignment.start))(
        span(ctrl.i18n.t(labelKey)).style(Style.color(inkSecondary).flexShrink(0.0)),
        span(value).style(Style.fontWeight(FontWeight.w600).color(ink).textAlign(TextAlign.right))
      )
    div.style(Style.column.gap(6.px))(
      div.style(Style.fontSize(12.px).fontWeight(FontWeight.w700).color(inkMuted).letterSpacing(0.3.px))(
        ctrl.i18n.t("cfg-dock-recap")
      ),
      row("cfg-dock-recap-product", prod.categoryName(lang)),
      row("cfg-dock-recap-size", formatDimension(prod.specs.dimensions.finishedBoundingBox)),
      row("cfg-dock-recap-quantity", s"${prod.specs.quantity.value} ${if lang == Language.Cs then "ks" else "pcs"}"),
      row("cfg-dock-recap-speed", speedLabel(d.speed, lang)),
      UI.fragment(
        prod.components.toList.map { c =>
          val print = c.print.map(p => s" · ${p.ink.notation}").getOrElse("")
          val fins  = if c.finishes.isEmpty then "" else " · " + c.finishes.map(_.finish.name(lang)).mkString(", ")
          div.style(rowBetween.fontSize(13.px).gap(12.px).align(Alignment.start))(
            span(if prod.components.size > 1 then c.key.value else ctrl.i18n.t("cfg-dock-recap-material"))
              .style(Style.color(inkSecondary).flexShrink(0.0)),
            span(s"${c.material.name(lang)}$print$fins")
              .style(Style.fontWeight(FontWeight.w600).color(ink).textAlign(TextAlign.right))
          )
        }*
      )
    )

  /** Banner shown while a cart line is re-opened: what saving will do, and a way out. */
  private def lineModeBanner(ctrl: ConfiguratorController): UI =
    ctrl.lineMode.render {
      case None       => UI.empty
      case Some(mode) =>
        val (icon, title, desc) = mode match
          case _: CartLineMode.Edit => (Icons.Icon.Pencil, "cfg-line-edit-title", "cfg-line-edit-desc")
          case _: CartLineMode.Copy => (Icons.Icon.Copy, "cfg-line-copy-title", "cfg-line-copy-desc")
        div
          .cssClass("mp-cfg-line-banner")
          .role("status")(
            span.cssClass("mp-cfg-line-banner-icon")(Icons(icon, 18)),
            div.style(Style.column.gap(2.px).flexGrow(1.0))(
              div.style(Style.fontWeight(FontWeight.w700).fontSize(14.px))(ctrl.i18n.t(title)),
              div.style(Style.fontSize(13.px).lineHeight(1.4))(ctrl.i18n.t(desc))
            ),
            Button(ctrl.i18n.t("cfg-line-cancel")).ghost.small.onClick(ctrl.leaveLineMode).ui
          )
    }

  /** Add-to-cart button with idle → adding → added ✓ feedback ("Save changes" while editing a cart line). */
  private def addToCartButton(
      ctrl: ConfiguratorController,
      inDock: Boolean,
      action: => Boolean < Async
  ): UI =
    val look = ctrl.lineMode
      .combineLatest(ctrl.cartFeedback)
      .prompt
      .render { (mode, feedback) =>
        val editing           = mode.exists(_.isInstanceOf[CartLineMode.Edit])
        val (tone, icon, key) = (feedback, editing) match
          case (CartFeedback.Idle, false) =>
            (ButtonTone.Primary, Icons.Icon.Cart, if inDock then "cfg-dock-add" else "cfg-btn-add-cart")
          case (CartFeedback.Idle, true) =>
            (ButtonTone.Primary, Icons.Icon.Check, if inDock then "cfg-dock-save-line" else "cfg-btn-save-line")
          case (CartFeedback.Adding, false) => (ButtonTone.Primary, Icons.Icon.Cart, "cfg-btn-adding")
          case (CartFeedback.Adding, true)  => (ButtonTone.Primary, Icons.Icon.Check, "cfg-btn-saving-line")
          case (CartFeedback.Added, false)  => (ButtonTone.Success, Icons.Icon.Check, "cfg-btn-added")
          case (CartFeedback.Added, true)   => (ButtonTone.Success, Icons.Icon.Check, "cfg-btn-saved-line")
        cta(Button(ctrl.i18n.t(key)).tone(tone).icon(icon), inDock)
          .busy(feedback == CartFeedback.Adding)
          .onClick(ctrl.runAddToCart(action))
          .ui
      }
    div.style(Style.flexShrink(0.0)).aria("live", "polite")(look)

  /** The main action, full width in the summary or at the end of the dock's bar. */
  private def cta(button: Button, inDock: Boolean): Button =
    if inDock then button.large.layout("mp-dock-cta") else button.large.fullWidth

  /** "Quick Order" for a new product; hidden while a cart line is re-opened (it belongs in the cart). */
  private def quickOrderButton(ctrl: ConfiguratorController, size: ButtonSize, action: => Unit < Async): UI =
    ctrl.lineMode.render {
      case Some(_) => UI.empty
      case None    =>
        Button(ctrl.i18n.t("cfg-btn-quick-order"))
          .size(size)
          .fullWidth
          .icon(Icons.Icon.Zap)
          .onClick(ctrl.collapseDock.andThen(action))
          .ui
    }

  /** Host-specific call-to-action buttons (desktop sidebar & expanded mobile sheet). */
  private def renderCtas(
      ctrl: ConfiguratorController,
      host: ConfiguratorHost,
      d: DraftConfig,
      res: ProductBuilderQuoteResult
  ): UI =
    host match
      case sf: ConfiguratorHost.Storefront =>
        div.style(Style.column.gap(8.px))(
          addToCartButton(ctrl, inDock = false, sf.onAddToCart(d, res)),
          quickOrderButton(ctrl, ButtonSize.Lg, sf.onQuickOrder(d, res))
        )
      case ConfiguratorHost.Calculator(_, onRequestEmailOrder) =>
        emailButton(ctrl, inDock = false, onRequestEmailOrder(d, res))

  private def emailButton(ctrl: ConfiguratorController, inDock: Boolean, action: => Unit < Async): UI =
    cta(Button(ctrl.i18n.t(if inDock then "cfg-dock-email" else "cfg-btn-email-order")).primary, inDock)
      .icon(Icons.Icon.Mail)
      .onClick(action)
      .ui

  // ── Mobile / Tablet Price Dock ───────────────────────────────────────────
  //
  // Below 960px the sidebar is hidden and this dock sticks to the bottom of the viewport:
  // a compact bar (live gross price + per-piece + primary CTA) that expands into a sheet with the
  // full summary, configuration recap, breakdown & secondary actions. Adding to cart collapses
  // the sheet, flips the button to "Added ✓" and the cart rises from the same bottom edge.

  private def renderDock(ctrl: ConfiguratorController, host: ConfiguratorHost): UI =
    val dockSignal =
      ctrl.quoteStatus
        .combineLatest(ctrl.draft)
        .combineLatest(ctrl.displayCurrency)
        .combineLatest(ctrl.i18n.language)
        .combineLatest(ctrl.dockExpanded)

    dockSignal.render { case ((((status, d), cur), lang), expanded) =>
      val readyOpt = status match
        case QuoteStatus.Ready(res) => Some(res)
        case _                      => None

      UI.fragment(
        if expanded then div.cssClass("mp-dock-backdrop").aria("hidden", "true").onClick(ctrl.collapseDock)
        else UI.empty,
        div
          .cssClass(if expanded then "mp-dock mp-dock-open" else "mp-dock")
          .role("region")
          .aria("label", if lang == Language.Cs then "Cena" else "Price")(
            if expanded then renderDockSheet(ctrl, status, d, cur, lang, host) else UI.empty,
            div.cssClass("mp-dock-bar")(
              button
                .cssClass("mp-dock-toggle")
                .aria("expanded", expanded.toString)
                .aria("label", if lang == Language.Cs then "Zobrazit detail ceny" else "Show price details")
                .onClick(ctrl.toggleDock)(
                  renderDockPrice(ctrl, status, lang),
                  span.cssClass("mp-dock-chevron")(
                    Icons(if expanded then Icons.Icon.ChevronDown else Icons.Icon.ChevronUp, 18)
                  )
                ),
              readyOpt match
                case Some(res) =>
                  host match
                    case sf: ConfiguratorHost.Storefront =>
                      addToCartButton(ctrl, inDock = true, sf.onAddToCart(d, res))
                    case ConfiguratorHost.Calculator(_, onRequestEmailOrder) =>
                      emailButton(ctrl, inDock = true, onRequestEmailOrder(d, res))
                case None =>
                  cta(Button(ctrl.i18n.t("cfg-dock-add")).primary, inDock = true)
                    .icon(Icons.Icon.Cart)
                    .disabled(true)
                    .ui
            )
          )
      )
    }

  /** Collapsed-bar price: gross total headline + per-piece / quantity subline (or loading / error state). */
  private def renderDockPrice(ctrl: ConfiguratorController, status: QuoteStatus, lang: Language): UI =
    div
      .cssClass("mp-num")
      .style(Style.column.gap(1.px).minWidth(0.px).flexGrow(1.0).align(Alignment.start))(
        status match
          case QuoteStatus.Loading =>
            UI.fragment(
              span(ctrl.i18n.t("cfg-quote-gross")).cssClass("mp-dock-label"),
              LoadingIndicators.inlinePrice(ctrl.i18n.t("cfg-quote-calculating"), width = 110, height = 20),
              span.cssClass("mp-skel mp-dock-sub").aria("hidden", "true").style(Style.width(90.px).height(10.px))
            )
          case QuoteStatus.Failed(err) =>
            UI.fragment(
              span(ctrl.i18n.t("cfg-errors-title")).cssClass("mp-dock-label").style(Style.color(rose)),
              span(ctrl.i18n.t("cfg-dock-fix", Dict("count" -> quoteErrors(err).size.toString)))
                .cssClass("mp-dock-price")
                .style(Style.color(roseInk).fontSize(15.px))
            )
          case QuoteStatus.Ready(res) =>
            val q          = res.pricing.effectiveQuote
            val qCur       = q.currency
            val hasSavings = res.pricing.savingsNet.exists(_.value > BigDecimal(0))
            UI.fragment(
              span(ctrl.i18n.t("cfg-quote-gross")).cssClass("mp-dock-label"),
              div.style(Style.row.align(Alignment.center).gap(8.px).minWidth(0.px))(
                span(formatMoney(q.grossTotal, qCur, lang)).cssClass("mp-dock-price"),
                res.pricing.walkInBaseQuote match
                  case Some(walkIn) if hasSavings =>
                    span(formatMoney(walkIn.grossTotal, qCur, lang))
                      .cssClass("mp-hide-sm")
                      .style(smallText.strikethrough)
                  case _ => UI.empty
              ),
              span(
                ctrl.i18n.t(
                  "cfg-dock-unit",
                  Dict("unit" -> formatMoney(unitNetOf(res), qCur, lang), "qty" -> q.quantity.value.toString)
                )
              ).cssClass("mp-dock-sub")
            )
      )

  private def renderDockSheet(
      ctrl: ConfiguratorController,
      status: QuoteStatus,
      d: DraftConfig,
      cur: Currency,
      lang: Language,
      host: ConfiguratorHost
  ): UI =
    div.cssClass("mp-dock-sheet")(
      div.cssClass("mp-dock-grabber"),
      div.style(rowBetween.gap(10.px))(
        h2(ctrl.i18n.t("cfg-quote-title")).style(sectionTitle.margin(0.px).fontSize(16.px)),
        div.style(Style.row.align(Alignment.center).gap(6.px))(
          currencySwitch(ctrl, cur, lang),
          IconButton(Icons.Icon.Close, ctrl.i18n.locale.map(KitLabels.of(_).close)).small.onClick(ctrl.collapseDock).ui
        )
      ),
      status match
        case QuoteStatus.Loading =>
          quoteSkeleton(ctrl, withCtas = false)
        case QuoteStatus.Failed(err) =>
          quoteErrorBanner(ctrl, err)
        case QuoteStatus.Ready(res) =>
          UI.fragment(
            renderPriceBlock(ctrl, res, lang),
            renderSavingsAndBadges(ctrl, res, d, lang),
            renderConfigRecap(ctrl, res, d, lang),
            renderQuoteFootnotes(ctrl, res, lang),
            host match
              case sf: ConfiguratorHost.Storefront =>
                quickOrderButton(ctrl, ButtonSize.Md, sf.onQuickOrder(d, res))
              case _: ConfiguratorHost.Calculator => UI.empty
          )
    )

  private def renderImpositionDetails(
      ctrl: ConfiguratorController,
      prod: ConfiguredProduct,
      lang: Language
  ): UI =
    div.style(Style.column.gap(6.px).borderTop(1.px, Palette.border).padding(12.px, 0.px, 0.px, 0.px))(
      div.style(Style.fontSize(12.px).fontWeight(FontWeight.w700).color(inkMuted).letterSpacing(0.3.px))(
        ctrl.i18n.t("cfg-quote-imposition")
      ),
      prod.weight match
        case Some(w) =>
          div.style(rowBetween.fontSize(12.px))(
            span(ctrl.i18n.t("cfg-quote-weight")).style(Style.color(inkSecondary)),
            span(formatWeight(w.totalWeight.value)).style(Style.fontWeight(FontWeight.w600).color(ink))
          )
        case None => UI.empty,
      UI.fragment(
        prod.components.toList.map { c =>
          val summary = c.geometry.imposition match
            case ImpositionResult.SheetImposition(_, sheetSz, pcs, sheets, _, _) =>
              s"$sheets × ${formatDimension(sheetSz)} ($pcs/sh)"
            case ImpositionResult.RollImposition(_, rollW, _, linM, sqM) =>
              s"${linM.setScale(2, BigDecimal.RoundingMode.HALF_UP)} m (${sqM.value.setScale(2, BigDecimal.RoundingMode.HALF_UP)} m², ${rollW.value.intValue}mm)"
            case ImpositionResult.DiscreteUnit(units) =>
              s"$units pcs"
          div.style(rowBetween.fontSize(12.px))(
            span(c.key.value).style(Style.color(inkSecondary)),
            span(summary).style(Style.fontWeight(FontWeight.w600).color(ink))
          )
        }*
      )
    )
