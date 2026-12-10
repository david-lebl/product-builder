package mpbuilder.json

import zio.NonEmptyChunk

import com.github.plokhotnyuk.jsoniter_scala.core.*
import mpbuilder.catalog.*
import mpbuilder.json.JsonSupport.{*, given}
import mpbuilder.shared.*
import mpbuilder.json.SharedCodecs.given

/** JSON codecs for the public `catalog` model (catalog, rules, configuration). */
object CatalogCodecs:

  // Enums nested in other types: each needs its own codec (see JsonSupport).
  given JsonValueCodec[MaterialFamily]      = derived
  given JsonValueCodec[SurfaceCoating]      = derived
  given JsonValueCodec[MaterialProperty]    = derived
  given JsonValueCodec[MaterialWeight]      = derived
  given JsonValueCodec[PrintingProcessType] = derived
  given JsonValueCodec[ProcessInk]          = derived
  given JsonValueCodec[SpecialInk]          = derived
  given JsonValueCodec[FinishCategory]      = derived
  given JsonValueCodec[FinishSide]          = derived
  given JsonValueCodec[FinishSidePolicy]    = derived
  given JsonValueCodec[FoilColor]           = derived
  given JsonValueCodec[FinishParamSchema]   = derived
  given JsonValueCodec[FinishParams]        = derived
  given JsonValueCodec[Orientation]         = derived
  given JsonValueCodec[FoldType]            = derived
  given JsonValueCodec[BindingMethod]       = derived
  given JsonValueCodec[ProductDimensions]   = derived
  given JsonValueCodec[DeliveryFormat]      = derived
  given JsonValueCodec[CatalogGroup]        = derived
  given JsonValueCodec[RuleSeverity]        = derived
  given JsonValueCodec[RuleScope]           = derived
  given JsonValueCodec[ImpositionResult]    = derived

  given JsonValueCodec[RuleId]          = stringOpaque("RuleId")(RuleId(_))(_.value)
  given JsonValueCodec[PresetId]        = stringOpaque("PresetId")(PresetId(_))(_.value)
  given JsonValueCodec[ConfigurationId] = stringOpaque("ConfigurationId")(ConfigurationId(_))(_.value)

  given JsonValueCodec[FinishType] = derived
  given JsonKeyCodec[FinishType]   = enumKey("FinishType", FinishType.values)

  // Element types of `NonEmptyChunk` fields need their own givens (zio-schema derives the chunk from them).
  given JsonValueCodec[MediaFormat]         = derived
  given JsonValueCodec[ComponentPreset]     = derived
  given JsonValueCodec[ComponentWeight]     = derived
  given JsonValueCodec[ComponentTemplate]   = derived
  given JsonValueCodec[ComponentSelection]  = derived
  given JsonValueCodec[ConfiguredComponent] = derived
  given JsonValueCodec[Material]            = derived
  given JsonValueCodec[Finish]              = derived
  given JsonValueCodec[PrintingMethod]      = derived
  given JsonValueCodec[ProductSpecs]        = derived
  given JsonValueCodec[ProductCategory]     = derived
  given JsonValueCodec[ShowcaseListing]     = derived
  given JsonValueCodec[ProductCatalog]      = derived
  // Recursive rule predicates: named givens so the derivation's self-references resolve to them.
  given componentPredicateCodec: JsonValueCodec[ComponentPredicate] = derived
  given dimensionPredicateCodec: JsonValueCodec[DimensionPredicate] = derived
  given quantityPredicateCodec: JsonValueCodec[QuantityPredicate]   = derived
  given bindingPredicateCodec: JsonValueCodec[BindingPredicate]     = derived
  given foldPredicateCodec: JsonValueCodec[FoldPredicate]           = derived
  given configPredicateCodec: JsonValueCodec[ConfigPredicate]       = derived

  given JsonValueCodec[CompatibilityRule]    = derived
  given JsonValueCodec[CompatibilityRuleset] = derived
  given JsonValueCodec[ConfigureProductCmd]  = derived
  given JsonValueCodec[ConfiguredProduct]    = derived
  given JsonValueCodec[ConfigurationResult]  = derived
  // Recursive through `ConfigurationValidationFailed(NonEmptyChunk[CatalogError])`.
  given catalogErrorCodec: JsonValueCodec[CatalogError] = derived
