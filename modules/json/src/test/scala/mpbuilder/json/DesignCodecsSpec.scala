package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.testkit.*
import mpbuilder.design.*
import mpbuilder.json.DesignCodecs.given
import mpbuilder.json.JsonSupport.*
import mpbuilder.shared.*

class DesignCodecsSpec extends CESpec:

  "DesignCodecs" - {
    "every template document round-trips losslessly" in {
      DesignTemplates.all.foreach { t =>
        val doc  = DesignTemplates.instantiate(t, TemplateContext(Language.Cs, 2027))
        val json = DesignCodecs.encodeDocument(doc)
        assert(DesignCodecs.decodeDocument(json) == Right(doc), t.key)
      }
    }

    "projects with owners, statuses and assets round-trip" in {
      val asset = ImageAsset(
        AssetId.unsafe("sha-abc"),
        "photo.jpg",
        "image/jpeg",
        4000,
        3000,
        2_000_000L,
        Some("abc"),
        AssetStorage.Uploaded("designs/sha-abc")
      )
      val base =
        DesignTemplates.instantiate(DesignTemplates.find("poster-photo").get, TemplateContext(Language.En, 2027))
      val slot    = DesignOps.firstEmptySlot(base.pages.head).get
      val doc     = DesignOps.placeImage(DesignOps.addAsset(base, asset), base.pages.head.id, slot, asset.id)
      val now     = java.time.Instant.parse("2026-11-24T10:00:00Z")
      val project = DesignProject(
        DesignId.unsafe("design-1"),
        "Poster",
        Shopper.Customer(CustomerId.unsafe("c-1")),
        doc,
        7L,
        DesignStatus.Submitted(ArtworkId.unsafe("art-1"), now),
        now,
        now
      )
      assert(DesignCodecs.decodeProject(DesignCodecs.encodeProject(project)) == Right(project))
    }

    "production profiles and outputs round-trip losslessly" in {
      ProductionProfiles.all.foreach { profile =>
        val json = toJson(profile)
        assert(fromJson[ProductionProfile](json) == Right(profile), profile.id.value)
      }
      val now = java.time.Instant.parse("2026-12-08T12:00:00Z")
      val out = ProductionOutput(
        id = ProductionOutputId.unsafe("out-1"),
        snapshotId = DesignSnapshotId.unsafe("snap-1"),
        orderId = OrderId.unsafe("ord-1"),
        lineIndex = 0,
        componentKey = ComponentKey.Main,
        artworkId = ArtworkId.unsafe("art-1"),
        profileId = ProductionProfiles.SummaGoSignSplit.id,
        profileName = ProductionProfiles.SummaGoSignSplit.name,
        ripProvider = RipProvider.GoSign,
        packaging = OutputPackaging.SeparatePrintAndCut,
        status = ProductionOutputStatus.Ready,
        files = List(
          ProductionFile(
            ProductionFileRole.Print,
            NonEmptyString.unsafe("sticker-print.pdf"),
            BlobKey.unsafe("production/ord-1/out-1/print.pdf"),
            FileFormat.Pdf,
            ByteSize.fromBytes(1024),
            Sha256.digest("pdf".getBytes("UTF-8"))
          )
        ),
        requestedBy = Some(EmployeeId.unsafe("emp-1")),
        createdAt = now,
        completedAt = Some(now)
      )
      assert(fromJson[ProductionOutput](toJson(out)) == Right(out))
    }

    "missing defaulted fields decode (forward-compatible documents)" in {
      val doc  = DesignTemplates.instantiate(DesignTemplates.find("bc-classic").get, TemplateContext(Language.En, 2027))
      val json = DesignCodecs
        .encodeDocument(doc)
        .replaceAll(",?\"locked\":false", "")
        .replaceAll(",?\"opacity\":1(\\.0)?([,}])", "$2") // no lookahead: unsupported by Scala Native's regex
        .replace("{,", "{")
      assert(!json.contains("\"locked\""))
      assert(DesignCodecs.decodeDocument(json) == Right(doc))
    }

    "invalid colours and broken documents are rejected" in {
      val doc  = DesignTemplates.instantiate(DesignTemplates.find("bc-bold").get, TemplateContext(Language.En, 2027))
      val json = DesignCodecs.encodeDocument(doc)
      assert(DesignCodecs.decodeDocument(json.replace("#4f46e5", "purple")).isLeft)
      assert(DesignCodecs.decodeDocument("""{"formatVersion":1}""").isLeft)
    }

    "die-cut documents with cached cubic Bézier contours round-trip losslessly" in {
      val base = DesignTemplates.blank(TemplateContext(Language.En, 2027), DesignProductKind.Sticker)
      val path = CutGeometry.shapePath(CutShape.Heart, base.format.trimBox)
      val auto = CutShape.AutoContour(
        source = ContourSource.WholePage,
        offsetMm = 3.0,
        smoothingMm = 0.25,
        bridgeGapsMm = 2.0,
        includeHoles = false,
        cachedPath = path
      )
      val doc = DesignOps.setCutSpec(
        base,
        Some(CutSpec(CutKind.KissCut, auto, BorderFill.Solid(DesignColor.White), backingPaddingMm = 5.0))
      )
      val json = DesignCodecs.encodeDocument(doc)
      assert(DesignCodecs.decodeDocument(json) == Right(doc))
    }
  }
