package mpbuilder.json.schema

import zio.NonEmptyChunk

import zio.schema.*
import mpbuilder.catalog.*
import mpbuilder.json.schema.SchemaSupport.*
import mpbuilder.shared.*
import mpbuilder.json.schema.SharedSchemas.given

/** OpenAPI schemas for the public `catalog` model (catalog, rules, configuration). */
object CatalogSchemas:

  given Schema[RuleId]          = stringOpaque("RuleId")(RuleId(_))(_.value)
  given Schema[PresetId]        = stringOpaque("PresetId")(PresetId(_))(_.value)
  given Schema[ConfigurationId] = stringOpaque("ConfigurationId")(ConfigurationId(_))(_.value)

  given Schema[FinishType]                                   = DeriveSchema.gen
  given finishTypeMap[V: Schema]: Schema[Map[FinishType, V]] =
    keyedMap("FinishType")(enumKey("FinishType", FinishType.values))(_.toString)

  // Element types of `NonEmptyChunk` fields need their own givens (zio-schema derives the chunk from them).
  given Schema[MediaFormat]         = DeriveSchema.gen
  given Schema[ComponentPreset]     = DeriveSchema.gen
  given Schema[ComponentWeight]     = DeriveSchema.gen
  given Schema[ComponentTemplate]   = DeriveSchema.gen
  given Schema[ComponentSelection]  = DeriveSchema.gen
  given Schema[ConfiguredComponent] = DeriveSchema.gen
  given Schema[Material]            = DeriveSchema.gen
  given Schema[Finish]              = DeriveSchema.gen
  given Schema[PrintingMethod]      = DeriveSchema.gen
  given Schema[ProductSpecs]        = DeriveSchema.gen
  given Schema[ProductCategory]     = DeriveSchema.gen
  given Schema[ShowcaseListing]     = DeriveSchema.gen
  given Schema[ProductCatalog]      = DeriveSchema.gen
  // Recursive rule predicates: named givens so the derivation's self-references resolve to them.
  given componentPredicateSchema: Schema[ComponentPredicate] = DeriveSchema.gen
  given dimensionPredicateSchema: Schema[DimensionPredicate] = DeriveSchema.gen
  given quantityPredicateSchema: Schema[QuantityPredicate]   = DeriveSchema.gen
  given bindingPredicateSchema: Schema[BindingPredicate]     = DeriveSchema.gen
  given foldPredicateSchema: Schema[FoldPredicate]           = DeriveSchema.gen
  given configPredicateSchema: Schema[ConfigPredicate]       = DeriveSchema.gen

  given Schema[CompatibilityRule]    = DeriveSchema.gen
  given Schema[CompatibilityRuleset] = DeriveSchema.gen
  given Schema[ConfigureProductCmd]  = DeriveSchema.gen
  given Schema[ConfiguredProduct]    = DeriveSchema.gen
  given Schema[ConfigurationResult]  = DeriveSchema.gen
  // Recursive through `ConfigurationValidationFailed(NonEmptyChunk[CatalogError])`.
  given catalogErrorsSchema: Schema[NonEmptyChunk[CatalogError]] =
    Schema.nonEmptyChunk(using Schema.defer(catalogErrorSchema))
  given catalogErrorSchema: Schema[CatalogError] = DeriveSchema.gen[CatalogError]
