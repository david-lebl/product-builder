package mpbuilder.ui.configurator

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.ports.BlobLinks
import mpbuilder.ui.shared.files.UploadZone
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.form.{FieldIssue, FieldPort, NumberBinding, Rule, to}
import mpbuilder.ui.shared.components.{ArtworkComponents, CommonComponents, PriceMatrixView}
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.shared.form.DomainRules
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

enum ConfiguratorHost:
  case Storefront(
      /** Adds the configured product to the cart; returns whether it succeeded (drives the "Added ✓" feedback). */
      onAddToCart: (DraftConfig, ProductBuilderQuoteResult) => IO[Boolean],
      onQuickOrder: (DraftConfig, ProductBuilderQuoteResult) => IO[Unit],
      /** The drop zone of a component's draft artwork (uploads run in the host's background). */
      artworkUpload: ComponentKey => UploadZone,
      /** Download links of uploaded artwork files. */
      blobLinks: BlobLinks,
      onPreviewArtwork: (ArtworkSubmissionView, Option[String]) => IO[Unit] = (_, _) => IO.unit,
      onLinkCopied: String => IO[Unit] = _ => IO.unit,
      onArtworkRemoved: () => IO[Unit] = () => IO.unit,
      /** Opens the Visual Editor (only hosts that bundle it provide this). */
      onDesignOnline: Option[DesignOnlineRequest => IO[Unit]] = None
  )
  case Calculator(
      orderEmail: Option[String],
      onRequestEmailOrder: (DraftConfig, ProductBuilderQuoteResult) => IO[Unit]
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
  ): UI =
    val quoteCombined =
      ctrl.quoteStatus
        .combineLatest(ctrl.draft)
        .combineLatest(ctrl.displayCurrency)
        .combineLatest(ctrl.i18n.language)

    div(
      flexDirection.column,
      gap   := "20px",
      width := "100%",
      if showHeader then
        div(
          flexDirection.column,
          gap := "4px",
          h1(fontSize := "26px", fontWeight := ("800"), margin := "0", color := ink, ctrl.i18n.t("cfg-title")),
          p(cls       := "mp-muted", margin := "0", ctrl.i18n.t("cfg-subtitle"))
        )
      else UI.empty,
      lineModeBanner(ctrl),
      div(
        cls := "mp-split-layout", // Left: 5-step configuration & artwork form
        div(
          cls := "mp-split-main",
          ctrl.catalogRef.combineLatest(ctrl.i18n.language).render { (catalog, lang) =>
            region(ctrl)(ctrl.currentCategory(_, catalog).isDefined) {
              case false =>
                alertBanner(
                  BadgeTone.Rose,
                  span(if lang == Language.Cs then "Produkt není dostupný" else "Product Unavailable"),
                  List(if lang == Language.Cs then "Žádná aktivní kategorie produktu není momentálně k dispozici."
                  else "No active product category is currently available.")
                )
              case true =>
                div(
                  flexDirection.column,
                  gap := "20px",
                  renderProductAndPresetCard(ctrl, catalog, lang),
                  // Loading another draft renders the fields again, which drops the texts they did not accept.
                  ctrl.draft.mapDistinct(ctrl.currentCategory(_, catalog)).combineLatest(ctrl.draftLoads).render {
                    case (None, _)      => UI.empty
                    case (Some(cat), _) =>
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
                )
            }
          }
        ), // Right: Sticky Live Price Summary (replaced by the price dock at <= 960px)
        div(
          cls := "mp-split-aside mp-dock-aside",
          quoteCombined.render { case (((status, d), cur), lang) =>
            renderQuoteSidebar(ctrl, status, d, cur, lang, host)
          }
        )
      ),                      // Mobile / tablet: sticky bottom price dock (hidden on desktop)
      renderDock(ctrl, host), // On-demand Quantity & Speed Price Matrix popup modal
      renderPriceMatrixModal(ctrl)
    )

  /** A part of the page that renders again only when its `slice` of the draft changes. Every accepted keystroke changes
    * the draft, so a region with a field inside must not depend on what that field edits.
    */
  private def region[A](ctrl: ConfiguratorController)(slice: DraftConfig => A)(build: A => UI): UI =
    ctrl.draft.mapDistinct(slice).render(build)

  /** A choice button that is highlighted while `isActive` holds for the draft. */
  private def pill(ctrl: ConfiguratorController, isActive: DraftConfig => Boolean, look: UI = UI.empty)(
      text: UI
  )(onSelect: => IO[Unit]): HtmlElement =
    button(
      cls <-- ctrl.draft.mapDistinct(d => if isActive(d) then "mp-pill-active" else "mp-pill"),
      look,
      onClick.run(onSelect),
      text
    )

  private val sizePillLook: UI     = UI.fragment(padding := "5px 10px", fontSize := "12px")
  private val quantityPillLook: UI = padding := "6px 12px"

  /** A row of small pills over one value of the draft. */
  private def pills[A](ctrl: ConfiguratorController)(current: DraftConfig => A, options: List[(A, String)])(
      onSelect: A => IO[Unit]
  ): UI =
    div(
      flexDirection.row,
      flexWrap := "wrap",
      gap      := "6px",
      options.map { (value, text) =>
        pill(ctrl, d => current(d) == value, UI.fragment(padding := "4px 10px", fontSize := "12px"))(text)(
          onSelect(value)
        )
      }
    )

  /** Marks a value that is none of the standard ones. */
  private def customPill(ctrl: ConfiguratorController, isCustom: DraftConfig => Boolean, look: UI): UI =
    child.maybe <-- ctrl.draft
      .mapDistinct(isCustom)
      .map(Option.when(_)(span(cls := "mp-pill-active", look, cursor := "default", ctrl.i18n.t("cfg-custom-option"))))

  // ── Step 1: Product Category & Quick-Start Presets ─────────────────────────

  private def renderProductAndPresetCard(
      ctrl: ConfiguratorController,
      catalog: ProductCatalog,
      lang: Language
  ): UI =
    given AppI18n[?] = ctrl.i18n

    val orderedCategories: List[ProductCategory] =
      val showcases = catalog.showcases
      catalog.categories.values.toList
        .filter(_.enabled)
        .sortBy { c =>
          showcases.get(c.id).map(_.sortOrder).getOrElse(999)
        }

    def forCategory(build: ProductCategory => UI): UI =
      region(ctrl)(ctrl.currentCategory(_, catalog))(_.fold(UI.empty)(build))

    div(
      cls := "mp-card",
      div(
        cls := "mp-row-between",
        h2(cls := "mp-section-title", margin := "0", ctrl.i18n.t("cfg-section-product")),
        forCategory { cat =>
          catalog.showcases
            .get(cat.id)
            .map(sc => badge(catalogGroupLabel(sc.group, lang), BadgeTone.Brand))
            .getOrElse(UI.empty)
        }
      ),
      SelectField(
        FieldPort.of("mp-cfg-category", ctrl.draft.mapDistinct(_.categoryId))(ctrl.selectCategory),
        ctrl.i18n.t("cfg-category-label")
      )(orderedCategories.map(_.id), id => catalog.categories.get(id).fold(id.value)(_.name(lang)))(_.compact),
      forCategory(_.description.fold(UI.empty)(desc => p(cls := "mp-muted", margin := "0", desc(lang)))),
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
      div(
        flexDirection.column,
        gap := "8px",
        label(cls := "mp-label", ctrl.i18n.t("cfg-presets-label")),
        div(
          cls := "mp-option-grid",
          availablePresets.map { preset =>
            button(
              cls <-- ctrl.draft.mapDistinct(d =>
                if d.activePresetId.contains(preset.id) then "mp-option-card-active" else "mp-option-card"
              ),
              onClick.run(ctrl.applyPreset(cat.id, preset.id)),
              div(fontWeight := ("700"), fontSize := "14px", color := ink, preset.name(lang)),
              preset.description
                .map(desc => div(cls := "mp-small", desc(lang)))
                .getOrElse(UI.empty),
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

  // ── Step 2: Material, Printing Method, Ink & Compatible Finishes ───────────

  private def renderComponentsCard(
      ctrl: ConfiguratorController,
      catalog: ProductCatalog,
      cat: ProductCategory,
      lang: Language
  ): UI =
    div(
      cls := "mp-card",
      h2(cls := "mp-section-title", margin := "0", ctrl.i18n.t("cfg-section-components")),
      if cat.isMultiComponent then
        div(
          flexDirection.row,
          flexWrap := "wrap",
          gap      := "8px",
          cat.components.toList.map(tpl =>
            pill(ctrl, _.activeComponentKey == tpl.key)(tpl.label(lang))(ctrl.selectComponentTab(tpl.key))
          )
        )
      else UI.empty,
      region(ctrl)(d => d.component(d.activeComponentKey).orElse(d.components.headOption).map(_.key))(
        _.fold(UI.empty)(renderComponentEditor(ctrl, catalog, cat, _, lang))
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

    div(
      flexDirection.column,
      gap := "18px",
      // Material selector: searchable rich combo box + one-click weight variants
      forComponent(renderMaterialPicker(ctrl, allowedMaterials, _, lang)),
      // Printing method & Ink configuration
      if !isPrintable then
        div(
          padding         := "10px 12px",
          borderRadius    := "10px",
          backgroundColor := surfaceAlt,
          color           := inkSecondary,
          fontSize        := "13px",
          ctrl.i18n.t("cfg-non-printable")
        )
      else
        div(
          flexDirection.column,
          gap := "16px",
          div(
            flexDirection.column,
            gap := "8px",
            label(cls := "mp-label", ctrl.i18n.t("cfg-component-print-method")),
            div(
              flexDirection.row,
              flexWrap := "wrap",
              gap      := "8px",
              allowedMethods.map(pm =>
                pill(ctrl, _.component(key).exists(_.printingMethodId.contains(pm.id)))(pm.name(lang))(
                  ctrl.updatePrintingMethod(key, pm.id)
                )
              )
            )
          ),
          div(
            flexDirection.column,
            gap := "8px",
            label(cls := "mp-label", ctrl.i18n.t("cfg-component-ink")),
            region(ctrl)(_.component(key).flatMap(_.printingMethodId))(id =>
              renderInkSelector(ctrl, key, id.flatMap(catalog.printingMethods.get).filter(_.enabled), lang)
            )
          )
        )
      ,
      // Compatible Finishes grouped by FinishCategory
      div(
        flexDirection.column,
        gap := "10px",
        label(cls := "mp-label", ctrl.i18n.t("cfg-component-finishes")),
        ctrl.compatibleFinishesMap
          .combineLatest(ctrl.finishLimitsMap)
          .mapDistinct((finishes, limits) => (finishes.getOrElse(key, Nil), limits.getOrElse(key, Map.empty)))
          .render { (compatible, limits) =>
            if compatible.isEmpty then div(cls := "mp-muted", ctrl.i18n.t("cfg-no-finishes"))
            else
              val grouped = compatible.groupBy(_.finishType.category).toList.sortBy(_._1.ordinal)
              div(
                flexDirection.column,
                gap := "14px",
                grouped.map { case (fCat, finishes) =>
                  div(
                    flexDirection.column,
                    gap := "8px",
                    div(
                      fontSize      := "12px",
                      fontWeight    := ("700"),
                      color         := inkMuted,
                      letterSpacing := "0.4px",
                      finishCategoryLabel(fCat, lang).toUpperCase
                    ),
                    div(
                      cls := "mp-option-grid",
                      finishes.sortBy(_.name(lang)).map { fin =>
                        renderFinishCard(ctrl, key, fin, limits.get(fin.finishType), lang)
                      }
                    )
                  )
                }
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
      leading = Some(span(cls := s"mp-combo-swatch mp-swatch-${mat.surfaceCoating.toString.toLowerCase}")),
      meta = Some(span(facets.mkString(" · "))),
      trailing = Some(span(cls := "mp-combo-weight", formatMaterialWeight(mat.weight)))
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

    div(
      flexDirection.column,
      gap := "8px",
      label(cls := "mp-label", i18n.t("cfg-component-material")),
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
            (shown, total) => i18n.t("cfg-material-count", Map("shown" -> shown.toString, "total" -> total.toString))
        ),
        highlightTerms = MaterialSearch.highlightTerms,
        ariaLabel = if lang == Language.Cs then "Materiál" else "Material",
        idKey = s"material-${comp.key.value}"
      ),
      if variants.size > 1 then
        div(
          cls := "mp-weight-variants",
          span(fontSize := "12px", fontWeight := ("700"), color := inkMuted, i18n.t("cfg-material-weight-variants")),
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
      else UI.empty
    )

  private def renderInkSelector(
      ctrl: ConfiguratorController,
      compKey: ComponentKey,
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

    div(
      flexDirection.row,
      flexWrap := "wrap",
      gap      := "8px",
      candidates.map((lbl, ink) =>
        pill(ctrl, _.component(compKey).exists(_.inkConfiguration.contains(ink)))(lbl)(ctrl.updateInk(compKey, ink))
      )
    )

  private def renderFinishCard(
      ctrl: ConfiguratorController,
      compKey: ComponentKey,
      finish: Finish,
      limitOpt: Option[BigDecimal],
      lang: Language
  ): UI =
    region(ctrl)(_.finish(compKey, finish.id).isDefined) { isSelected =>
      div(
        cls := (if isSelected then "mp-option-card-active" else "mp-option-card"),
        div(
          cls    := "mp-row-between",
          cursor := "pointer",
          onClick.run(ctrl.toggleFinish(compKey, finish)),
          div(
            flexDirection.column,
            gap := "2px",
            div(fontWeight := ("700"), fontSize := "13px", color := ink, finish.name(lang)),
            finish.description.map(desc => div(cls := "mp-small", desc(lang))).getOrElse(UI.empty)
          ),
          span(
            flexDirection.row,
            alignItems      := "center",
            justifyContent  := "center",
            width           := "24px",
            height          := "24px",
            flexShrink      := "0",
            borderRadius    := "999px",
            backgroundColor := (if isSelected then brand else surfaceAlt),
            color           := (if isSelected then "#FFFFFF" else inkMuted),
            border          := s"1px solid ${(if isSelected then brand else Palette.borderDefault)}",
            transition      := "all 140ms ease-out",
            Icons(if isSelected then Icons.Icon.Check else Icons.Icon.Plus, 14, 2.4)
          )
        ),
        if !isSelected then UI.empty
        else
          div(
            flexDirection.column,
            gap       := "8px",
            margin    := "8px 0 0 0",
            padding   := "8px 0 0 0",
            borderTop := s"1px solid ${Palette.borderDefault}",
            // Side selector if Selectable
            finish.sidePolicy match {
              case FinishSidePolicy.Selectable(allowed, _) =>
                titled(ctrl, "cfg-finish-side")(
                  pills(ctrl)(
                    _.finish(compKey, finish.id).flatMap(_.requestedSide),
                    allowed.toList.sortBy(_.ordinal).map(side => Some(side) -> finishSideLabel(side, lang))
                  )(_.traverse_(ctrl.updateFinishSide(compKey, finish.id, _)))
                )
              case _ => UI.empty
            },
            // Parameter editor based on FinishParamSchema
            renderFinishParamEditor(ctrl, compKey, finish, limitOpt, lang)
          )
      )
    }

  /** A small title above a choice. */
  private def titled(ctrl: ConfiguratorController, key: String)(content: UI): UI =
    div(
      flexDirection.column,
      gap := "4px",
      div(cls := "mp-small", fontWeight := ("600"), ctrl.i18n.t(key)),
      content
    )

  private def renderFinishParamEditor(
      ctrl: ConfiguratorController,
      compKey: ComponentKey,
      finish: Finish,
      limitOpt: Option[BigDecimal],
      lang: Language
  ): UI =
    given AppI18n[?] = ctrl.i18n

    def paramsOf(d: DraftConfig): Option[FinishParams] = d.finish(compKey, finish.id).flatMap(_.params)
    def update(params: FinishParams): IO[Unit]         = ctrl.updateFinishParams(compKey, finish.id, params)

    /** The finish has at most one number, so the finish names its field. */
    def number[A: Numeric](labelKey: String, rule: Rule[String, A], min: A, max: A)(
        read: Option[FinishParams] => A
    )(onChange: A => IO[Unit])(options: KitMod[NumberField.Options]*): UI =
      def limit(a: A) = BigDecimal(a.toString)
      NumberField(
        NumberBinding(
          s"mp-cfg-${compKey.value}-${finish.id.value}",
          ctrl.draft.mapDistinct(d => read(paramsOf(d))),
          rule
        )(onChange),
        ctrl.i18n.t(labelKey)
      )((Seq[KitMod[NumberField.Options]](_.small, _.arrowStep(1, limit(min), limit(max))) ++ options)*)

    def whole(labelKey: String, min: Int, max: Int)(read: Option[FinishParams] => Int)(onChange: Int => IO[Unit])(
        options: KitMod[NumberField.Options]*
    ): UI =
      number(labelKey, Rule.int(Some(min), Some(max)), min, max)(read)(onChange)(
        (Seq[KitMod[NumberField.Options]](_.whole) ++ options)*
      )

    finish.paramSchema match
      case FinishParamSchema.NoParams => UI.empty

      case FinishParamSchema.RoundCornersSchema(allowedCounts, minR, maxR) =>
        val counts                                            = allowedCounts.toList.sorted
        def corners(params: Option[FinishParams]): (Int, Int) = params match
          case Some(FinishParams.RoundCorners(c, r)) => (c, r)
          case _                                     => (counts.lastOption.getOrElse(4), minR)
        def change(f: (Int, Int) => (Int, Int)): IO[Unit] =
          ctrl.draft.get.flatMap { d =>
            val (count, radius) = f.tupled(corners(paramsOf(d)))
            update(FinishParams.RoundCorners(count, radius))
          }
        div(
          flexDirection.column,
          gap := "8px",
          titled(ctrl, "cfg-param-corners")(
            pills(ctrl)(d => corners(paramsOf(d))._1, counts.map(c => c -> c.toString))(c => change((_, r) => (c, r)))
          ),
          whole("cfg-param-radius", minR, maxR)(corners(_)._2)(r => change((c, _) => (c, r)))(_.suffix := "mm")
        )

      case FinishParamSchema.FoilColorSchema(allowedColors) =>
        titled(ctrl, "cfg-param-foil-color")(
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
        titled(ctrl, "cfg-param-spacing")(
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
        whole("cfg-param-pitch", minP, limitOpt.map(_.toInt.min(maxP)).getOrElse(maxP)) {
          case Some(FinishParams.Perforation(p)) => p
          case _                                 => math.max(minP, 50)
        }(p => update(FinishParams.Perforation(p)))(_.suffix := "mm")

      case FinishParamSchema.LinearLengthSchema(minM, maxM) =>
        val effMax = limitOpt.map(_.min(maxM)).getOrElse(maxM)
        number("cfg-param-length", Rule.decimal(Some(minM), Some(effMax)), minM, effMax) {
          case Some(FinishParams.LinearLength(m)) => m
          case _                                  => minM.max(BigDecimal(1))
        }(m => update(FinishParams.LinearLength(m)))(_.suffix := "m")

      case FinishParamSchema.CreaseCountSchema(minC, maxC) =>
        val effMax = limitOpt.map(_.toInt.min(maxC)).getOrElse(maxC)
        whole("cfg-param-creases", minC, effMax) {
          case Some(FinishParams.Scoring(c)) => c
          case _                             => minC
        }(c => update(FinishParams.Scoring(c)))(
          _.help <-- ctrl.i18n.t("cfg-param-max-hint", Map("max" -> effMax.toString))
        )
    end match
  end renderFinishParamEditor

  // ── Step 3: Dimensions, Quantity, Versions, Orientation, Binding & Delivery ─

  private def renderSpecsCard(ctrl: ConfiguratorController, cat: ProductCategory, lang: Language): UI =
    given AppI18n[?] = ctrl.i18n

    val maxQuantity = 1000000
    val maxVersions = 50
    val quantity    =
      NumberBinding("mp-cfg-quantity", ctrl.draft.map(_.specs.quantity.value), Rule.int(Some(1), Some(maxQuantity)))(
        q => ctrl.updateSpecs(_.copy(quantity = Quantity.unsafe(q)))
      )
    val versions =
      NumberBinding(
        "mp-cfg-versions",
        ctrl.draft.map(_.specs.versionCount.value),
        Rule.int(Some(1), Some(maxVersions))
      )(v => ctrl.updateSpecs(_.copy(versionCount = VersionCount.unsafe(v))))

    div(
      cls := "mp-card",
      h2(cls := "mp-section-title", margin := "0", ctrl.i18n.t("cfg-section-specs")),
      // Dimensions editor (archetype-aware)
      renderDimensionsEditor(ctrl, lang),
      // Quantity pills + custom input + Artwork Versions
      div(
        flexDirection.column,
        gap := "8px",
        div(
          cls      := "mp-row-between",
          flexWrap := "wrap",
          label(cls := "mp-label", ctrl.i18n.t("cfg-quantity-label")),
          Button(ctrl.i18n.t("matrix-open-btn"))(
            _.ghost,
            _.small,
            _.icon := Icons.Icon.Percent,
            cls := "mp-matrix-trigger",
            onClick.run(ctrl.openPriceMatrix)
          )
        ),
        div(
          flexDirection.row,
          flexWrap := "wrap",
          gap      := "6px",
          standardQuantities.map(q =>
            pill(ctrl, _.specs.quantity.value == q, quantityPillLook)(q.toString)(
              quantity.reset *> ctrl.updateSpecs(_.copy(quantity = Quantity.unsafe(q)))
            )
          ),
          customPill(ctrl, d => !standardQuantities.contains(d.specs.quantity.value), quantityPillLook)
        ),
        FormLayout.row(
          NumberField(quantity, ctrl.i18n.t("cfg-quantity-label"))(
            _.whole,
            _.compact,
            _.arrowStep(1, min = 1, max = maxQuantity)
          ),
          NumberField(versions, ctrl.i18n.t("cfg-versions-label"))(
            _.whole,
            _.compact,
            _.step(1, min = 1, max = maxVersions),
            _.help <-- ctrl.i18n.t("cfg-versions-hint")
          )
        )
      ),
      // Orientation (when required or present)
      region(ctrl)(d => cat.specRequirements.requiresOrientation || d.specs.orientation.isDefined) {
        case false => UI.empty
        case true  =>
          div(
            flexDirection.column,
            gap := "6px",
            label(cls := "mp-label", ctrl.i18n.t("cfg-orientation-label")),
            div(
              flexDirection.row,
              gap := "8px",
              List(
                Orientation.Portrait  -> "cfg-orientation-portrait",
                Orientation.Landscape -> "cfg-orientation-landscape"
              ).map((orientation, key) =>
                pill(ctrl, _.specs.orientation.getOrElse(Orientation.Portrait) == orientation)(ctrl.i18n.t(key))(
                  ctrl.updateSpecs(_.copy(orientation = Some(orientation)))
                )
              )
            )
          )
      },
      // Binding (when required or present)
      region(ctrl)(d => cat.specRequirements.requiresBinding || d.specs.binding.isDefined) {
        case false => UI.empty
        case true  => renderBindingEditor(ctrl, lang)
      },
      // Delivery Format
      div(
        flexDirection.column,
        gap := "6px",
        label(cls := "mp-label", ctrl.i18n.t("cfg-delivery-format")),
        div(
          flexDirection.row,
          flexWrap := "wrap",
          gap      := "6px",
          List(
            DeliveryFormat.CutSingles,
            DeliveryFormat.KissCutSheets,
            DeliveryFormat.RollLabels(76, 1),
            DeliveryFormat.PackedUnits
          ).map(df =>
            pill(ctrl, _.specs.deliveryFormat == df)(deliveryFormatLabel(df, lang))(
              ctrl.updateSpecs(_.copy(deliveryFormat = df))
            )
          )
        )
      )
    )
  end renderSpecsCard

  private def renderBindingEditor(ctrl: ConfiguratorController, lang: Language): UI =
    given AppI18n[?] = ctrl.i18n

    def binding(specs: ProductSpecs): BindingSpec = specs.binding.getOrElse(BindingSpec(BindingMethod.SaddleStitch, 16))
    def update(f: BindingSpec => BindingSpec): IO[Unit] =
      ctrl.updateSpecs(specs => specs.copy(binding = Some(f(binding(specs)))))
    val pages =
      NumberBinding("mp-cfg-pages", ctrl.draft.map(d => binding(d.specs).totalPages), Rule.int(Some(4), Some(1000)))(
        p => update(_.copy(totalPages = p))
      )

    div(
      flexDirection.column,
      gap             := "10px",
      padding         := "12px",
      borderRadius    := "12px",
      backgroundColor := surfaceAlt,
      border          := s"1px solid ${Palette.borderDefault}",
      label(cls := "mp-label", ctrl.i18n.t("cfg-binding-method")),
      div(
        flexDirection.row,
        flexWrap := "wrap",
        gap      := "6px",
        BindingMethod.values.toList.map(bm =>
          pill(ctrl, d => binding(d.specs).method == bm)(bindingMethodLabel(bm, lang))(update(_.copy(method = bm)))
        )
      ),
      FormLayout.row(
        NumberField(pages, ctrl.i18n.t("cfg-binding-pages"))(_.whole, _.compact, _.step(4, min = 4, max = 1000)),
        label(
          flexDirection.row,
          alignItems := "center",
          gap        := "8px",
          padding    := "18px 0 0 0",
          input(
            tpe := "checkbox",
            checked <-- ctrl.draft.mapDistinct(d => binding(d.specs).selfCover),
            onChange.mapToChecked.runWith(on => update(_.copy(selfCover = on)))
          ),
          span(fontSize := "13px", color := inkSecondary, ctrl.i18n.t("cfg-binding-self-cover"))
        )
      )
    )
  end renderBindingEditor

  /** One editable measure of the product's dimensions. */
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
  end Measure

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

    def update(f: ProductDimensions => ProductDimensions): IO[Unit] =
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
        m -> NumberBinding.of(s"mp-${m.key}", value, positiveMm, _.value)(mm => update(m.set(_, mm)))
      }

      div(
        flexDirection.column,
        gap := "10px",
        div(
          cls := "mp-row-between",
          label(cls := "mp-label", ctrl.i18n.t("cfg-dimensions-label")),
          region(ctrl)(_.specs.dimensions match
            case ProductDimensions.PrintArea(_, variant) => variant
            case _                                       => None)(_.fold(UI.empty)(badge(_, BadgeTone.Brand)))
        ),
        if presets.isEmpty then UI.empty
        else
          div(
            flexDirection.row,
            flexWrap := "wrap",
            gap      := "6px",
            presets.map((name, dim) =>
              pill(ctrl, d => sizeOf(d.specs.dimensions).contains(dim), sizePillLook)(name)(
                fields.traverse_(_._2.reset) *> update(resize(_)(_ => dim))
              )
            ),
            customPill(ctrl, d => !presets.exists((_, dim) => sizeOf(d.specs.dimensions).contains(dim)), sizePillLook)
          )
        ,
        FormLayout.row(
          fields.map((m, port) =>
            NumberField(port, ctrl.i18n.t(m.key))(_.compact, _.arrowStep(1, min = 1), _.suffix := "mm")
          )
        ),
        if !isFolded then UI.empty
        else
          titled(ctrl, "cfg-fold-type")(
            pills(ctrl)(
              _.specs.dimensions.foldTypeOpt,
              FoldType.values.toList.map(ft => Some(ft) -> foldTypeLabel(ft, lang))
            )(_.traverse_ { ft =>
              update {
                case ProductDimensions.Folded2D(size, _) => ProductDimensions.Folded2D(size, ft)
                case other                               => other
              }
            })
          )
      )
    }
  end renderDimensionsEditor

  // ── Step 4: Production Speed Tiers ─────────────────────────────────────────

  private def renderSpeedCard(
      ctrl: ConfiguratorController,
      host: ConfiguratorHost,
      lang: Language
  ): UI =
    val isCalculator = host match
      case _: ConfiguratorHost.Calculator => true
      case _                              => false

    div(
      cls := "mp-card",
      h2(cls := "mp-section-title", margin := "0", ctrl.i18n.t("cfg-section-speed")),
      ctrl.quoteStatus.combineLatest(ctrl.draft.mapDistinct(_.speed)).render { (status, speed) =>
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
            val isSel    = speed == opt.speed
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
              cls := classes,
              disabled.bind(!opt.available),
              onClick.run(ctrl.updateSpeed(opt.speed)),
              div(
                cls := "mp-row-between",
                span(fontWeight := ("700"), fontSize := "14px", color := ink, speedLabel(opt.speed, lang)),
                pctBadge
              ),
              div(cls := "mp-small", ctrl.i18n.t(descKey)),
              opt.unavailableReason
                .map(r => div(fontSize := "12px", color := roseInk, r))
                .getOrElse(UI.empty)
            )
          }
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
        div(
          cls := "mp-card",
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
      div(
        cls      := "mp-row-between",
        flexWrap := "wrap",
        div(
          cls := "mp-stack-xs",
          h2(cls := "mp-section-title", margin := "0", ctrl.i18n.t("cfg-section-artwork")),
          p(cls  := "mp-small", margin         := "0", ctrl.i18n.t("cfg-artwork-subtitle"))
        ),
        if d.artworks.nonEmpty then
          reactiveBadge(
            ctrl.i18n.t("cfg-artwork-attached-badge", Map("count" -> d.artworks.size.toString)),
            BadgeTone.Emerald
          )
        else badge(if isCs then "Volitelné" else "Optional", BadgeTone.Neutral)
      ),
      div(
        cls := "mp-stack-md",
        printableComps.map { comp =>
          val compLabel = cat.templateFor(comp.key).map(_.label(lang)).getOrElse(comp.key.value)
          val zoneId    = s"cfg-art-${d.categoryId.value}-${comp.key.value}"
          val upload    = sf.artworkUpload(comp.key)

          div(
            cls             := "mp-stack-sm",
            padding         := "12px",
            borderRadius    := "12px",
            backgroundColor := surfaceAlt,
            border          := s"1px solid ${Palette.borderDefault}",
            if printableComps.size > 1 then
              div(
                cls := "mp-row-between",
                span(fontSize := "13px", fontWeight := ("700"), color := ink, compLabel),
                badge(formatDimension(expectedTrim), BadgeTone.Neutral)
              )
            else UI.empty,
            designOnlineAction(ctrl, sf, cat, d, comp, compLabel),
            (d.artworks.get(comp.key) match
              case Some(art) =>
                val rev    = art.latestRevision
                val issues = rev.preflight.toList.flatMap(_.checks).collect {
                  case ch if ch.outcome.isInstanceOf[CheckOutcome.Failed] =>
                    ("rose", ch.kind.toString, ch.outcome.asInstanceOf[CheckOutcome.Failed].detail)
                  case ch if ch.outcome.isInstanceOf[CheckOutcome.Warning] =>
                    ("amber", ch.kind.toString, ch.outcome.asInstanceOf[CheckOutcome.Warning].detail)
                }
                div(
                  cls := "mp-stack-sm",
                  div(
                    flexDirection.row,
                    alignItems      := "center",
                    justifyContent  := "space-between",
                    gap             := "12px",
                    flexWrap        := "wrap",
                    padding         := "10px 12px",
                    borderRadius    := "10px",
                    backgroundColor := surface,
                    border          := s"1px solid ${Palette.borderDefault}",
                    div(
                      flexDirection.row,
                      alignItems := "center",
                      gap        := "12px",
                      minWidth   := "0",
                      flexGrow   := "1",
                      ArtworkComponents.renderThumbnail(
                        rev,
                        sf.blobLinks,
                        sizePx = 56,
                        onOpen = Some(() => sf.onPreviewArtwork(art, Some(s"${cat.name(lang)} · $compLabel")))
                      ),
                      div(
                        cls      := "mp-stack-xs",
                        minWidth := "0",
                        div(
                          cls      := "mp-row-xs",
                          flexWrap := "wrap",
                          span(fontSize := "13px", fontWeight := ("700"), color := ink, rev.file.fileName.value),
                          artworkStatusBadge(art.status, lang)
                        ),
                        div(
                          cls      := "mp-row-xs",
                          flexWrap := "wrap",
                          span(cls := "mp-small", ArtworkComponents.formatFileSize(rev.file.original.size)),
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
                      cls      := "mp-row-xs",
                      flexWrap := "wrap",
                      Button(ctrl.i18n.t("cfg-artwork-preview"))(
                        _.small,
                        onClick.run(sf.onPreviewArtwork(art, Some(s"${cat.name(lang)} · $compLabel")))
                      ),
                      ArtworkComponents.downloadButton(rev, sf.blobLinks, lang),
                      ArtworkComponents.copyLinkButton(rev, sf.blobLinks, lang, onCopied = sf.onLinkCopied),
                      Button(ctrl.i18n.t("cfg-artwork-remove"))(
                        _.danger,
                        _.small,
                        onClick.run(ctrl.removeDraftArtwork(comp.key).flatMap(_ => sf.onArtworkRemoved()))
                      )
                    )
                  ),
                  if issues.nonEmpty then
                    div(
                      cls := "mp-stack-xs",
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
                  else UI.empty,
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
          )
        }
      )
    )

  /** Optional free-text production instructions for this line (kept in its own ref so typing never re-renders the form). */
  private def productionNoteField(ctrl: ConfiguratorController): UI =
    given AppI18n[?] = ctrl.i18n
    TextArea(FieldPort.over("mp-cfg-note", ctrl.productionNote), ctrl.i18n.t("cfg-production-note-label"))(
      _.placeholder <-- ctrl.i18n.t("cfg-production-note-placeholder"),
      _.help <-- ctrl.i18n.t("cfg-production-note-hint"),
      _.compact
    )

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
            flexShrink := "1",
            span(color := brand, flexDirection.row, alignItems := "center", Icons(Icons.Icon.Palette, 22)),
            div(
              cls      := "mp-stack-xs",
              minWidth := "0",
              span(
                fontSize   := "14px",
                fontWeight := ("700"),
                color      := ink,
                ctrl.i18n.t(if existing.isDefined then "cfg-design-edit-title" else "cfg-design-online-title")
              ),
              span(cls := "mp-small", ctrl.i18n.t("cfg-design-online-hint"))
            )
          ),
          Button(ctrl.i18n.t(if existing.isDefined then "cfg-design-edit" else "cfg-design-online"))(
            _.primary,
            _.small,
            _.icon := (if existing.isDefined then Icons.Icon.Pencil else Icons.Icon.Wand),
            onClick.run(open(request))
          )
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
    div(
      cls := "mp-card",
      gap := "16px",
      div(
        cls := "mp-row-between",
        h2(cls := "mp-section-title", margin := "0", ctrl.i18n.t("cfg-quote-title")),
        currencySwitch(ctrl, currency, lang)
      ),
      (status match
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
            renderCtas(ctrl, host, d, res),
            renderQuoteFootnotes(ctrl, res, lang)
          )
      )
    )

  /** Quote panel placeholder: price block, savings line and (sidebar only) the CTA buttons' footprint. */
  private def quoteSkeleton(ctrl: ConfiguratorController, withCtas: Boolean): UI =
    div(
      flexDirection.column,
      gap := "14px",
      LoadingIndicators.priceBlock(ctrl.i18n.t("cfg-quote-calculating")),
      div(
        cls         := "mp-skel-stack",
        aria.hidden := true,
        LoadingIndicators.block("100%", 12),
        LoadingIndicators.block("70%", 12),
        if withCtas then LoadingIndicators.block("100%", 44, "mp-skel-btn") else UI.empty,
        if withCtas then LoadingIndicators.block("100%", 40, "mp-skel-btn") else UI.empty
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
    div(
      cls := "mp-num",
      flexDirection.column,
      gap             := "6px",
      padding         := "16px",
      borderRadius    := "14px",
      backgroundColor := surfaceAlt,
      border          := s"1px solid ${Palette.borderDefault}",
      (res.pricing.walkInBaseQuote match
        case Some(walkIn) =>
          div(
            cls := "mp-row-between",
            span(cls := "mp-small", ctrl.i18n.t("cfg-quote-walkin")),
            span(
              cls            := "mp-small",
              textDecoration := "line-through",
              formatMoney(walkIn.grossTotal, qCur, lang)
            )
          )
        case None => UI.empty
      ),
      div(
        cls := "mp-row-between",
        span(fontSize := "13px", fontWeight := ("600"), color := inkSecondary, ctrl.i18n.t("cfg-quote-gross")),
        span(fontSize := "26px", fontWeight := ("800"), color := ink, formatMoney(q.grossTotal, qCur, lang))
      ),
      div(
        cls := "mp-row-between",
        span(cls      := "mp-small", ctrl.i18n.t("cfg-quote-net")),
        span(fontSize := "13px", fontWeight := ("600"), color := inkSecondary, formatMoney(q.netTotal, qCur, lang))
      ),
      div(
        cls := "mp-row-between",
        span(cls := "mp-small", ctrl.i18n.t("cfg-quote-vat", Map("rate" -> vatPct))),
        span(cls := "mp-small", formatMoney(q.tax.taxAmount, qCur, lang))
      ),
      div(
        cls := "mp-row-between",
        span(cls      := "mp-small", ctrl.i18n.t("cfg-quote-unit")),
        span(fontSize := "13px", fontWeight := ("700"), color := brand, formatMoney(unitNetOf(res), qCur, lang))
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
          div(
            padding         := "10px 12px",
            borderRadius    := "10px",
            backgroundColor := emeraldSoft,
            border          := s"1px solid ${emeraldBorder}",
            color           := emeraldInk,
            fontSize        := "13px",
            fontWeight      := ("600"),
            ctrl.i18n.t(
              "cfg-quote-savings",
              Map(
                "amount" -> formatMoney(sav, qCur, lang),
                "pct"    -> pct.setScale(1, BigDecimal.RoundingMode.HALF_UP).toString
              )
            )
          )
        case _ => UI.empty,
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
          else UI.empty,
          if d.artworks.nonEmpty then
            reactiveBadge(
              ctrl.i18n.t("cfg-artwork-attached-badge", Map("count" -> d.artworks.size.toString)),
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
        div(
          flexDirection.column,
          gap       := "6px",
          borderTop := s"1px solid ${Palette.borderDefault}",
          padding   := "12px 0 0 0",
          div(
            fontSize      := "12px",
            fontWeight    := ("700"),
            color         := inkMuted,
            letterSpacing := "0.3px",
            ctrl.i18n.t("cfg-quote-breakdown")
          ),
          div(
            cls := "mp-num",
            flexDirection.column,
            gap := "4px",
            res.localizedBreakdown.map { line =>
              div(
                cls      := "mp-row-between",
                fontSize := "12px",
                gap      := "12px",
                span(color      := inkSecondary, line.label),
                span(fontWeight := ("600"), color := ink, formatMoney(line.total, qCur, lang))
              )
            }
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
      div(
        cls        := "mp-row-between",
        fontSize   := "13px",
        gap        := "12px",
        alignItems := "flex-start",
        span(color      := inkSecondary, flexShrink := "0", ctrl.i18n.t(labelKey)),
        span(fontWeight := ("600"), color           := ink, textAlign := "right", value)
      )
    div(
      flexDirection.column,
      gap := "6px",
      div(
        fontSize      := "12px",
        fontWeight    := ("700"),
        color         := inkMuted,
        letterSpacing := "0.3px",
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
          div(
            cls        := "mp-row-between",
            fontSize   := "13px",
            gap        := "12px",
            alignItems := "flex-start",
            span(
              color      := inkSecondary,
              flexShrink := "0",
              if prod.components.size > 1 then c.key.value else ctrl.i18n.t("cfg-dock-recap-material")
            ),
            span(fontWeight := ("600"), color := ink, textAlign := "right", s"${c.material.name(lang)}$print$fins")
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
        div(
          cls  := "mp-cfg-line-banner",
          role := "status",
          span(cls := "mp-cfg-line-banner-icon", Icons(icon, 18)),
          div(
            flexDirection.column,
            gap      := "2px",
            flexGrow := "1",
            div(fontWeight := ("700"), fontSize  := "14px", ctrl.i18n.t(title)),
            div(fontSize   := "13px", lineHeight := "1.4", ctrl.i18n.t(desc))
          ),
          Button(ctrl.i18n.t("cfg-line-cancel"))(_.ghost, _.small, onClick.run(ctrl.leaveLineMode))
        )
    }

  /** Add-to-cart button with idle → adding → added ✓ feedback ("Save changes" while editing a cart line). */
  private def addToCartButton(ctrl: ConfiguratorController, inDock: Boolean, action: => IO[Boolean]): UI =
    val look = ctrl.lineMode.combineLatest(ctrl.cartFeedback).mapDistinct { (mode, feedback) =>
      val editing = mode.exists(_.isInstanceOf[CartLineMode.Edit])
      (feedback, editing) match
        case (CartFeedback.Idle, false) =>
          (ButtonTone.Primary, Icons.Icon.Cart, if inDock then "cfg-dock-add" else "cfg-btn-add-cart")
        case (CartFeedback.Idle, true) =>
          (ButtonTone.Primary, Icons.Icon.Check, if inDock then "cfg-dock-save-line" else "cfg-btn-save-line")
        case (CartFeedback.Adding, false) => (ButtonTone.Primary, Icons.Icon.Cart, "cfg-btn-adding")
        case (CartFeedback.Adding, true)  => (ButtonTone.Primary, Icons.Icon.Check, "cfg-btn-saving-line")
        case (CartFeedback.Added, false)  => (ButtonTone.Success, Icons.Icon.Check, "cfg-btn-added")
        case (CartFeedback.Added, true)   => (ButtonTone.Success, Icons.Icon.Check, "cfg-btn-saved-line")
    }
    Button(look.flatMapSwitch((_, _, key) => ctrl.i18n.t(key)))(
      ctaPlace(inDock),
      dockPlace(inDock),
      _.tone <-- look.map(_._1),
      _.icon <-- look.map(_._2),
      _.busy <-- ctrl.cartFeedback.map(_ == CartFeedback.Adding),
      aria.live := "polite",
      onClick.run(ctrl.runAddToCart(action))
    )

  /** The main action: full width in the summary, or at the end of the dock's bar. */
  private def ctaPlace(inDock: Boolean): Button.Options => Button.Options =
    if inDock then _.large else _.large.fullWidth

  private def dockPlace(inDock: Boolean): UI = if inDock then cls := "mp-dock-cta" else UI.empty

  /** "Quick Order" for a new product; hidden while a cart line is re-opened (it belongs in the cart). */
  private def quickOrderButton(ctrl: ConfiguratorController, size: ButtonSize, action: => IO[Unit]): UI =
    ctrl.lineMode.mapDistinct(_.isDefined).render {
      case true  => UI.empty
      case false =>
        Button(ctrl.i18n.t("cfg-btn-quick-order"))(
          _.size := size,
          _.fullWidth,
          _.icon := Icons.Icon.Zap,
          onClick.run(ctrl.collapseDock.flatMap(_ => action))
        )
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
        div(
          flexDirection.column,
          gap := "8px",
          addToCartButton(ctrl, inDock = false, sf.onAddToCart(d, res)),
          quickOrderButton(ctrl, ButtonSize.Lg, sf.onQuickOrder(d, res))
        )
      case ConfiguratorHost.Calculator(_, onRequestEmailOrder) =>
        emailButton(ctrl, inDock = false, onRequestEmailOrder(d, res))

  private def emailButton(ctrl: ConfiguratorController, inDock: Boolean, action: => IO[Unit]): UI =
    Button(ctrl.i18n.t(if inDock then "cfg-dock-email" else "cfg-btn-email-order"))(
      _.primary,
      ctaPlace(inDock),
      dockPlace(inDock),
      _.icon := Icons.Icon.Mail,
      onClick.run(action)
    )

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
        if expanded then div(cls := "mp-dock-backdrop", aria.hidden := true, onClick.run(ctrl.collapseDock))
        else UI.empty,
        div(
          cls        := (if expanded then "mp-dock mp-dock-open" else "mp-dock"),
          role       := "region",
          aria.label := (if lang == Language.Cs then "Cena" else "Price"),
          if expanded then renderDockSheet(ctrl, status, d, cur, lang, host) else UI.empty,
          div(
            cls := "mp-dock-bar",
            button(
              cls                  := "mp-dock-toggle",
              ariaAttr("expanded") := expanded.toString,
              aria.label           := (if lang == Language.Cs then "Zobrazit detail ceny" else "Show price details"),
              onClick.run(ctrl.toggleDock),
              renderDockPrice(ctrl, status, lang),
              span(
                cls := "mp-dock-chevron",
                Icons(if expanded then Icons.Icon.ChevronDown else Icons.Icon.ChevronUp, 18)
              )
            ),
            (readyOpt match
              case Some(res) =>
                host match
                  case sf: ConfiguratorHost.Storefront =>
                    addToCartButton(ctrl, inDock = true, sf.onAddToCart(d, res))
                  case ConfiguratorHost.Calculator(_, onRequestEmailOrder) =>
                    emailButton(ctrl, inDock = true, onRequestEmailOrder(d, res))
              case None =>
                Button(ctrl.i18n.t("cfg-dock-add"))(
                  _.primary,
                  ctaPlace(inDock = true),
                  dockPlace(inDock = true),
                  _.icon     := Icons.Icon.Cart,
                  _.disabled := true
                )
            )
          )
        )
      )
    }

  /** Collapsed-bar price: gross total headline + per-piece / quantity subline (or loading / error state). */
  private def renderDockPrice(ctrl: ConfiguratorController, status: QuoteStatus, lang: Language): UI =
    div(
      cls := "mp-num",
      flexDirection.column,
      gap        := "1px",
      minWidth   := "0",
      flexGrow   := "1",
      alignItems := "flex-start",
      (status match
        case QuoteStatus.Loading =>
          UI.fragment(
            span(cls := "mp-dock-label", ctrl.i18n.t("cfg-quote-gross")),
            LoadingIndicators.inlinePrice(ctrl.i18n.t("cfg-quote-calculating"), width = 110, height = 20),
            span(cls := "mp-skel mp-dock-sub", aria.hidden := true, width := "90px", height := "10px")
          )
        case QuoteStatus.Failed(err) =>
          UI.fragment(
            span(cls := "mp-dock-label", color := rose, ctrl.i18n.t("cfg-errors-title")),
            span(
              cls      := "mp-dock-price",
              color    := roseInk,
              fontSize := "15px",
              ctrl.i18n.t("cfg-dock-fix", Map("count" -> quoteErrors(err).size.toString))
            )
          )
        case QuoteStatus.Ready(res) =>
          val q          = res.pricing.effectiveQuote
          val qCur       = q.currency
          val hasSavings = res.pricing.savingsNet.exists(_.value > BigDecimal(0))
          UI.fragment(
            span(cls := "mp-dock-label", ctrl.i18n.t("cfg-quote-gross")),
            div(
              flexDirection.row,
              alignItems := "center",
              gap        := "8px",
              minWidth   := "0",
              span(cls := "mp-dock-price", formatMoney(q.grossTotal, qCur, lang)),
              (res.pricing.walkInBaseQuote match
                case Some(walkIn) if hasSavings =>
                  span(
                    cls            := "mp-hide-sm",
                    cls            := "mp-small",
                    textDecoration := "line-through",
                    formatMoney(walkIn.grossTotal, qCur, lang)
                  )
                case _ => UI.empty
              )
            ),
            span(
              cls := "mp-dock-sub",
              ctrl.i18n.t(
                "cfg-dock-unit",
                Map("unit" -> formatMoney(unitNetOf(res), qCur, lang), "qty" -> q.quantity.value.toString)
              )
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
      host: ConfiguratorHost
  ): UI =
    div(
      cls := "mp-dock-sheet",
      div(cls := "mp-dock-grabber"),
      div(
        cls := "mp-row-between",
        gap := "10px",
        h2(cls := "mp-section-title", margin := "0", fontSize := "16px", ctrl.i18n.t("cfg-quote-title")),
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "6px",
          currencySwitch(ctrl, cur, lang),
          IconButton(Icons.Icon.Close, ctrl.i18n.locale.map(KitLabels.of(_).close))(
            _.small,
            onClick.run(ctrl.collapseDock)
          )
        )
      ),
      (status match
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
    )

  private def renderImpositionDetails(
      ctrl: ConfiguratorController,
      prod: ConfiguredProduct,
      lang: Language
  ): UI =
    div(
      flexDirection.column,
      gap       := "6px",
      borderTop := s"1px solid ${Palette.borderDefault}",
      padding   := "12px 0 0 0",
      div(
        fontSize      := "12px",
        fontWeight    := ("700"),
        color         := inkMuted,
        letterSpacing := "0.3px",
        ctrl.i18n.t("cfg-quote-imposition")
      ),
      (prod.weight match
        case Some(w) =>
          div(
            cls      := "mp-row-between",
            fontSize := "12px",
            span(color      := inkSecondary, ctrl.i18n.t("cfg-quote-weight")),
            span(fontWeight := ("600"), color := ink, formatWeight(w.totalWeight.value))
          )
        case None => UI.empty
      ),
      UI.fragment(
        prod.components.toList.map { c =>
          val summary = c.geometry.imposition match
            case ImpositionResult.SheetImposition(_, sheetSz, pcs, sheets, _, _) =>
              s"$sheets × ${formatDimension(sheetSz)} ($pcs/sh)"
            case ImpositionResult.RollImposition(_, rollW, _, linM, sqM) =>
              s"${linM.setScale(2, BigDecimal.RoundingMode.HALF_UP)} m (${sqM.value.setScale(2, BigDecimal.RoundingMode.HALF_UP)} m², ${rollW.value.intValue}mm)"
            case ImpositionResult.DiscreteUnit(units) =>
              s"$units pcs"
          div(
            cls      := "mp-row-between",
            fontSize := "12px",
            span(color      := inkSecondary, c.key.value),
            span(fontWeight := ("600"), color := ink, summary)
          )
        }*
      )
    )
