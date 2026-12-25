package mpbuilder.ui.configurator

import com.raquo.laminar.api.L.{Button as _, TextArea as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Button, ComboBox, Icons, NumberField, SelectField, TextArea}
import mpbuilder.ui.kit.form.{LinkedField, Rule}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.ArtworkComponents
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.shared.form.DomainRules

/** The left column of the configurator: product, components, specifications, speed and artwork.
  *
  * The draft is the source of truth. Every control mounts once per product structure (category, component, kind of
  * dimensions) and follows its own slice of the draft, so typing and arriving quotes never replace an input. Numbers
  * are [[LinkedField]]s: valid input re-prices the draft, anything else stays in the input with its issue.
  *
  * @param idPrefix distinguishes the DOM ids of several configurators on one page
  */
private[configurator] final class ConfiguratorForm(
    ctrl: ConfiguratorController,
    host: ConfiguratorHost,
    idPrefix: String
):

  import ConfiguratorForm.*

  private val i18n: AppI18n[Language] = ctrl.i18n
  private given AppI18n[Language]     = i18n

  private val draft: Signal[DraftConfig]      = ctrl.draft.signal
  private val catalog: Signal[ProductCatalog] = ctrl.catalogRef.signal
  private val specs: Signal[ProductSpecs]     = ctrl.draft.mapDistinct(_.specs)

  private val category: Signal[Option[ProductCategory]] =
    ctrl.draft
      .mapDistinct(_.categoryId)
      .combineWithFn(catalog)((id, cat) => cat.categories.get(id).filter(_.enabled))
      .distinct

  /** The configured category (read only below the "product unavailable" switch of [[render]]). */
  private lazy val cat: Signal[ProductCategory] = category.lastOf(category.unsafeCurrent.get)(identity)

  private def tr(text: Language => String): Signal[String] = i18n.language.map(text)

  def render: Node =
    div(
      display.contents,
      child <-- category
        .map(_.isDefined)
        .distinct
        .map {
          case false => unavailable
          case true  =>
            div(
              flexDirection.column,
              gap := "20px",
              productCard,
              componentsCard,
              specsCard,
              speedCard,
              host match
                case sf: ConfiguratorHost.Storefront => artworkCard(sf)
                case _: ConfiguratorHost.Calculator  => emptyNode
            )
        }
    )

  private def unavailable: Node =
    div(
      display.contents,
      child <-- i18n.language.map(lang =>
        alertBanner(
          BadgeTone.Rose,
          span(if lang == Language.Cs then "Produkt není dostupný" else "Product Unavailable"),
          List(
            if lang == Language.Cs then "Žádná aktivní kategorie produktu není momentálně k dispozici."
            else "No active product category is currently available."
          )
        )
      )
    )

  // ── Building blocks ────────────────────────────────────────────────────────

  private def cardTitle(key: String): HtmlElement = h2(sectionTitle, margin := "0", child.text <-- i18n.t(key))

  /** Heading of a group of choices. */
  private def heading(key: String): HtmlElement = div(labelStyle, child.text <-- i18n.t(key))

  private def subheading(key: String): HtmlElement = div(smallText, fontWeight := "600", child.text <-- i18n.t(key))

  /** One pill per option, the selected one filled. `groupName` names the group for assistive technology. */
  private def pills[A](
      options: Signal[Seq[A]],
      selected: Signal[Option[A]],
      groupName: String,
      compact: Boolean = false
  )(
      text: A => Text
  )(pick: A => UIO[Unit])(extra: Mod[HtmlElement]*): HtmlElement =
    div(
      flexDirection.row,
      flexWrap := "wrap",
      gap      := "6px",
      role     := "group",
      aria.label <-- i18n.t(groupName),
      children <-- options.distinct.map(_.map { option =>
        val active = selected.map(_.exists(_ == option)).distinct
        button(
          typ := "button",
          cls <-- active.map(if _ then "mp-pill-active" else "mp-pill"),
          aria.pressed <-- active.map(_.toString),
          if compact then CompactPill else emptyMod,
          onClick.run(pick(option)),
          child.text <-- Live.signal(text(option))
        )
      }),
      extra
    )

  /** Marks a value that is none of the offered ones. */
  private def customPill(shown: Signal[Boolean], compact: Boolean = false): Mod[HtmlElement] =
    child.maybe <-- shown.distinct.map(
      Option.when(_)(
        span(
          cls    := "mp-pill-active",
          cursor := "default",
          if compact then CompactPill else emptyMod,
          child.text <-- i18n.t("cfg-custom-option")
        )
      )
    )

  private def wholeNumber(id: String, labelKey: String, value: Signal[Int], min: Int, max: Live[Int])(
      write: Int => UIO[Unit]
  ): (LinkedField[Int], NumberField) =
    val upper = Live.signal(max).distinct
    val link  =
      LinkedField.live(s"$idPrefix-$id", value, upper.map(m => Rule.int.andThen(Rule.between(min, m))))(write)
    val field = NumberField
      .linked(link)
      .mods(ctrl.inputs.track(link.field))
      .label(i18n.t(labelKey))
      .min(BigDecimal(min))
      .max(upper.map(BigDecimal(_)))
    (link, field)

  // ── Step 1: Product Category & Quick-Start Presets ─────────────────────────

  private def productCard: Node =
    val categories: Signal[Seq[CategoryId]] =
      catalog
        .map(c =>
          c.categories.values.toList
            .filter(_.enabled)
            .sortBy(cat => c.showcases.get(cat.id).map(_.sortOrder).getOrElse(999))
            .map(_.id)
        )
        .distinct
    val presets = cat
      .combineWithFn(catalog)((c, all) => c.id -> c.presets.filter(ConfiguratorController.isPresetAvailable(_, all)))
      .distinct

    div(
      cls := "mp-card",
      div(
        rowBetween,
        cardTitle("cfg-section-product"),
        child.maybe <-- cat
          .combineWithFn(catalog, i18n.language)((c, all, lang) =>
            all.showcases.get(c.id).map(listing => catalogGroupLabel(listing.group, lang))
          )
          .distinct
          .map(_.map(badge(_, BadgeTone.Brand)))
      ),
      SelectField
        .controlled[CategoryId](
          cat.map(c => Some(c.id)),
          chosen => ZIO.foreachDiscard(chosen)(ctrl.selectCategory),
          s"$idPrefix-category",
          categories
        )(id =>
          catalog.combineWithFn(i18n.language)((all, lang) => all.categories.get(id).fold(id.value)(_.name(lang)))
        )
        .label(i18n.t("cfg-category-label"))
        .ui,
      child.maybe <-- cat
        .map(_.description)
        .distinct
        .map(_.map(text => p(mutedText, margin := "0", child.text <-- tr(text(_))))),
      child.maybe <-- presets.map((catId, available) => Option.when(available.nonEmpty)(presetList(catId, available)))
    )

  private def presetList(catId: CategoryId, presets: List[CategoryPreset]): HtmlElement =
    div(
      flexDirection.column,
      gap := "8px",
      heading("cfg-presets-label"),
      div(
        cls := "mp-option-grid",
        presets.map { preset =>
          val active = ctrl.draft.mapDistinct(_.activePresetId.contains(preset.id))
          button(
            typ := "button",
            cls <-- active.map(if _ then "mp-option-card-active" else "mp-option-card"),
            aria.pressed <-- active.map(_.toString),
            onClick.run(ctrl.applyPreset(catId, preset.id)),
            div(fontWeight := "700", fontSize := "14px", color := ink, child.text <-- tr(preset.name(_))),
            preset.description.map(text => div(smallText, child.text <-- tr(text(_)))),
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

  private def componentsCard: Node =
    val activeKey: Signal[Option[(CategoryId, ComponentKey)]] = ctrl.draft.mapDistinct(d =>
      d.components.find(_.key == d.activeComponentKey).orElse(d.components.headOption).map(c => d.categoryId -> c.key)
    )
    div(
      cls := "mp-card",
      cardTitle("cfg-section-components"),
      child.maybe <-- cat
        .map(c => Option.when(c.isMultiComponent)(c.components.toList))
        .distinct
        .map(
          _.map(templates =>
            pills[ComponentKey](Val(templates.map(_.key)), activeKey.map(_.map(_._2)), "cfg-section-components")(key =>
              tr(lang => templates.find(_.key == key).fold(key.value)(_.label(lang)))
            )(ctrl.selectComponentTab)()
          )
        ),
      child.maybe <-- activeKey.map(_.map(componentEditor))
    )

  private def componentEditor(catId: CategoryId, key: ComponentKey): HtmlElement =
    // Read through the category this editor was mounted for: another product may have a component with the same key.
    val comp: Signal[DraftComponent] =
      draft.lastOf(ctrl.draft.now().components.head)(d =>
        Option.when(d.categoryId == catId)(d.components.find(_.key == key)).flatten
      )
    val own       = category.lastOf(cat.unsafeCurrent)(_.filter(_.id == catId))
    val template  = own.map(_.templateFor(key)).distinct
    val printable = template.map(_.forall(_.printable)).distinct

    div(
      flexDirection.column,
      gap := "18px",
      materialPicker(key, comp, template),
      child <-- printable.map(if _ then printing(key, comp, own, template) else notPrintable),
      finishes(key, comp)
    )

  private def notPrintable: HtmlElement =
    div(
      padding         := "10px 12px",
      borderRadius    := "10px",
      backgroundColor := surfaceAlt,
      color           := inkSecondary,
      fontSize        := "13px",
      child.text <-- i18n.t("cfg-non-printable")
    )

  private def printing(
      key: ComponentKey,
      comp: Signal[DraftComponent],
      own: Signal[ProductCategory],
      template: Signal[Option[ComponentTemplate]]
  ): HtmlElement =
    val methods: Signal[List[PrintingMethod]] =
      own
        .combineWithFn(template, catalog, i18n.language) { (c, tpl, all, lang) =>
          val ids  = tpl.flatMap(_.allowedPrintingMethodIds).getOrElse(c.allowedPrintingMethodIds)
          val pool = if ids.nonEmpty then ids else all.printingMethods.keySet
          pool.toList.flatMap(all.printingMethods.get).filter(_.enabled).sortBy(_.name(lang))
        }
        .distinct
    val method: Signal[Option[PrintingMethod]] =
      comp
        .map(_.printingMethodId)
        .combineWithFn(catalog)((id, all) => id.flatMap(all.printingMethods.get).filter(_.enabled))
        .distinct
    div(
      flexDirection.column,
      gap := "16px",
      div(
        flexDirection.column,
        gap := "8px",
        heading("cfg-component-print-method"),
        pills[PrintingMethodId](
          methods.map(_.map(_.id)),
          comp.map(_.printingMethodId),
          "cfg-component-print-method"
        )(id =>
          catalog.combineWithFn(i18n.language)((all, lang) => all.printingMethods.get(id).fold("")(_.name(lang)))
        )(
          ctrl.updatePrintingMethod(key, _)
        )()
      ),
      div(
        flexDirection.column,
        gap := "8px",
        heading("cfg-component-ink"),
        pills[InkConfiguration](
          method.map(m => InkChoices.map(_.ink).filter(inkSupported(m, _))),
          comp.map(_.inkConfiguration),
          "cfg-component-ink"
        )(ink => tr(lang => InkChoices.find(_.ink == ink).fold(ink.notation)(_.label(lang))))(ctrl.updateInk(key, _))()
      )
    )

  private def inkSupported(method: Option[PrintingMethod], ink: InkConfiguration): Boolean =
    (method.forall(_.supportsDoubleSided) || ink.isSingleSided) &&
      (method.exists(_.supportedSpecialInks.contains(SpecialInk.White)) ||
        !ink.allSpecialInks.contains(SpecialInk.White)) &&
      ink.maxChannelsPerSide <= method.flatMap(_.maxColorsPerSide).getOrElse(8)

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

  /** Searchable material combo box + one-click weight variants. */
  private def materialPicker(
      key: ComponentKey,
      comp: Signal[DraftComponent],
      template: Signal[Option[ComponentTemplate]]
  ): HtmlElement =
    val materialId                      = comp.map(_.materialId).distinct
    val allowed: Signal[List[Material]] =
      template
        .combineWithFn(catalog, i18n.language)((tpl, all, lang) =>
          tpl
            .map(_.allowedMaterialIds)
            .getOrElse(all.materials.keySet)
            .toList
            .flatMap(all.materials.get)
            .filter(_.enabled)
            .sortBy(_.name(lang))
        )
        .distinct
    val variants: Signal[List[Material]] =
      materialId
        .combineWithFn(allowed)((id, all) =>
          all.find(_.id == id).map(MaterialSearch.weightVariants(_, all)).getOrElse(Nil)
        )
        .distinct

    div(
      flexDirection.column,
      gap := "8px",
      heading("cfg-component-material"),
      child <-- materialId.combineWithFn(allowed, i18n.language)((_, _, _)).distinct.map { (id, materials, lang) =>
        ComboBox.render[MaterialId](
          handle = ctrl.materialPicker,
          selected = materials.find(_.id == id).map(materialItem(_, lang)),
          search = q => MaterialSearch.search(materials, q, lang).map(materialItem(_, lang)),
          totalCount = materials.size,
          onSelect = ctrl.updateMaterial(key, _),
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
          idKey = s"$idPrefix-material-${key.value}"
        )
      },
      div(
        cls := "mp-weight-variants",
        hidden <-- variants.map(_.size <= 1),
        span(
          fontSize   := "12px",
          fontWeight := "700",
          color      := inkMuted,
          child.text <-- i18n.t("cfg-material-weight-variants")
        ),
        pills[Material](
          variants,
          materialId.combineWithFn(variants)((id, all) => all.find(_.id == id)),
          "cfg-material-weight-variants"
        )(m => formatMaterialWeight(m.weight))(m => ctrl.updateMaterial(key, m.id))()
      )
    )

  /** Finishes compatible with the material & print method, grouped by category. */
  private def finishes(key: ComponentKey, comp: Signal[DraftComponent]): HtmlElement =
    val compatible = ctrl.compatibleFinishesMap.mapDistinct(_.getOrElse(key, Nil))
    val groups     = compatible.combineWithFn(i18n.language)((all, lang) =>
      all.groupBy(_.finishType.category).toList.sortBy(_._1.ordinal).map((c, fs) => c -> fs.sortBy(_.name(lang)))
    )
    div(
      flexDirection.column,
      gap := "10px",
      heading("cfg-component-finishes"),
      div(mutedText, hidden <-- compatible.map(_.nonEmpty), child.text <-- i18n.t("cfg-no-finishes")),
      div(
        flexDirection.column,
        gap := "14px",
        hidden <-- compatible.map(_.isEmpty),
        children <-- groups.split(_._1)((group, _, entry) =>
          div(
            flexDirection.column,
            gap := "8px",
            div(
              fontSize      := "12px",
              fontWeight    := "700",
              color         := inkMuted,
              letterSpacing := "0.4px",
              child.text <-- tr(finishCategoryLabel(group, _).toUpperCase)
            ),
            div(
              cls := "mp-option-grid",
              children <-- entry.map(_._2).split(_.id)((id, _, finish) => finishCard(key, comp, id, finish))
            )
          )
        )
      )
    )

  private def finishCard(
      key: ComponentKey,
      comp: Signal[DraftComponent],
      id: FinishId,
      finish: Signal[Finish]
  ): HtmlElement =
    val selection = comp.map(_.finishes.find(_.finishId == id)).distinct
    val selected  = selection.map(_.isDefined).distinct
    div(
      cls <-- selected.map(if _ then "mp-option-card-active" else "mp-option-card"),
      button(
        typ := "button",
        cls := "mp-finish-toggle",
        aria.pressed <-- selected.map(_.toString),
        onClick.run(ZIO.suspendSucceed(ctrl.toggleFinish(key, finish.unsafeCurrent))),
        span(
          flexDirection.column,
          alignItems := "flex-start",
          gap        := "2px",
          span(
            fontWeight := "700",
            fontSize   := "13px",
            color      := ink,
            child.text <-- finish.combineWithFn(i18n.language)(_.name(_))
          ),
          child.maybe <-- finish
            .combineWithFn(i18n.language)((f, lang) => f.description.map(_(lang)))
            .distinct
            .map(_.map(span(smallText, _)))
        ),
        span(
          alignItems     := "center",
          justifyContent := "center",
          width          := "24px",
          height         := "24px",
          flexShrink     := 0.0,
          borderRadius   := "999px",
          transition     := "all 140ms ease-out",
          backgroundColor <-- selected.map(if _ then brand else surfaceAlt),
          color <-- selected.map(if _ then "white" else inkMuted),
          border <-- selected.map(on => s"1px solid ${if on then brand else Palette.edge}"),
          child <-- selected.map(on => Icons(if on then Icons.Icon.Check else Icons.Icon.Plus, 14, 2.4))
        )
      ),
      child.maybe <-- selected
        .combineWithFn(finish)((on, f) => Option.when(on)((f.finishType, f.sidePolicy, f.paramSchema)))
        .distinct
        .map(_.map { (finishType, sidePolicy, schema) =>
          val chosen = selection.lastOf(selection.unsafeCurrent.get)(identity)
          div(
            flexDirection.column,
            gap       := "8px",
            margin    := "8px 0 0 0",
            padding   := "8px 0 0 0",
            borderTop := s"1px solid ${Palette.edge}",
            finishSides(key, id, sidePolicy, chosen),
            finishParams(key, id, finishType, schema, chosen)
          )
        })
    )

  private def finishSides(
      key: ComponentKey,
      id: FinishId,
      policy: FinishSidePolicy,
      chosen: Signal[FinishSelection]
  ): Node =
    policy match
      case FinishSidePolicy.Selectable(allowed, _) =>
        div(
          flexDirection.column,
          gap := "4px",
          subheading("cfg-finish-side"),
          pills[FinishSide](
            Val(allowed.toList.sortBy(_.ordinal)),
            chosen.map(_.requestedSide),
            "cfg-finish-side",
            compact = true
          )(side => tr(finishSideLabel(side, _)))(ctrl.updateFinishSide(key, id, _))()
        )
      case _ => emptyNode

  private def finishParams(
      key: ComponentKey,
      id: FinishId,
      finishType: FinishType,
      schema: FinishParamSchema,
      chosen: Signal[FinishSelection]
  ): Node =
    val fieldId                           = s"${key.value}-${id.value}"
    val limit: Signal[Option[BigDecimal]] = ctrl.finishLimitsMap.mapDistinct(_.get(key).flatMap(_.get(finishType)))
    def update(params: FinishParams): UIO[Unit] = ctrl.updateFinishParams(key, id, params)
    def current[A](default: A)(pick: PartialFunction[FinishParams, A]): Signal[A] =
      chosen.map(_.params.collect(pick).getOrElse(default)).distinct
    def narrow(field: HtmlElement): HtmlElement = div(maxWidth := "180px", field)

    schema match
      case FinishParamSchema.NoParams => emptyNode

      case FinishParamSchema.RoundCornersSchema(allowedCounts, minR, maxR) =>
        val counts  = allowedCounts.toList.sorted
        val corners = current((counts.lastOption.getOrElse(4), minR)) { case FinishParams.RoundCorners(c, r) => (c, r) }
        val (_, radius) = wholeNumber(s"$fieldId-radius", "cfg-param-radius", corners.map(_._2), minR, maxR)(r =>
          update(FinishParams.RoundCorners(corners.unsafeCurrent._1, r))
        )
        div(
          flexDirection.column,
          gap := "6px",
          subheading("cfg-param-corners"),
          pills[Int](Val(counts), corners.map(c => Some(c._1)), "cfg-param-corners", compact = true)(_.toString)(c =>
            update(FinishParams.RoundCorners(c, corners.unsafeCurrent._2))
          )(),
          narrow(radius.small.ui)
        )

      case FinishParamSchema.FoilColorSchema(allowedColors) =>
        val foil = current(allowedColors.headOption.getOrElse(FoilColor.Gold)) { case FinishParams.FoilStamping(c) =>
          c
        }
        div(
          flexDirection.column,
          gap := "4px",
          subheading("cfg-param-foil-color"),
          pills[FoilColor](
            Val(allowedColors.toList.sortBy(_.ordinal)),
            foil.map(Some(_)),
            "cfg-param-foil-color",
            compact = true
          )(c => tr(foilColorLabel(c, _)))(c => update(FinishParams.FoilStamping(c)))()
        )

      case FinishParamSchema.GrommetSpacingSchema(spacings) =>
        val options = spacings.toList.sorted
        val spacing = current(options.headOption.getOrElse(500)) { case FinishParams.Grommets(s) => s }
        div(
          flexDirection.column,
          gap := "4px",
          subheading("cfg-param-spacing"),
          pills[Int](Val(options), spacing.map(Some(_)), "cfg-param-spacing", compact = true)(s => s"$s mm")(s =>
            update(FinishParams.Grommets(s))
          )()
        )

      case FinishParamSchema.PerforationSchema(minP, maxP) =>
        val pitch      = current(math.max(minP, 50)) { case FinishParams.Perforation(p) => p }
        val (_, field) = wholeNumber(
          s"$fieldId-pitch",
          "cfg-param-pitch",
          pitch,
          minP,
          limit.map(_.fold(maxP)(_.toInt.min(maxP)))
        )(p => update(FinishParams.Perforation(p)))
        narrow(field.small.ui)

      case FinishParamSchema.LinearLengthSchema(minM, maxM) =>
        val length = current(minM.max(BigDecimal(1))) { case FinishParams.LinearLength(m) => m }
        val upper  = limit.map(_.fold(maxM)(_.min(maxM))).distinct
        val link   = LinkedField.live(
          s"$idPrefix-$fieldId-length",
          length,
          upper.map(max => Rule.decimal.andThen(Rule.between(minM, max))),
          plain
        )(m => update(FinishParams.LinearLength(m)))
        narrow(
          NumberField
            .linked(link)
            .mods(ctrl.inputs.track(link.field))
            .decimal
            .min(minM)
            .max(upper)
            .label(i18n.t("cfg-param-length"))
            .small
            .ui
        )

      case FinishParamSchema.CreaseCountSchema(minC, maxC) =>
        val creases    = current(minC) { case FinishParams.Scoring(c) => c }
        val upper      = limit.map(_.fold(maxC)(_.toInt.min(maxC))).distinct
        val (_, field) =
          wholeNumber(s"$fieldId-creases", "cfg-param-creases", creases, minC, upper)(c =>
            update(FinishParams.Scoring(c))
          )
        narrow(
          field
            .helper(upper.flatMapSwitch(max => i18n.t("cfg-param-max-hint", Map("max" -> max.toString))))
            .small
            .ui
        )

  // ── Step 3: Dimensions, Quantity, Versions, Orientation, Binding & Delivery ─

  private def specsCard: Node =
    div(
      cls := "mp-card",
      cardTitle("cfg-section-specs"),
      child <-- specs.map(_.dimensions).distinctBy(_.ordinal).map(dimensionsEditor),
      quantityEditor,
      child.maybe <-- cat
        .combineWithFn(specs)((c, s) => c.specRequirements.requiresOrientation || s.orientation.isDefined)
        .distinct
        .map(Option.when(_)(orientationEditor)),
      child.maybe <-- cat
        .combineWithFn(specs)((c, s) => c.specRequirements.requiresBinding || s.binding.isDefined)
        .distinct
        .map(Option.when(_)(bindingEditor)),
      div(
        flexDirection.column,
        gap := "6px",
        heading("cfg-delivery-format"),
        pills[DeliveryFormat](Val(DeliveryFormats), specs.map(s => Some(s.deliveryFormat)), "cfg-delivery-format")(f =>
          tr(deliveryFormatLabel(f, _))
        )(f => ctrl.updateSpecs(_.copy(deliveryFormat = f)))()
      )
    )

  private def quantityEditor: HtmlElement =
    val quantity       = specs.map(_.quantity.value).distinct
    val (link, number) = wholeNumber("quantity", "cfg-quantity-label", quantity, 1, 1000000)(q =>
      ctrl.updateSpecs(_.copy(quantity = Quantity.unsafe(q)))
    )
    val (_, versions) = wholeNumber("versions", "cfg-versions-label", specs.map(_.versionCount.value).distinct, 1, 50)(
      count => ctrl.updateSpecs(_.copy(versionCount = VersionCount.unsafe(count)))
    )
    div(
      flexDirection.column,
      gap := "8px",
      div(
        rowBetween,
        flexWrap := "wrap",
        heading("cfg-quantity-label"),
        Button(i18n.t("matrix-open-btn"), ctrl.openPriceMatrix).ghost.small
          .icon(Icons.Icon.Percent)
          .mods(cls := "mp-matrix-trigger")
          .ui
      ),
      pills[Int](Val(StandardQuantities), quantity.map(Some(_)), "cfg-quantity-label")(_.toString)(q =>
        ctrl.updateSpecs(_.copy(quantity = Quantity.unsafe(q))) *> link.revert
      )(customPill(quantity.map(!StandardQuantities.contains(_)))),
      div(
        cls := "mp-field-row",
        number.ui,
        versions.helper(i18n.t("cfg-versions-hint")).keepHelperOnIssue.ui
      )
    )

  private def orientationEditor: HtmlElement =
    div(
      flexDirection.column,
      gap := "6px",
      heading("cfg-orientation-label"),
      pills[Orientation](
        Val(List(Orientation.Portrait, Orientation.Landscape)),
        specs.map(s => Some(s.orientation.getOrElse(Orientation.Portrait))),
        "cfg-orientation-label"
      ) {
        case Orientation.Portrait  => i18n.t("cfg-orientation-portrait")
        case Orientation.Landscape => i18n.t("cfg-orientation-landscape")
      }(o => ctrl.updateSpecs(_.copy(orientation = Some(o))))()
    )

  private def bindingEditor: HtmlElement =
    val binding                                          = specs.map(bindingOf).distinct
    def update(f: BindingSpec => BindingSpec): UIO[Unit] =
      ctrl.updateSpecs(s => s.copy(binding = Some(f(bindingOf(s)))))
    val (_, pages) = wholeNumber("pages", "cfg-binding-pages", binding.map(_.totalPages).distinct, 4, 1000)(n =>
      update(_.copy(totalPages = n))
    )
    div(
      flexDirection.column,
      gap             := "10px",
      padding         := "12px",
      borderRadius    := "12px",
      backgroundColor := surfaceAlt,
      border          := s"1px solid ${Palette.edge}",
      heading("cfg-binding-method"),
      pills[BindingMethod](
        Val(BindingMethod.values.toList),
        binding.map(b => Some(b.method)),
        "cfg-binding-method"
      )(m => tr(bindingMethodLabel(m, _)))(m => update(_.copy(method = m)))(),
      div(
        cls := "mp-field-row",
        pages.ui,
        label(
          flexDirection.row,
          alignItems := "center",
          gap        := "8px",
          padding    := "18px 0 0 0",
          cursor     := "pointer",
          input(
            typ    := "checkbox",
            idAttr := s"$idPrefix-self-cover",
            checked <-- binding.map(_.selfCover).distinct,
            onChange.mapToChecked.runWith(on => update(_.copy(selfCover = on)))
          ),
          span(fontSize := "13px", color := inkSecondary, child.text <-- i18n.t("cfg-binding-self-cover"))
        )
      )
    )

  /** Editor of one kind of dimensions; `initial` is only read for its case. */
  private def dimensionsEditor(initial: ProductDimensions): HtmlElement =
    val dims = specs.map(_.dimensions)

    def mm(id: String, labelKey: String)(read: PartialFunction[ProductDimensions, PositiveMm])(
        write: PositiveMm => PartialFunction[ProductDimensions, ProductDimensions]
    ): (LinkedField[PositiveMm], NumberField) =
      val link = LinkedField.live[PositiveMm](
        s"$idPrefix-$id",
        dims.lastOf(read(initial))(read.lift),
        DomainRules.positiveMm,
        size => plain(size.value)
      )(size => ctrl.updateSpecs(s => s.copy(dimensions = write(size).applyOrElse(s.dimensions, identity))))
      (
        link,
        NumberField.linked(link).mods(ctrl.inputs.track(link.field)).decimal.min(BigDecimal(1)).label(i18n.t(labelKey))
      )

    lazy val (widthLink, width) = mm("width", "cfg-width-mm")(flat.andThen(_.width))(w => {
      case d if flat.isDefinedAt(d) => withFlat(d, _.copy(width = w))
    })
    lazy val (heightLink, height) = mm("height", "cfg-height-mm")(flat.andThen(_.height))(h => {
      case d if flat.isDefinedAt(d) => withFlat(d, _.copy(height = h))
    })

    def standardSizes(sizes: List[(String, Dimension2D)]): HtmlElement =
      val size = dims.lastOf(flat(initial))(flat.lift)
      pills[Dimension2D](Val(sizes.map(_._2)), size.map(Some(_)), "cfg-size-presets", compact = true)(d =>
        sizes.find(_._2 == d).fold("")(_._1)
      )(d =>
        ctrl.updateSpecs(s => s.copy(dimensions = withFlat(s.dimensions, _ => d))) *> widthLink.revert *>
          heightLink.revert
      )(customPill(size.map(current => !sizes.exists(_._2 == current)), compact = true))

    def fields(inputs: NumberField*): HtmlElement = div(cls := "mp-field-row", inputs.map(_.ui))

    def boxField(id: String, labelKey: String)(read: Dimension3D => PositiveMm)(
        write: (Dimension3D, PositiveMm) => Dimension3D
    ): NumberField =
      mm(id, labelKey) { case ProductDimensions.Box3D(box, _) => read(box) }(size => {
        case ProductDimensions.Box3D(box, blank) => ProductDimensions.Box3D(write(box, size), blank)
      })._2

    val content: List[Mod[HtmlElement]] = initial match
      case _: ProductDimensions.Flat2D =>
        List(heading("cfg-dimensions-label"), standardSizes(StandardSizes), fields(width, height))

      case _: ProductDimensions.Folded2D =>
        val fold = dims.lastOf(FoldType.Half)(_.foldTypeOpt)
        List(
          heading("cfg-dimensions-label"),
          standardSizes(StandardSizes.filter(e => e._1.startsWith("A") || e._1 == "DL")),
          fields(width, height),
          subheading("cfg-fold-type"),
          pills[FoldType](Val(FoldType.values.toList), fold.map(Some(_)), "cfg-fold-type", compact = true)(f =>
            tr(foldTypeLabel(f, _))
          )(f =>
            ctrl.updateSpecs(s =>
              s.dimensions match
                case ProductDimensions.Folded2D(size, _) => s.copy(dimensions = ProductDimensions.Folded2D(size, f))
                case _                                   => s
            )
          )()
        )

      case _: ProductDimensions.Box3D =>
        List(
          heading("cfg-dimensions-label"),
          fields(
            boxField("length", "cfg-length-mm")(_.length)((box, v) => box.copy(length = v)),
            boxField("width", "cfg-width-mm")(_.width)((box, v) => box.copy(width = v)),
            boxField("height", "cfg-height-mm")(_.height)((box, v) => box.copy(height = v))
          )
        )

      case _: ProductDimensions.Circular =>
        val (_, diameter) =
          mm("diameter", "cfg-diameter-mm") { case ProductDimensions.Circular(d) => d }(d => {
            case _: ProductDimensions.Circular => ProductDimensions.Circular(d)
          })
        List(heading("cfg-dimensions-label"), fields(diameter))

      case _: ProductDimensions.PrintArea =>
        val variant = dims.lastOf(Option.empty[String]) {
          case ProductDimensions.PrintArea(_, label) => Some(label)
          case _                                     => None
        }
        List(
          div(
            rowBetween,
            heading("cfg-dimensions-label"),
            child.maybe <-- variant.map(_.map(badge(_, BadgeTone.Brand)))
          ),
          fields(width, height)
        )

    div(flexDirection.column, gap := "10px", content)

  // ── Step 4: Production Speed Tiers ─────────────────────────────────────────

  private def speedCard: Node =
    val options: Signal[List[SpeedTierOption]] = ctrl.quoteStatus.mapDistinct {
      case QuoteStatus.Ready(res) if res.speedOptions.nonEmpty => res.speedOptions
      case _                                                   => DefaultSpeeds
    }
    div(
      cls := "mp-card",
      cardTitle("cfg-section-speed"),
      div(
        cls := "mp-option-grid",
        children <-- options.split(_.speed)((speed, _, option) => speedOption(speed, option))
      )
    )

  private def speedOption(speed: ManufacturingSpeed, option: Signal[SpeedTierOption]): HtmlElement =
    val selected       = ctrl.draft.mapDistinct(_.speed == speed)
    val calculator     = host.isInstanceOf[ConfiguratorHost.Calculator]
    val descriptionKey = speed match
      case ManufacturingSpeed.Express  => if calculator then "calc-speed-express-range" else "cfg-speed-express-desc"
      case ManufacturingSpeed.Standard => if calculator then "calc-speed-standard-range" else "cfg-speed-standard-desc"
      case ManufacturingSpeed.Economy  => if calculator then "calc-speed-economy-range" else "cfg-speed-economy-desc"
    button(
      typ := "button",
      cls <-- selected.map(if _ then "mp-option-card-active" else "mp-option-card"),
      aria.pressed <-- selected.map(_.toString),
      disabled <-- option.map(!_.available),
      onClick.run(ctrl.updateSpeed(speed)),
      div(
        rowBetween,
        span(fontWeight := "700", fontSize := "14px", color := ink, child.text <-- tr(speedLabel(speed, _))),
        child <-- option.combineWithFn(i18n.language)(surchargeBadge)
      ),
      div(smallText, child.text <-- i18n.t(descriptionKey)),
      child.maybe <-- option.map(_.unavailableReason.map(reason => div(fontSize := "12px", color := roseInk, reason)))
    )

  private def surchargeBadge(option: SpeedTierOption, lang: Language): Node =
    val pct = option.surchargePercent.setScale(0, BigDecimal.RoundingMode.HALF_UP)
    if !option.available then badge(if lang == Language.Cs then "Nedostupné" else "Unavailable", BadgeTone.Rose)
    else if pct > 0 then badge(s"+$pct%", BadgeTone.Amber)
    else if pct < 0 then badge(s"$pct%", BadgeTone.Emerald)
    else badge("0%", BadgeTone.Neutral)

  // ── Step 5: Print Artwork Upload (Storefront Mode) ─────────────────────────

  private def artworkCard(sf: ConfiguratorHost.Storefront): Node =
    // What the artwork slots show of the draft; everything else about it may change without re-rendering them.
    val slots = draft.distinctBy(d =>
      (
        d.categoryId,
        d.artworks,
        d.designs,
        d.specs.dimensions,
        d.specs.binding,
        d.components.map(c => c.key -> c.finishes.map(_.finishId))
      )
    )
    val attached = ctrl.draft.mapDistinct(_.artworks.size)
    div(
      display.contents,
      child.maybe <-- cat
        .combineWithFn(draft)((c, d) => printableComponents(c, d).nonEmpty)
        .distinct
        .map(
          Option.when(_)(
            div(
              cls := "mp-card",
              div(
                rowBetween,
                flexWrap := "wrap",
                div(
                  stackXs,
                  cardTitle("cfg-section-artwork"),
                  p(smallText, margin := "0", child.text <-- i18n.t("cfg-artwork-subtitle"))
                ),
                child <-- attached.combineWithFn(i18n.language)((count, lang) =>
                  if count > 0 then attachedBadge(count)
                  else badge(if lang == Language.Cs then "Volitelné" else "Optional", BadgeTone.Neutral)
                )
              ),
              div(
                stackMd,
                children <-- slots.combineWithFn(cat, i18n.language) { (d, c, lang) =>
                  val comps = printableComponents(c, d)
                  comps.map(artworkSlot(sf, c, d, _, showLabel = comps.size > 1, lang))
                }
              ),
              TextArea
                .of(ctrl.productionNote, s"$idPrefix-production-note")
                .label(i18n.t("cfg-production-note-label"))
                .placeholder(i18n.t("cfg-production-note-placeholder"))
                .helper(i18n.t("cfg-production-note-hint"))
                .extraClass("mp-production-note")
                .ui
            )
          )
        )
    )

  private def attachedBadge(count: Int): Node =
    reactiveBadge(i18n.t("cfg-artwork-attached-badge", Map("count" -> count.toString)), BadgeTone.Emerald)

  private def printableComponents(c: ProductCategory, d: DraftConfig): List[DraftComponent] =
    d.components.filter(comp => c.templateFor(comp.key).forall(_.printable))

  private def artworkSlot(
      sf: ConfiguratorHost.Storefront,
      cat: ProductCategory,
      d: DraftConfig,
      comp: DraftComponent,
      showLabel: Boolean,
      lang: Language
  ): HtmlElement =
    val isCs         = lang == Language.Cs
    val expectedTrim = d.specs.dimensions.finishedBoundingBox
    val compLabel    = cat.templateFor(comp.key).map(_.label(lang)).getOrElse(comp.key.value)
    val zoneId       = s"cfg-art-${d.categoryId.value}-${comp.key.value}"
    val upload       = sf.artworkUpload(comp.key)

    div(
      stackSm,
      padding         := "12px",
      borderRadius    := "12px",
      backgroundColor := surfaceAlt,
      border          := s"1px solid ${Palette.edge}",
      if showLabel then
        div(
          rowBetween,
          span(fontSize := "13px", fontWeight := "700", color := ink, compLabel),
          badge(formatDimension(expectedTrim), BadgeTone.Neutral)
        )
      else emptyNode,

      designOnlineAction(sf, cat, d, comp, compLabel),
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
                Button(
                  i18n.t("cfg-artwork-preview"),
                  sf.onPreviewArtwork(art, Some(s"${cat.name(lang)} · $compLabel"))
                ).small.ui,
                ArtworkComponents.downloadButton(rev, sf.blobLinks, lang),
                ArtworkComponents.copyLinkButton(rev, sf.blobLinks, lang, onCopied = sf.onLinkCopied),
                Button(
                  i18n.t("cfg-artwork-remove"),
                  ctrl.removeDraftArtwork(comp.key) *> sf.onArtworkRemoved()
                ).danger.small.ui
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
              i18n = i18n,
              titleOpt = Some(if isCs then "Přetáhněte jiný soubor pro nahrazení" else "Drop another file to replace"),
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
            i18n = i18n,
            compact = false,
            showDemoQuickAttach = true
          )
    )

  /** "Design it online" call-to-action (or "Edit design" for an attached Visual Editor design). */
  private def designOnlineAction(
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
                child.text <-- i18n.t(if existing.isDefined then "cfg-design-edit-title"
                else "cfg-design-online-title")
              ),
              span(smallText, child.text <-- i18n.t("cfg-design-online-hint"))
            )
          ),
          Button(
            i18n.t(if existing.isDefined then "cfg-design-edit" else "cfg-design-online"),
            open(request)
          ).primary.small
            .icon(if existing.isDefined then Icons.Icon.Pencil else Icons.Icon.Wand)
            .ui
        )
