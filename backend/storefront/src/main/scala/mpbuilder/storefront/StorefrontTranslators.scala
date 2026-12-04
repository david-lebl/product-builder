package mpbuilder.storefront

import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.manufacturing.FinishingOperation
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*

/** Pure Anti-Corruption translators used by `StorefrontFacade` to map between public
  * bounded-context APIs without any context depending directly on another.
  */
object StorefrontTranslators:

  def presetToConfigureCmd(
      configId: ConfigurationId,
      categoryId: CategoryId,
      preset: CategoryPreset,
      specsOverride: Option[ProductSpecs] = None,
  ): ConfigureProductCmd =
    ConfigureProductCmd(
      configurationId = configId,
      categoryId = categoryId,
      components = preset.components.map { cp =>
        ComponentSelection(
          key = cp.key,
          materialId = cp.materialId,
          printingMethodId = cp.printingMethodId,
          inkConfiguration = cp.inkConfiguration,
          finishes = cp.finishes,
        )
      },
      specs = specsOverride.getOrElse(preset.defaultSpecs),
    )

  def toPricingSubject(
      product: ConfiguredProduct,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
  ): PricingSubject =
    val pricingComponents = product.components.map { comp =>
      val (stockFormatId, sheetsUsed, cutsPerSheet) = comp.geometry.imposition match
        case ImpositionResult.SheetImposition(fmtId, _, _, sheets, cuts, _) =>
          (Some(fmtId), sheets, cuts)
        case ImpositionResult.RollImposition(fmtId, _, _, _, _) =>
          (Some(fmtId), 0, 0)
        case ImpositionResult.DiscreteUnit(_) =>
          (None, 0, 0)

      val pricingFinishes = comp.finishes.map { sf =>
        val (discreteParam, linearMeters) = sf.params match
          case Some(FinishParams.Scoring(cnt))      => (Some(cnt), None)
          case Some(FinishParams.Grommets(sp))      => (Some(sp), None)
          case Some(FinishParams.Perforation(p))    => (Some(p), None)
          case Some(FinishParams.RoundCorners(c, _)) => (Some(c), None)
          case Some(FinishParams.LinearLength(m))   => (None, Some(m))
          case _                                    => (None, None)

        PricingFinish(
          finishId = sf.id,
          finishTypeKey = sf.finishType.toString,
          sideMultiplier = sf.sideMultiplier,
          discreteParam = discreteParam,
          linearMeters = linearMeters,
        )
      }

      PricingComponent(
        key = comp.key,
        materialId = comp.material.id,
        stockFormatId = stockFormatId,
        printingMethodId = comp.print.map(_.printingMethod.id),
        printingProcessKey = comp.print.map(_.printingMethod.processType.toString),
        inkKey = comp.print.map(p => InkBillingKey(p.ink.front.notation, p.ink.back.notation)),
        unitsPerProduct = comp.geometry.unitsPerProduct,
        totalFlatUnits = comp.geometry.totalFlatUnits,
        sheetsUsed = sheetsUsed,
        guillotineCutsPerSheet = cutsPerSheet,
        areaPerUnitSqM = comp.geometry.areaPerUnitSqM,
        perimeterPerUnitM = comp.geometry.perimeterPerUnitM,
        finishes = pricingFinishes,
      )
    }

    PricingSubject(
      categoryId = product.categoryId,
      quantity = product.specs.quantity,
      versionCount = product.specs.versionCount,
      components = pricingComponents,
      foldKey = product.specs.dimensions.foldTypeOpt.map(_.toString),
      bindingKey = product.specs.binding.map(_.method.toString),
      speed = speed,
    )

  def toProductSnapshot(
      product: ConfiguredProduct,
      summaryNotes: Option[String] = None,
  ): ProductSnapshot =
    ProductSnapshot(
      categoryId = product.categoryId,
      categoryName = product.categoryName,
      catalogVersion = product.catalogVersion,
      components = product.components.map { c =>
        val sheets = c.geometry.imposition match
          case ImpositionResult.SheetImposition(_, _, _, s, _, _) => s
          case _                                                  => 0
        ComponentSnapshot(
          key = c.key,
          materialId = c.material.id,
          materialName = c.material.name,
          printingMethodId = c.print.map(_.printingMethod.id),
          ink = c.print.map(p => toInkSnapshot(p.ink)),
          finishes = c.finishes.map(toFinishSnapshot),
          flatSize = c.geometry.flatSize,
          finishedSize = c.geometry.finishedSize,
          sheetsUsed = sheets,
        )
      },
      specs = toProductSpecSnapshot(product),
      summaryNotes = summaryNotes,
    )

  def toInkSnapshot(ink: InkConfiguration): InkSnapshot =
    InkSnapshot(toSideInkSnapshot(ink.front), toSideInkSnapshot(ink.back))

  private def toSideInkSnapshot(side: SideInk): SideInkSnapshot =
    import SideInkSnapshot as S
    SideInkSnapshot(
      process = side.process match
        case ProcessInk.None             => S.Process.None
        case ProcessInk.Grayscale        => S.Process.Grayscale
        case ProcessInk.CMYK             => S.Process.CMYK
        case ProcessInk.ExtendedGamut(n) => S.Process.ExtendedGamut(n)
      ,
      spotColors = side.spotColors,
      specialInks = side.specialInks.map {
        case SpecialInk.White            => S.SpecialInk.White
        case SpecialInk.MetallicGold     => S.SpecialInk.MetallicGold
        case SpecialInk.MetallicSilver   => S.SpecialInk.MetallicSilver
        case SpecialInk.ClearSpotVarnish => S.SpecialInk.ClearSpotVarnish
        case SpecialInk.Fluorescent      => S.SpecialInk.Fluorescent
      },
    )

  /** Bleed when the customer did not choose one: 5 mm for large-format inkjet, 3 mm otherwise. */
  def defaultBleed(product: ConfiguredProduct): NonNegativeMm =
    val largeFormat = product.components.exists(_.print.exists(_.printingMethod.processType.isLargeFormatInkjet))
    NonNegativeMm.unsafe(if largeFormat then 5 else 3)

  def toFinishSnapshot(sf: SelectedFinish): FinishSnapshot =
    FinishSnapshot(
      finishId = sf.id,
      name = sf.finish.name,
      finishType = sf.finishType.toString,
      side = sf.appliedSide.map {
        case FinishSide.Front => FinishSnapshot.Side.Front
        case FinishSide.Back  => FinishSnapshot.Side.Back
        case FinishSide.Both  => FinishSnapshot.Side.Both
      },
      params = sf.params.map {
        case FinishParams.RoundCorners(n, r) => FinishSnapshot.Params.RoundCorners(n, r)
        case FinishParams.FoilStamping(c)    => FinishSnapshot.Params.FoilStamping(toFoilColor(c))
        case FinishParams.Grommets(s)        => FinishSnapshot.Params.Grommets(s)
        case FinishParams.Perforation(p)     => FinishSnapshot.Params.Perforation(p)
        case FinishParams.LinearLength(m)    => FinishSnapshot.Params.LinearLength(m)
        case FinishParams.Scoring(n)         => FinishSnapshot.Params.Scoring(n)
      },
    )

  private def toFoilColor(c: FoilColor): FinishSnapshot.FoilColor = c match
    case FoilColor.Gold        => FinishSnapshot.FoilColor.Gold
    case FoilColor.Silver      => FinishSnapshot.FoilColor.Silver
    case FoilColor.Copper      => FinishSnapshot.FoilColor.Copper
    case FoilColor.RoseGold    => FinishSnapshot.FoilColor.RoseGold
    case FoilColor.Holographic => FinishSnapshot.FoilColor.Holographic

  def toProductSpecSnapshot(product: ConfiguredProduct): ProductSpecSnapshot =
    import ProductSpecSnapshot as S
    val specs = product.specs
    def fold(ft: FoldType): S.FoldType = ft match
      case FoldType.Half       => S.FoldType.Half
      case FoldType.Tri        => S.FoldType.Tri
      case FoldType.Gate       => S.FoldType.Gate
      case FoldType.Accordion  => S.FoldType.Accordion
      case FoldType.ZFold      => S.FoldType.ZFold
      case FoldType.RollFold   => S.FoldType.RollFold
      case FoldType.FrenchFold => S.FoldType.FrenchFold
      case FoldType.CrossFold  => S.FoldType.CrossFold
    def binding(m: BindingMethod): S.BindingMethod = m match
      case BindingMethod.SaddleStitch   => S.BindingMethod.SaddleStitch
      case BindingMethod.PerfectBinding => S.BindingMethod.PerfectBinding
      case BindingMethod.SpiralBinding  => S.BindingMethod.SpiralBinding
      case BindingMethod.WireOBinding   => S.BindingMethod.WireOBinding
      case BindingMethod.CaseBinding    => S.BindingMethod.CaseBinding
    ProductSpecSnapshot(
      dimensions = specs.dimensions match
        case ProductDimensions.Flat2D(size)            => S.Dimensions.Flat2D(size)
        case ProductDimensions.Folded2D(size, ft)      => S.Dimensions.Folded2D(size, fold(ft))
        case ProductDimensions.Box3D(box, blank)       => S.Dimensions.Box3D(box, blank)
        case ProductDimensions.Circular(d)             => S.Dimensions.Circular(d)
        case ProductDimensions.PrintArea(area, label)  => S.Dimensions.PrintArea(area, label)
      ,
      orientation = specs.orientation.map {
        case Orientation.Portrait  => S.Orientation.Portrait
        case Orientation.Landscape => S.Orientation.Landscape
      },
      bleed = specs.bleed.getOrElse(defaultBleed(product)),
      binding = specs.binding.map(b => S.Binding(binding(b.method), b.totalPages, b.selfCover)),
      deliveryFormat = specs.deliveryFormat match
        case DeliveryFormat.CutSingles            => S.DeliveryFormat.CutSingles
        case DeliveryFormat.KissCutSheets         => S.DeliveryFormat.KissCutSheets
        case DeliveryFormat.RollLabels(core, dir) => S.DeliveryFormat.RollLabels(core, dir)
        case DeliveryFormat.PackedUnits           => S.DeliveryFormat.PackedUnits
      ,
    )

  // ── Snapshot → configuration (re-opening a cart line in the configurator) ──

  /** The configuration request that reproduces a frozen line product. The snapshot keeps the *effective* bleed, so
    * the result requests it explicitly; callers that know the default can drop it again (see the facade).
    */
  def toConfigureCmd(
      configId: ConfigurationId,
      product: ProductSnapshot,
      quantity: Quantity,
      versionCount: VersionCount,
  ): ConfigureProductCmd =
    import ProductSpecSnapshot as S
    def fold(ft: S.FoldType): FoldType = ft match
      case S.FoldType.Half       => FoldType.Half
      case S.FoldType.Tri        => FoldType.Tri
      case S.FoldType.Gate       => FoldType.Gate
      case S.FoldType.Accordion  => FoldType.Accordion
      case S.FoldType.ZFold      => FoldType.ZFold
      case S.FoldType.RollFold   => FoldType.RollFold
      case S.FoldType.FrenchFold => FoldType.FrenchFold
      case S.FoldType.CrossFold  => FoldType.CrossFold
    def binding(m: S.BindingMethod): BindingMethod = m match
      case S.BindingMethod.SaddleStitch   => BindingMethod.SaddleStitch
      case S.BindingMethod.PerfectBinding => BindingMethod.PerfectBinding
      case S.BindingMethod.SpiralBinding  => BindingMethod.SpiralBinding
      case S.BindingMethod.WireOBinding   => BindingMethod.WireOBinding
      case S.BindingMethod.CaseBinding    => BindingMethod.CaseBinding
    val specs = product.specs
    ConfigureProductCmd(
      configurationId = configId,
      categoryId = product.categoryId,
      components = product.components.map { c =>
        ComponentSelection(
          key = c.key,
          materialId = c.materialId,
          printingMethodId = c.printingMethodId,
          inkConfiguration = c.ink.map(fromInkSnapshot),
          finishes = c.finishes.map(fromFinishSnapshot),
        )
      },
      specs = ProductSpecs(
        dimensions = specs.dimensions match
          case S.Dimensions.Flat2D(size)           => ProductDimensions.Flat2D(size)
          case S.Dimensions.Folded2D(size, ft)     => ProductDimensions.Folded2D(size, fold(ft))
          case S.Dimensions.Box3D(box, blank)      => ProductDimensions.Box3D(box, blank)
          case S.Dimensions.Circular(d)            => ProductDimensions.Circular(d)
          case S.Dimensions.PrintArea(area, label) => ProductDimensions.PrintArea(area, label)
        ,
        quantity = quantity,
        versionCount = versionCount,
        orientation = specs.orientation.map {
          case S.Orientation.Portrait  => Orientation.Portrait
          case S.Orientation.Landscape => Orientation.Landscape
        },
        bleed = Some(specs.bleed),
        binding = specs.binding.map(b => BindingSpec(binding(b.method), b.totalPages, b.selfCover)),
        deliveryFormat = specs.deliveryFormat match
          case S.DeliveryFormat.CutSingles            => DeliveryFormat.CutSingles
          case S.DeliveryFormat.KissCutSheets         => DeliveryFormat.KissCutSheets
          case S.DeliveryFormat.RollLabels(core, dir) => DeliveryFormat.RollLabels(core, dir)
          case S.DeliveryFormat.PackedUnits           => DeliveryFormat.PackedUnits
        ,
      ),
    )

  def fromInkSnapshot(ink: InkSnapshot): InkConfiguration =
    InkConfiguration(fromSideInkSnapshot(ink.front), fromSideInkSnapshot(ink.back))

  private def fromSideInkSnapshot(side: SideInkSnapshot): SideInk =
    import SideInkSnapshot as S
    SideInk(
      process = side.process match
        case S.Process.None             => ProcessInk.None
        case S.Process.Grayscale        => ProcessInk.Grayscale
        case S.Process.CMYK             => ProcessInk.CMYK
        case S.Process.ExtendedGamut(n) => ProcessInk.ExtendedGamut(n)
      ,
      spotColors = side.spotColors,
      specialInks = side.specialInks.map {
        case S.SpecialInk.White            => SpecialInk.White
        case S.SpecialInk.MetallicGold     => SpecialInk.MetallicGold
        case S.SpecialInk.MetallicSilver   => SpecialInk.MetallicSilver
        case S.SpecialInk.ClearSpotVarnish => SpecialInk.ClearSpotVarnish
        case S.SpecialInk.Fluorescent      => SpecialInk.Fluorescent
      },
    )

  /** The frozen side is the side that was applied, so requesting it again reproduces the same finish. */
  def fromFinishSnapshot(f: FinishSnapshot): FinishSelection =
    FinishSelection(
      finishId = f.finishId,
      requestedSide = f.side.map {
        case FinishSnapshot.Side.Front => FinishSide.Front
        case FinishSnapshot.Side.Back  => FinishSide.Back
        case FinishSnapshot.Side.Both  => FinishSide.Both
      },
      params = f.params.map {
        case FinishSnapshot.Params.RoundCorners(n, r) => FinishParams.RoundCorners(n, r)
        case FinishSnapshot.Params.FoilStamping(c)    => FinishParams.FoilStamping(fromFoilColor(c))
        case FinishSnapshot.Params.Grommets(sp)       => FinishParams.Grommets(sp)
        case FinishSnapshot.Params.Perforation(p)     => FinishParams.Perforation(p)
        case FinishSnapshot.Params.LinearLength(m)    => FinishParams.LinearLength(m)
        case FinishSnapshot.Params.Scoring(n)         => FinishParams.Scoring(n)
      },
    )

  private def fromFoilColor(c: FinishSnapshot.FoilColor): FoilColor = c match
    case FinishSnapshot.FoilColor.Gold        => FoilColor.Gold
    case FinishSnapshot.FoilColor.Silver      => FoilColor.Silver
    case FinishSnapshot.FoilColor.Copper      => FoilColor.Copper
    case FinishSnapshot.FoilColor.RoseGold    => FoilColor.RoseGold
    case FinishSnapshot.FoilColor.Holographic => FoilColor.Holographic

  def toLinePriceSnapshot(quote: PriceQuote): LinePriceSnapshot =
    LinePriceSnapshot(
      quoteId = quote.quoteId,
      pricelistId = quote.pricelistId,
      pricelistVersion = quote.pricelistVersion,
      currency = quote.currency,
      netAmount = quote.netTotal,
      taxRate = quote.tax.rate,
      taxAmount = quote.tax.taxAmount,
      grossAmount = quote.grossTotal,
    )

  def toCartLine(
      lineId: OrderLineId,
      product: ConfiguredProduct,
      speed: ManufacturingSpeed,
      quote: PriceQuote,
      copies: Quantity = Quantity.one,
      artworkIds: Map[ComponentKey, ArtworkId] = Map.empty,
      productionNote: Option[String] = None,
  ): CartLine =
    CartLine(
      lineId = lineId,
      product = toProductSnapshot(product),
      runQuantity = product.specs.quantity,
      versionCount = product.specs.versionCount,
      speed = speed,
      price = toLinePriceSnapshot(quote),
      artworkIds = artworkIds,
      copies = copies,
      weightGrams = product.weight.map(_.totalWeight.value),
      productionNote = ProductionNote.normalize(productionNote),
    )

  def toFinishingOperation(finishType: FinishType): Option[FinishingOperation] =
    finishType match
      case FinishType.Lamination | FinishType.Overlamination | FinishType.SoftTouchCoating =>
        Some(FinishingOperation.Lamination)
      case FinishType.UVCoating | FinishType.AqueousCoating | FinishType.Varnish =>
        Some(FinishingOperation.UVOrAqueousCoating)
      case FinishType.Embossing | FinishType.Debossing | FinishType.FoilStamping | FinishType.Thermography =>
        Some(FinishingOperation.EmbossingOrFoil)
      case FinishType.Embroidery =>
        Some(FinishingOperation.Embroidery)
      case FinishType.DieCut | FinishType.ContourCut | FinishType.KissCut | FinishType.RoundCorners =>
        Some(FinishingOperation.DieOrContourCut)
      case FinishType.Scoring | FinishType.Perforation =>
        Some(FinishingOperation.ScoringOrPerforation)
      case FinishType.Grommets | FinishType.Hem | FinishType.PolePocket | FinishType.RopeAccessory =>
        Some(FinishingOperation.LargeFormatHardware)
      case FinishType.HardwareAttachment | FinishType.HeatTransfer | FinishType.Mounting | FinishType.Drilling =>
        Some(FinishingOperation.HardwareAssembly)
      case FinishType.EdgePainting | FinishType.Numbering | FinishType.ProtectivePackaging =>
        None

  def toOrderCustomerSnapshot(customer: CustomerView): OrderCustomerSnapshot =
    OrderCustomerSnapshot(
      customerId = Some(customer.id),
      segment = customer.segment,
      fullName = NonEmptyString.unsafe(s"${customer.contact.firstName.value} ${customer.contact.lastName.value}"),
      email = customer.contact.email,
      phone = customer.contact.phone,
      companyName = customer.company.map(_.legalName),
      companyRegNo = customer.company.map(_.registrationNumber),
      vatId = customer.company.flatMap(_.vatId),
    )
