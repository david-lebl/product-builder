package mpbuilder.json

import io.circe.*
import io.circe.derivation.ConfiguredCodec
import mpbuilder.catalog.*
import mpbuilder.json.JsonSupport.*
import mpbuilder.shared.*
import mpbuilder.json.SharedCodecs.given
import mpbuilder.json.JsonSupport.given

/** Codecs for the public `catalog` model (catalog, rules, configuration). */
object CatalogCodecs:

  given Codec[RuleId]          = stringOpaque("RuleId")(RuleId(_))(_.value)
  given Codec[PresetId]        = stringOpaque("PresetId")(PresetId(_))(_.value)
  given Codec[ConfigurationId] = stringOpaque("ConfigurationId")(ConfigurationId(_))(_.value)

  given Codec[FinishType]                                             = ConfiguredCodec.derived
  given finishTypeMap[V: Encoder: Decoder]: Codec[Map[FinishType, V]] =
    keyedMap("FinishType")(enumKey("FinishType", FinishType.values))(_.toString)

  given Codec[MaterialFamily]      = ConfiguredCodec.derived
  given Codec[SurfaceCoating]      = ConfiguredCodec.derived
  given Codec[MaterialWeight]      = ConfiguredCodec.derived
  given Codec[MediaFormat]         = ConfiguredCodec.derived
  given Codec[Material]            = ConfiguredCodec.derived
  given Codec[FinishSide]          = ConfiguredCodec.derived
  given Codec[FinishSidePolicy]    = ConfiguredCodec.derived
  given Codec[FoilColor]           = ConfiguredCodec.derived
  given Codec[FinishParamSchema]   = ConfiguredCodec.derived
  given Codec[Finish]              = ConfiguredCodec.derived
  given Codec[PrintingProcessType] = ConfiguredCodec.derived
  given Codec[PrintingMethod]      = ConfiguredCodec.derived
  given Codec[FoldType]            = ConfiguredCodec.derived
  given Codec[ProductDimensions]   = ConfiguredCodec.derived
  given Codec[Orientation]         = ConfiguredCodec.derived
  given Codec[BindingMethod]       = ConfiguredCodec.derived
  given Codec[BindingSpec]         = ConfiguredCodec.derived
  given Codec[ComponentTemplate]   = ConfiguredCodec.derived
  given Codec[DeliveryFormat]      = ConfiguredCodec.derived
  given Codec[ProductSpecs]        = ConfiguredCodec.derived
  given Codec[ProcessInk]          = ConfiguredCodec.derived
  given Codec[SpecRequirements]    = ConfiguredCodec.derived
  given Codec[FinishParams]        = ConfiguredCodec.derived
  given Codec[FinishSelection]     = ConfiguredCodec.derived
  given Codec[ComponentPreset]     = ConfiguredCodec.derived
  given Codec[SideInk]             = ConfiguredCodec.derived
  given Codec[InkConfiguration]    = ConfiguredCodec.derived
  given Codec[PrintSpec]           = ConfiguredCodec.derived
  given Codec[ComponentWeight]     = ConfiguredCodec.derived
  given Codec[SelectedFinish]      = ConfiguredCodec.derived
  given Codec[ImpositionResult]    = ConfiguredCodec.derived
  given Codec[ComponentGeometry]   = ConfiguredCodec.derived
  given Codec[ConfiguredComponent] = ConfiguredCodec.derived
  given Codec[ComponentSelection]  = ConfiguredCodec.derived
  given Codec[CategoryPreset]      = ConfiguredCodec.derived
  given Codec[ProductCategory]     = ConfiguredCodec.derived
  given Codec[CatalogGroup]        = ConfiguredCodec.derived
  given Codec[ShowcaseListing]     = ConfiguredCodec.derived
  given Codec[ProductCatalog]      = ConfiguredCodec.derived
  // Recursive rule predicates: named givens so the derivation's self-references resolve to them.
  given Codec[MaterialProperty]                            = ConfiguredCodec.derived
  given Codec[FinishCategory]                              = ConfiguredCodec.derived
  given componentPredicateCodec: Codec[ComponentPredicate] = ConfiguredCodec.derived
  given dimensionPredicateCodec: Codec[DimensionPredicate] = ConfiguredCodec.derived
  given quantityPredicateCodec: Codec[QuantityPredicate]   = ConfiguredCodec.derived
  given bindingPredicateCodec: Codec[BindingPredicate]     = ConfiguredCodec.derived
  given foldPredicateCodec: Codec[FoldPredicate]           = ConfiguredCodec.derived
  given configPredicateCodec: Codec[ConfigPredicate]       = ConfiguredCodec.derived

  given Codec[RuleScope]            = ConfiguredCodec.derived
  given Codec[RuleSeverity]         = ConfiguredCodec.derived
  given Codec[CompatibilityRule]    = ConfiguredCodec.derived
  given Codec[CompatibilityRuleset] = ConfiguredCodec.derived
  given Codec[ConfigureProductCmd]  = ConfiguredCodec.derived
  given Codec[WeightSummary]        = ConfiguredCodec.derived
  given Codec[ConfiguredProduct]    = ConfiguredCodec.derived
  given Codec[ConfigurationWarning] = ConfiguredCodec.derived
  given Codec[ConfigurationResult]  = ConfiguredCodec.derived
  given Codec[SpecialInk]           = ConfiguredCodec.derived
  given Codec[CatalogError]         = ConfiguredCodec.derived