end ConfiguratorForm

private object ConfiguratorForm:

  private val StandardSizes: List[(String, Dimension2D)] = List(
    "85×55" -> Dimension2D(PositiveMm.unsafe(85), PositiveMm.unsafe(55)),
    "90×50" -> Dimension2D(PositiveMm.unsafe(90), PositiveMm.unsafe(50)),
    "A6"    -> Dimension2D.A6,
    "DL"    -> Dimension2D(PositiveMm.unsafe(99), PositiveMm.unsafe(210)),
    "A5"    -> Dimension2D.A5,
    "A4"    -> Dimension2D.A4,
    "A3"    -> Dimension2D.A3
  )

  private val StandardQuantities: List[Int] = List(25, 50, 100, 250, 500, 1000, 2500, 5000)

  private val DeliveryFormats: List[DeliveryFormat] = List(
    DeliveryFormat.CutSingles,
    DeliveryFormat.KissCutSheets,
    DeliveryFormat.RollLabels(76, 1),
    DeliveryFormat.PackedUnits
  )

  private final case class InkChoice(ink: InkConfiguration, en: String, cs: String):
    def label(lang: Language): String = if lang == Language.Cs then cs else en

  private val InkChoices: List[InkChoice] = List(
    InkChoice(InkConfiguration.cmyk4_0, "4/0 (Full Color 1-sided)", "4/0 (Plnobarevný 1str.)"),
    InkChoice(InkConfiguration.cmyk4_4, "4/4 (Full Color 2-sided)", "4/4 (Plnobarevný 2str.)"),
    InkChoice(InkConfiguration.cmyk4_1, "4/1 (Color / B&W)", "4/1 (Barva / ČB)"),
    InkChoice(InkConfiguration.mono1_0, "1/0 (Black & White 1-sided)", "1/0 (Černobílý 1str.)"),
    InkChoice(InkConfiguration.mono1_1, "1/1 (Black & White 2-sided)", "1/1 (Černobílý 2str.)"),
    InkChoice(InkConfiguration.cmyk4W_0, "4+W/0 (CMYK + White)", "4+W/0 (CMYK + Bílá 1str.)"),
    InkChoice(InkConfiguration.cmyk4W_4W, "4+W/4+W (CMYK + White 2s)", "4+W/4+W (CMYK + Bílá 2str.)")
  )

  /** Shown until the first quote brings the shop's own tiers. */
  private val DefaultSpeeds: List[SpeedTierOption] =
    def tier(speed: ManufacturingSpeed, multiplier: String, surcharge: Int) =
      SpeedTierOption(speed, true, None, BigDecimal(multiplier), BigDecimal(multiplier), BigDecimal(surcharge))
    List(
      tier(ManufacturingSpeed.Economy, "0.85", -15),
      tier(ManufacturingSpeed.Standard, "1.00", 0),
      tier(ManufacturingSpeed.Express, "1.35", 35)
    )

  private val CompactPill: Mod[HtmlElement] = Seq(padding := "4px 10px", fontSize := "12px")

  private def plain(n: BigDecimal): String = n.bigDecimal.stripTrailingZeros.toPlainString

  private def bindingOf(specs: ProductSpecs): BindingSpec =
    specs.binding.getOrElse(BindingSpec(BindingMethod.SaddleStitch, 16))

  /** The width × height of the flat kinds of dimensions. */
  private val flat: PartialFunction[ProductDimensions, Dimension2D] =
    case ProductDimensions.Flat2D(size)       => size
    case ProductDimensions.Folded2D(size, _)  => size
    case ProductDimensions.PrintArea(area, _) => area

  private def withFlat(dims: ProductDimensions, f: Dimension2D => Dimension2D): ProductDimensions = dims match
    case ProductDimensions.Flat2D(size)           => ProductDimensions.Flat2D(f(size))
    case ProductDimensions.Folded2D(size, fold)   => ProductDimensions.Folded2D(f(size), fold)
    case ProductDimensions.PrintArea(area, label) => ProductDimensions.PrintArea(f(area), label)
    case other                                    => other
