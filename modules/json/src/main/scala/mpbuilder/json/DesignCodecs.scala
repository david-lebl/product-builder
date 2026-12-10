package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.*
import mpbuilder.design.*
import mpbuilder.json.JsonSupport.{*, given}
import mpbuilder.json.SharedCodecs.given
import mpbuilder.shared.*

/** JSON codecs for the `design` context: the Visual Editor document (browser IndexedDB, HTTP sync, JSONB rows)
  * and the project envelope.
  *
  * Evolution rule: new fields get a default value (old documents keep decoding); anything else bumps
  * `DesignDocument.formatVersion` and adds a migration step in [[DesignCodecs.decodeDocument]].
  */
object DesignCodecs:

  // Enums nested in other types: each needs its own codec (see JsonSupport).
  given JsonValueCodec[IssueSeverity] = derived
  given JsonValueCodec[IssueKind]     = derived
  given JsonValueCodec[ElementId]     = stringOpaque("ElementId")(ElementId(_))(_.value)
  given JsonValueCodec[PageId]        = stringOpaque("PageId")(PageId(_))(_.value)
  given JsonValueCodec[AssetId]       = stringOpaque("AssetId")(AssetId(_))(_.value)
  given JsonValueCodec[DesignColor]   = stringOpaque("DesignColor")(DesignColor.parse)(_.hex)

  given JsonValueCodec[ProductionFileRole] = enumByName("ProductionFileRole", ProductionFileRole.values)
  given JsonValueCodec[Fill]               = derived
  given JsonValueCodec[StrokeDash]         = derived
  given JsonValueCodec[Stroke]             = derived
  given JsonValueCodec[Point]              = derived
  given JsonValueCodec[PathSegment]        = derived
  given JsonValueCodec[VectorContour]      = derived
  given JsonValueCodec[VectorPath]         = derived
  given JsonValueCodec[CutKind]            = derived
  given JsonValueCodec[ContourSource]      = derived
  given JsonValueCodec[BorderFill]         = derived
  given JsonValueCodec[CutShape]           = derived
  given JsonValueCodec[CutSpec]            = derived
  given JsonValueCodec[Placement]          = derived
  given JsonValueCodec[TextHAlign]         = derived
  given JsonValueCodec[TextVAlign]         = derived
  given JsonValueCodec[TextStyle]          = derived
  given JsonValueCodec[ImageFit]           = derived
  given JsonValueCodec[ImageFilter]        = derived
  given JsonValueCodec[ImageCrop]          = derived
  given JsonValueCodec[ShapeKind]          = derived
  given JsonValueCodec[ClipartKind]        = derived
  given JsonValueCodec[WeekStart]          = derived
  given JsonValueCodec[HolidaySet]         = derived
  given JsonValueCodec[CalendarSpec]       = derived
  given JsonValueCodec[ElementContent]     = derived
  given JsonValueCodec[DesignElement]      = derived
  given JsonValueCodec[PageRole]           = derived
  given JsonValueCodec[DesignPage]         = derived
  given JsonValueCodec[BindingEdge]        = derived
  given JsonValueCodec[BindingGuide]       = derived
  given JsonValueCodec[DesignFormat]       = derived
  given JsonValueCodec[PagePolicy]         = derived
  given JsonValueCodec[DesignProductKind]  = derived
  given JsonValueCodec[ProductBinding]     = derived
  given JsonValueCodec[AssetStorage]       = derived
  given JsonValueCodec[ImageAsset]         = derived
  given JsonValueCodec[DesignDocument]     = derived

  given JsonValueCodec[DesignStatus]      = derived
  given JsonValueCodec[DesignProject]     = derived
  given JsonValueCodec[DesignSummary]     = derived
  given JsonValueCodec[DesignAssetRecord] = derived
  given JsonValueCodec[DesignSnapshot]    = derived

  given JsonValueCodec[ProductionProfileId]    = stringOpaque("ProductionProfileId")(ProductionProfileId(_))(_.value)
  given JsonValueCodec[ProductionOutputId]     = stringOpaque("ProductionOutputId")(ProductionOutputId(_))(_.value)
  given JsonValueCodec[RipProvider]            = derived
  given JsonValueCodec[PdfStandard]            = derived
  given JsonValueCodec[ColorProfile]           = derived
  given JsonValueCodec[OutputPackaging]        = derived
  given JsonValueCodec[CutRole]                = derived
  given JsonValueCodec[SpecialInkRole]         = derived
  given JsonValueCodec[CmykPreview]            = derived
  given JsonValueCodec[SpotLayerSpec]          = derived
  given JsonValueCodec[ProductionMarks]        = derived
  given JsonKeyCodec[CutRole]                  = enumKey("CutRole", CutRole.values)
  given JsonKeyCodec[SpecialInkRole]           = enumKey("SpecialInkRole", SpecialInkRole.values)
  given JsonValueCodec[ProductionProfile]      = derived
  given JsonValueCodec[ProductionFile]         = derived
  given JsonValueCodec[ProductionOutputStatus] = derived
  given JsonValueCodec[ProductionOutput]       = derived
  given JsonValueCodec[DesignError]            = derived

  def encodeDocument(doc: DesignDocument): String = JsonSupport.toJson(doc)

  /** Decodes a stored document, applying format migrations, then the structural validation. */
  def decodeDocument(json: String): Either[String, DesignDocument] =
    JsonSupport.fromJson[DesignDocument](json).flatMap { doc =>
      DesignValidation.validate(doc).toEither.left.map(_.toList.mkString("; "))
    }

  def encodeProject(project: DesignProject): String = JsonSupport.toJson(project)

  def decodeProject(json: String): Either[String, DesignProject] =
    JsonSupport.fromJson[DesignProject](json)
