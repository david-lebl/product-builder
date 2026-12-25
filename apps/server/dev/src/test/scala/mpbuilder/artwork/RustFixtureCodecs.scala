package mpbuilder.artwork

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.artwork.core.ArtworkSubmission
import mpbuilder.json.DomainCodecs.given
import mpbuilder.json.JsonSupport.{derived, given}

/** Exporter-only codecs for the `private[artwork]` `ArtworkSubmission` aggregate (no codec in `modules/json`), in the
  * JsonSupport wire conventions — the Rust `mp-demo-data` crate mirrors this derived shape.
  */
object RustFixtureCodecs:
  given submissionCodec: JsonValueCodec[ArtworkSubmission]           = derived
  given submissionListCodec: JsonValueCodec[List[ArtworkSubmission]] = derived

  def submissionsJson(submissions: List[ArtworkSubmission]): String =
    com.github.plokhotnyuk.jsoniter_scala.core.writeToString(submissions)

  /** Every stored file the submissions' revisions reference. */
  def storedFiles(submissions: List[ArtworkSubmission]): List[StoredFile] =
    submissions.flatMap(_.revisions.toList.flatMap(_.file.storedFiles)).distinct
