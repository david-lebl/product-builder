package mpbuilder.admin

import mpbuilder.admin.port.{BackofficeClient, BackofficeUploads}
import mpbuilder.storefront.StorefrontFacade
import mpbuilder.ui.files.{BlobLinks, FileSlicer, UploadTransport}

/** File plumbing of the JVM backoffice tests: in-process uploads of in-memory files and fake download links. */
object TestFiles:
  val links: BlobLinks = key => Some(s"/test-blobs/${key.value}")

  def storefront(client: StorefrontFacade): UploadTransport = UploadTransport.ofStorefront(client, FileSlicer.inMemory)

  def staff(client: BackofficeClient): UploadTransport = BackofficeUploads.inProcess(client, FileSlicer.inMemory)
