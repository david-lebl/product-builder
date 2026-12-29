package mpbuilder.ui.shared.components

import mpbuilder.artwork.{UploadId, UploadPurpose}
import mpbuilder.identity.SessionToken
import mpbuilder.shared.Language
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.files.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.task.Loaders
import mpbuilder.ui.shared.files.*
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.testkit.Dom
import zio.*

object ArtworkUploadRetrySpec extends ZSpec:

  private val upload = UploadId("upl_" + "0" * 32).toOption.get
  private val file   = BrowserPickedFile.inMemory("poster.pdf", Array[Byte](1, 2, 3))

  /** What a file is uploaded for; both belong to the zone "main". */
  private enum Target derives CanEqual:
    case Plain, Design

  "A failed upload" - {
    "is repeated by Retry with the same file, for the target it was picked for" in {
      ZIO.scoped {
        for
          i18n    <- Languages.init(Language.En)
          loaders <- Loaders.make
          uploads <- FileUploads.make[String, Target](_ => "main")
          sent    <- Ref.make(List.empty[BrowserPickedFile])
          claimed <- Ref.make(List.empty[Target])
          transport = new UploadTransport:
            def upload(
                token: SessionToken,
                purpose: UploadPurpose,
                file: BrowserPickedFile,
                onProgress: TransferProgress => UIO[Unit]
            ): IO[UploadIssue, UploadId] =
              sent
                .updateAndGet(file :: _)
                .flatMap(all =>
                  if all.sizeIs == 1 then ZIO.fail(UploadIssue.Failed)
                  else ZIO.succeed(ArtworkUploadRetrySpec.upload)
                )
          _ <- uploads.run(loaders, transport)(ZIO.succeed(SessionToken.unsafe("token")))((job, _) =>
            claimed.update(job.target :: _)
          )
          given AppI18n[Language] = i18n
          zone                    = uploads.zone(Target.Plain)
          page  <- Dom.mount(ArtworkComponents.uploadStatus(zone))
          _     <- uploads.retry("main") *> loaders.settled
          none  <- sent.get
          _     <- uploads.pick(Target.Design, file) *> loaders.settled
          state <- Dom.current(zone.state)
          dismiss = page.find(".mp-artwork-upload-error .mp-alert-close")
          _     <- page.clickText(".mp-artwork-upload-error button", "Retry") *> loaders.settled
          after <- Dom.current(zone.state)
          files <- sent.get
          done  <- claimed.get
        yield
          assert(none.isEmpty)
          assert(state == UploadState.Failed(UploadIssue.Failed) && dismiss.isDefined)
          assert(after == UploadState.Done && page.find(".mp-artwork-upload-error").isEmpty)
          assert(files == List(file, file) && done == List(Target.Design))
      }
    }

    "offers Retry in Czech" in {
      for
        i18n <- Languages.init(Language.Cs)
        given AppI18n[Language] = i18n
        zone                    = UploadZone(
          com.raquo.laminar.api.L.Val(UploadState.Failed(UploadIssue.Failed)),
          com.raquo.laminar.api.L.Val(Some(file)),
          _ => ZIO.unit,
          ZIO.unit,
          ZIO.unit
        )
        html <- Dom.renderHtml(ArtworkComponents.uploadStatus(zone))
      yield assert(html.contains("Zkusit znovu") && !html.contains("‹"))
    }
  }
