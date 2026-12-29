package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.{JsonKeyCodec, JsonValueCodec}
import mpbuilder.catalog.*
import mpbuilder.json.JsonSupport.*
import mpbuilder.json.JsonSupport.given
import mpbuilder.json.SharedCodecs.given
import mpbuilder.shared.*

/** Codecs for the public `catalog` model (catalog, rules, configuration). */
object CatalogCodecs:

  given JsonValueCodec[RuleId]          = stringOpaque("RuleId")(RuleId(_))(_.value)
  given JsonValueCodec[PresetId]        = stringOpaque("PresetId")(PresetId(_))(_.value)
  given JsonValueCodec[ConfigurationId] = stringOpaque("ConfigurationId")(ConfigurationId(_))(_.value)

  given JsonValueCodec[FinishType] = derived
  given JsonKeyCodec[FinishType]   = enumKeyCodec("FinishType", FinishType.values)

  given JsonValueCodec[MaterialFamily]      = derived
  given JsonValueCodec[SurfaceCoating]      = derived
  given JsonValueCodec[MaterialWeight]      = derived
  given JsonValueCodec[MediaFormat]         = derived
  given JsonValueCodec[Material]            = derived
  given JsonValueCodec[FinishSide]          = derived
  given JsonValueCodec[FinishSidePolicy]    = derived
  given JsonValueCodec[FoilColor]           = derived
  given JsonValueCodec[FinishParamSchema]   = derived
  given JsonValueCodec[Finish]              = derived
  given JsonValueCodec[PrintingProcessType] = derived
  given JsonValueCodec[PrintingMethod]      = derived
  given JsonValueCodec[FoldType]            = derived
  given JsonValueCodec[ProductDimensions]   = derived
  given JsonValueCodec[Orientation]         = derived
  given JsonValueCodec[BindingMethod]       = derived
  given JsonValueCodec[BindingSpec]         = derived
  given JsonValueCodec[ComponentTemplate]   = derived
  given JsonValueCodec[DeliveryFormat]      = derived
  given JsonValueCodec[ProductSpecs]        = derived
  given JsonValueCodec[ProcessInk]          = derived
  given JsonValueCodec[SpecRequirements]    = derived
  given JsonValueCodec[FinishParams]        = derived
  given JsonValueCodec[FinishSelection]     = derived
  given JsonValueCodec[ComponentPreset]     = derived
  given JsonValueCodec[SideInk]             = derived
  given JsonValueCodec[InkConfiguration]    = derived
  given JsonValueCodec[PrintSpec]           = derived
  given JsonValueCodec[ComponentWeight]     = derived
  given JsonValueCodec[SelectedFinish]      = derived
  given JsonValueCodec[ImpositionResult]    = derived
  given JsonValueCodec[ComponentGeometry]   = derived
  given JsonValueCodec[ConfiguredComponent] = derived
  given JsonValueCodec[ComponentSelection]  = derived
  given JsonValueCodec[CategoryPreset]      = derived
  given JsonValueCodec[ProductCategory]     = derived
  given JsonValueCodec[CatalogGroup]        = derived
  given JsonValueCodec[ShowcaseListing]     = derived
  given JsonValueCodec[ProductCatalog]      = derived
  // Recursive rule predicates: named givens so the derivation's self-references resolve to them.
  given JsonValueCodec[MaterialProperty]                            = derived
  given JsonValueCodec[FinishCategory]                              = derived
  given componentPredicateCodec: JsonValueCodec[ComponentPredicate] = derived
  given dimensionPredicateCodec: JsonValueCodec[DimensionPredicate] = derived
  given quantityPredicateCodec: JsonValueCodec[QuantityPredicate]   = derived
  given bindingPredicateCodec: JsonValueCodec[BindingPredicate]     = derived
  given foldPredicateCodec: JsonValueCodec[FoldPredicate]           = derived
  given configPredicateCodec: JsonValueCodec[ConfigPredicate]       = derived

  given JsonValueCodec[RuleScope]            = derived
  given JsonValueCodec[RuleSeverity]         = derived
  given JsonValueCodec[CompatibilityRule]    = derived
  given JsonValueCodec[CompatibilityRuleset] = derived
  given JsonValueCodec[ConfigureProductCmd]  = derived
  given JsonValueCodec[WeightSummary]        = derived
  given JsonValueCodec[ConfiguredProduct]    = derived
  given JsonValueCodec[ConfigurationWarning] = derived
  given JsonValueCodec[ConfigurationResult]  = derived
  given JsonValueCodec[SpecialInk]           = derived
  given JsonValueCodec[CatalogError]         = derived
