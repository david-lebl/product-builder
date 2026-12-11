package mpbuilder.json

import io.circe.*
import io.circe.derivation.ConfiguredCodec
import mpbuilder.design.*
import mpbuilder.json.JsonSupport.*
import mpbuilder.json.JsonSupport.given
import mpbuilder.json.SharedCodecs.given
import mpbuilder.shared.*

/** Codecs for the `design` context: the Visual Editor document (browser IndexedDB, HTTP sync, JSONB rows)
  * and the project envelope.
  *
  * Evolution rule: new fields get a default value (old documents keep decoding); anything else bumps
  * `DesignDocument.formatVersion` and adds a migration step in [[DesignCodecs.decodeDocument]].
  */
object DesignCodecs:
  given Codec[ElementId]   = stringOpaque("ElementId")(ElementId(_))(_.value)
  given Codec[PageId]      = stringOpaque("PageId")(PageId(_))(_.value)
  given Codec[AssetId]     = stringOpaque("AssetId")(AssetId(_))(_.value)
  given Codec[DesignColor] = stringOpaque("DesignColor")(DesignColor.parse)(_.hex)

  given Codec[Fill]              = ConfiguredCodec.derived
  given Codec[StrokeDash]        = ConfiguredCodec.derived
  given Codec[Stroke]            = ConfiguredCodec.derived
  given Codec[Point]             = ConfiguredCodec.derived
  given Codec[PathSegment]       = ConfiguredCodec.derived
  given Codec[VectorContour]     = ConfiguredCodec.derived
  given Codec[VectorPath]        = ConfiguredCodec.derived
  given Codec[CutKind]           = ConfiguredCodec.derived
  given Codec[ContourSource]     = ConfiguredCodec.derived
  given Codec[BorderFill]        = ConfiguredCodec.derived
  given Codec[CutShape]          = ConfiguredCodec.derived
  given Codec[CutSpec]           = ConfiguredCodec.derived
  given Codec[Placement]         = ConfiguredCodec.derived
  given Codec[TextHAlign]        = ConfiguredCodec.derived
  given Codec[TextVAlign]        = ConfiguredCodec.derived
  given Codec[TextStyle]         = ConfiguredCodec.derived
  given Codec[ImageFit]          = ConfiguredCodec.derived
  given Codec[ImageFilter]       = ConfiguredCodec.derived
  given Codec[ImageCrop]         = ConfiguredCodec.derived
  given Codec[ShapeKind]         = ConfiguredCodec.derived
  given Codec[ClipartKind]       = ConfiguredCodec.derived
  given Codec[WeekStart]         = ConfiguredCodec.derived
  given Codec[HolidaySet]        = ConfiguredCodec.derived
  given Codec[CalendarSpec]      = ConfiguredCodec.derived
  given Codec[ElementContent]    = ConfiguredCodec.derived
  given Codec[DesignElement]     = ConfiguredCodec.derived
  given Codec[PageRole]          = ConfiguredCodec.derived
  given Codec[DesignPage]        = ConfiguredCodec.derived
  given Codec[BindingEdge]       = ConfiguredCodec.derived
  given Codec[BindingGuide]      = ConfiguredCodec.derived
  given Codec[DesignFormat]      = ConfiguredCodec.derived
  given Codec[PagePolicy]        = ConfiguredCodec.derived
  given Codec[DesignProductKind] = ConfiguredCodec.derived
  given Codec[ProductBinding]    = ConfiguredCodec.derived
  given Codec[AssetStorage]      = ConfiguredCodec.derived
  given Codec[ImageAsset]        = ConfiguredCodec.derived
  given Codec[DesignDocument]    = ConfiguredCodec.derived

  given Codec[DesignStatus]      = ConfiguredCodec.derived
  given Codec[DesignProject]     = ConfiguredCodec.derived
  given Codec[DesignSummary]     = ConfiguredCodec.derived
  given Codec[DesignAssetRecord] = ConfiguredCodec.derived
  given Codec[DesignSnapshot]    = ConfiguredCodec.derived

  given Codec[ProductionProfileId] = stringOpaque("ProductionProfileId")(ProductionProfileId(_))(_.value)
  given Codec[ProductionOutputId]  = stringOpaque("ProductionOutputId")(ProductionOutputId(_))(_.value)
  given Codec[RipProvider]         = ConfiguredCodec.derived
  given Codec[PdfStandard]         = ConfiguredCodec.derived
  given Codec[ColorProfile]        = ConfiguredCodec.derived
  given Codec[OutputPackaging]     = ConfiguredCodec.derived
  given Codec[CutRole]             = ConfiguredCodec.derived
  given Codec[SpecialInkRole]      = ConfiguredCodec.derived
  given Codec[CmykPreview]         = ConfiguredCodec.derived
  given Codec[SpotLayerSpec]       = ConfiguredCodec.derived
  given Codec[ProductionMarks]     = ConfiguredCodec.derived
  given cutRoleMap[V: Encoder: Decoder]: Codec[Map[CutRole, V]] =
    keyedMap("CutRole")(enumKey("CutRole", CutRole.values))(_.toString)
  given specialInkRoleMap[V: Encoder: Decoder]: Codec[Map[SpecialInkRole, V]] =
    keyedMap("SpecialInkRole")(enumKey("SpecialInkRole", SpecialInkRole.values))(_.toString)
  given Codec[ProductionProfile]      = ConfiguredCodec.derived
  given Codec[ProductionFileRole]     = ConfiguredCodec.derived
  given Codec[ProductionFile]         = ConfiguredCodec.derived
  given Codec[ProductionOutputStatus] = ConfiguredCodec.derived
  given Codec[ProductionOutput]       = ConfiguredCodec.derived
  given Codec[DesignError]            = ConfiguredCodec.derived

  def encodeDocument(doc: DesignDocument): String = toJson(doc)

  /** Decodes a stored document, applying format migrations, then the structural validation. */
  def decodeDocument(json: String): Either[String, DesignDocument] =
    fromJson[DesignDocument](json).flatMap { doc =>
      DesignValidation.validate(doc).toEither.left.map(_.toList.mkString("; "))
    }

  def encodeProject(project: DesignProject): String = toJson(project)

  def decodeProject(json: String): Either[String, DesignProject] =
    fromJson[DesignProject](json)
