package mpbuilder.json.schema

import sttp.tapir.Schema
import sttp.tapir.generic.auto.*
import mpbuilder.catalog.*
import mpbuilder.json.schema.SchemaSupport.*
import mpbuilder.json.schema.SharedSchemas.given

/** OpenAPI schemas for the public `catalog` model (catalog, rules, configuration). */
object CatalogSchemas:

  given Schema[RuleId]          = stringOpaque("RuleId")
  given Schema[PresetId]        = stringOpaque("PresetId")
  given Schema[ConfigurationId] = stringOpaque("ConfigurationId")

  given Schema[FinishType]                                   = enumByName("FinishType", FinishType.values)
  given finishTypeMap[V: Schema]: Schema[Map[FinishType, V]] = keyedMap(_.toString)

  given Schema[MediaFormat]         = Schema.derived
  given Schema[ComponentPreset]     = Schema.derived
  given Schema[ComponentWeight]     = Schema.derived
  given Schema[ComponentTemplate]   = Schema.derived
  given Schema[ComponentSelection]  = Schema.derived
  given Schema[ConfiguredComponent] = Schema.derived
  given Schema[Material]            = Schema.derived
  given Schema[Finish]              = Schema.derived
  given Schema[PrintingMethod]      = Schema.derived
  given Schema[ProductSpecs]        = Schema.derived
  given Schema[ProductCategory]     = Schema.derived
  given Schema[ShowcaseListing]     = Schema.derived
  given Schema[ProductCatalog]      = Schema.derived

  // Recursive rule predicates: shadow self-reference with `Schema.defer` to avoid Scala 3 lazy-val self-deadlock.
  given dimensionPredicateSchema: Schema[DimensionPredicate] = Schema.derived
  given quantityPredicateSchema: Schema[QuantityPredicate]   = Schema.derived
  given bindingPredicateSchema: Schema[BindingPredicate]     = Schema.derived
  given foldPredicateSchema: Schema[FoldPredicate]           = Schema.derived
  given componentPredicateSchema: Schema[ComponentPredicate] =
    given Schema[ComponentPredicate] = ref("mpbuilder.catalog.ComponentPredicate")
    Schema.derived[ComponentPredicate]
  given configPredicateSchema: Schema[ConfigPredicate] =
    given Schema[ConfigPredicate] = ref("mpbuilder.catalog.ConfigPredicate")
    Schema.derived[ConfigPredicate]

  given Schema[CompatibilityRule]                = Schema.derived
  given Schema[CompatibilityRuleset]             = Schema.derived
  given Schema[ConfigureProductCmd]              = Schema.derived
  given Schema[ConfiguredProduct]                = Schema.derived
  given Schema[ConfigurationResult]              = Schema.derived
  given catalogErrorSchema: Schema[CatalogError] =
    given Schema[CatalogError] = ref("mpbuilder.catalog.CatalogError")
    Schema.derived[CatalogError]
