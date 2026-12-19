package mpbuilder.admin

import mpbuilder.ui.files.{BackofficeClient, BlobLinks, FileSlicer, StorefrontClient, UploadTransport}

import scala.concurrent.ExecutionContext

/** File plumbing of the backoffice UI tests: in-process uploads of in-memory files and fake download links. */
object TestFiles:
  val links: BlobLinks = key => Some(s"/test-blobs/${key.value}")

  def storefront(client: StorefrontClient)(using ExecutionContext): UploadTransport =
    UploadTransport.ofStorefront(client, FileSlicer.inMemory)

  def staff(client: BackofficeClient)(using ExecutionContext): UploadTransport =
    UploadTransport.ofBackoffice(client, FileSlicer.inMemory)
