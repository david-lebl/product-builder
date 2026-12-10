package mpbuilder.json

import zio.schema.*
import mpbuilder.design.*
import mpbuilder.json.JsonSupport.*
import mpbuilder.json.SharedCodecs.given
import mpbuilder.shared.*

/** Schemas for the `design` context: the Visual Editor document (browser IndexedDB, HTTP sync, JSONB rows)
  * and the project envelope.
  *
  * Evolution rule: new fields get a default value (old documents keep decoding); anything else bumps
  * `DesignDocument.formatVersion` and adds a migration step in [[DesignCodecs.decodeDocument]].
  */
object DesignCodecs:
  given Schema[ElementId]   = stringOpaque("ElementId")(ElementId(_))(_.value)
  given Schema[PageId]      = stringOpaque("PageId")(PageId(_))(_.value)
  given Schema[AssetId]     = stringOpaque("AssetId")(AssetId(_))(_.value)
  given Schema[DesignColor] = stringOpaque("DesignColor")(DesignColor.parse)(_.hex)

  given Schema[ProductionFileRole] = enumByName("ProductionFileRole", ProductionFileRole.values)
  given Schema[Fill]               = DeriveSchema.gen
  given Schema[StrokeDash]         = DeriveSchema.gen
  given Schema[Stroke]             = DeriveSchema.gen
  given Schema[Point]              = DeriveSchema.gen
  given Schema[PathSegment]        = DeriveSchema.gen
  given Schema[VectorContour]      = DeriveSchema.gen
  given Schema[VectorPath]         = DeriveSchema.gen
  given Schema[CutKind]            = DeriveSchema.gen
  given Schema[ContourSource]      = DeriveSchema.gen
  given Schema[BorderFill]         = DeriveSchema.gen
  given Schema[CutShape]           = DeriveSchema.gen
  given Schema[CutSpec]            = DeriveSchema.gen
  given Schema[Placement]          = DeriveSchema.gen
  given Schema[TextHAlign]         = DeriveSchema.gen
  given Schema[TextVAlign]         = DeriveSchema.gen
  given Schema[TextStyle]          = DeriveSchema.gen
  given Schema[ImageFit]           = DeriveSchema.gen
  given Schema[ImageFilter]        = DeriveSchema.gen
  given Schema[ImageCrop]          = DeriveSchema.gen
  given Schema[ShapeKind]          = DeriveSchema.gen
  given Schema[ClipartKind]        = DeriveSchema.gen
  given Schema[WeekStart]          = DeriveSchema.gen
  given Schema[HolidaySet]         = DeriveSchema.gen
  given Schema[CalendarSpec]       = DeriveSchema.gen
  given Schema[ElementContent]     = DeriveSchema.gen
  given Schema[DesignElement]      = DeriveSchema.gen
  given Schema[PageRole]           = DeriveSchema.gen
  given Schema[DesignPage]         = DeriveSchema.gen
  given Schema[BindingEdge]        = DeriveSchema.gen
  given Schema[BindingGuide]       = DeriveSchema.gen
  given Schema[DesignFormat]       = DeriveSchema.gen
  given Schema[PagePolicy]         = DeriveSchema.gen
  given Schema[DesignProductKind]  = DeriveSchema.gen
  given Schema[ProductBinding]     = DeriveSchema.gen
  given Schema[AssetStorage]       = DeriveSchema.gen
  given Schema[ImageAsset]         = DeriveSchema.gen
  given Schema[DesignDocument]     = DeriveSchema.gen

  given Schema[DesignStatus]      = DeriveSchema.gen
  given Schema[DesignProject]     = DeriveSchema.gen
  given Schema[DesignSummary]     = DeriveSchema.gen
  given Schema[DesignAssetRecord] = DeriveSchema.gen
  given Schema[DesignSnapshot]    = DeriveSchema.gen

  given Schema[ProductionProfileId] = stringOpaque("ProductionProfileId")(ProductionProfileId(_))(_.value)
  given Schema[ProductionOutputId]  = stringOpaque("ProductionOutputId")(ProductionOutputId(_))(_.value)
  given Schema[RipProvider]         = DeriveSchema.gen
  given Schema[PdfStandard]         = DeriveSchema.gen
  given Schema[ColorProfile]        = DeriveSchema.gen
  given Schema[OutputPackaging]     = DeriveSchema.gen
  given Schema[CutRole]             = DeriveSchema.gen
  given Schema[SpecialInkRole]      = DeriveSchema.gen
  given Schema[CmykPreview]         = DeriveSchema.gen
  given Schema[SpotLayerSpec]       = DeriveSchema.gen
  given Schema[ProductionMarks]     = DeriveSchema.gen
  given cutRoleMap[V: Schema]: Schema[Map[CutRole, V]] =
    keyedMap("CutRole")(enumKey("CutRole", CutRole.values))(_.toString)
  given specialInkRoleMap[V: Schema]: Schema[Map[SpecialInkRole, V]] =
    keyedMap("SpecialInkRole")(enumKey("SpecialInkRole", SpecialInkRole.values))(_.toString)
  given Schema[ProductionProfile]      = DeriveSchema.gen
  given Schema[ProductionFile]         = DeriveSchema.gen
  given Schema[ProductionOutputStatus] = DeriveSchema.gen
  given Schema[ProductionOutput]       = DeriveSchema.gen
  given Schema[DesignError]            = DeriveSchema.gen

  def encodeDocument(doc: DesignDocument): String = JsonSupport.toJson(doc)

  /** Decodes a stored document, applying format migrations, then the structural validation. */
  def decodeDocument(json: String): Either[String, DesignDocument] =
    JsonSupport.fromJson[DesignDocument](json).flatMap { doc =>
      DesignValidation.validate(doc).toEither.left.map(_.toList.mkString("; "))
    }

  def encodeProject(project: DesignProject): String = JsonSupport.toJson(project)

  def decodeProject(json: String): Either[String, DesignProject] =
    JsonSupport.fromJson[DesignProject](json)
