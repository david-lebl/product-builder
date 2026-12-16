package mpbuilder.json.schema

import sttp.tapir.Schema
import sttp.tapir.generic.auto.*
import mpbuilder.design.*
import mpbuilder.json.schema.SchemaSupport.*
import mpbuilder.json.schema.SharedSchemas.given

/** OpenAPI schemas for the `design` context (the JSON itself: [[mpbuilder.json.DesignCodecs]]). */
object DesignSchemas:
  given Schema[ElementId]   = stringOpaque("ElementId")
  given Schema[PageId]      = stringOpaque("PageId")
  given Schema[AssetId]     = stringOpaque("AssetId")
  given Schema[DesignColor] = stringOpaque("DesignColor")

  given Schema[ProductionFileRole] = enumByName("ProductionFileRole", ProductionFileRole.values)
  given Schema[Fill]               = Schema.derived
  given Schema[StrokeDash]         = Schema.derived
  given Schema[Stroke]             = Schema.derived
  given Schema[Point]              = Schema.derived
  given Schema[PathSegment]        = Schema.derived
  given Schema[VectorContour]      = Schema.derived
  given Schema[VectorPath]         = Schema.derived
  given Schema[CutKind]            = Schema.derived
  given Schema[ContourSource]      = Schema.derived
  given Schema[BorderFill]         = Schema.derived
  given Schema[CutShape]           = Schema.derived
  given Schema[CutSpec]            = Schema.derived
  given Schema[Placement]          = Schema.derived
  given Schema[TextHAlign]         = Schema.derived
  given Schema[TextVAlign]         = Schema.derived
  given Schema[TextStyle]          = Schema.derived
  given Schema[ImageFit]           = Schema.derived
  given Schema[ImageFilter]        = Schema.derived
  given Schema[ImageCrop]          = Schema.derived
  given Schema[ShapeKind]          = Schema.derived
  given Schema[ClipartKind]        = Schema.derived
  given Schema[WeekStart]          = Schema.derived
  given Schema[HolidaySet]         = Schema.derived
  given Schema[CalendarSpec]       = Schema.derived
  given Schema[ElementContent]     = Schema.derived
  given Schema[DesignElement]      = Schema.derived
  given Schema[PageRole]           = Schema.derived
  given Schema[DesignPage]         = Schema.derived
  given Schema[BindingEdge]        = Schema.derived
  given Schema[BindingGuide]       = Schema.derived
  given Schema[DesignFormat]       = Schema.derived
  given Schema[PagePolicy]         = Schema.derived
  given Schema[DesignProductKind]  = Schema.derived
  given Schema[ProductBinding]     = Schema.derived
  given Schema[AssetStorage]       = Schema.derived
  given Schema[ImageAsset]         = Schema.derived
  given Schema[DesignDocument]     = Schema.derived

  given Schema[DesignStatus]      = Schema.derived
  given Schema[DesignProject]     = Schema.derived
  given Schema[DesignSummary]     = Schema.derived
  given Schema[DesignAssetRecord] = Schema.derived
  given Schema[DesignSnapshot]    = Schema.derived

  given Schema[ProductionProfileId]                                  = stringOpaque("ProductionProfileId")
  given Schema[ProductionOutputId]                                   = stringOpaque("ProductionOutputId")
  given Schema[RipProvider]                                          = Schema.derived
  given Schema[PdfStandard]                                          = Schema.derived
  given Schema[ColorProfile]                                         = Schema.derived
  given Schema[OutputPackaging]                                      = Schema.derived
  given Schema[CutRole]                                              = Schema.derived
  given Schema[SpecialInkRole]                                       = Schema.derived
  given Schema[CmykPreview]                                          = Schema.derived
  given Schema[SpotLayerSpec]                                        = Schema.derived
  given Schema[ProductionMarks]                                      = Schema.derived
  given cutRoleMap[V: Schema]: Schema[Map[CutRole, V]]               = keyedMap(_.toString)
  given specialInkRoleMap[V: Schema]: Schema[Map[SpecialInkRole, V]] = keyedMap(_.toString)
  given Schema[ProductionProfile]                                    = Schema.derived
  given Schema[ProductionFile]                                       = Schema.derived
  given Schema[ProductionOutputStatus]                               = Schema.derived
  given Schema[ProductionOutput]                                     = Schema.derived
  given Schema[DesignError]                                          = Schema.derived
