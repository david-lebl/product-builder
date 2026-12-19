package mpbuilder.ui.storefront

import mpbuilder.ui.files.{BlobLinks, FileSlicer, StorefrontClient, UploadTransport}

import scala.concurrent.ExecutionContext

/** File plumbing of the UI tests: in-process uploads of in-memory files and fake download links. */
object TestFiles:
  val links: BlobLinks = key => Some(s"/test-blobs/${key.value}")

  def storefront(client: StorefrontClient)(using ExecutionContext): UploadTransport =
    UploadTransport.ofStorefront(client, FileSlicer.inMemory)
