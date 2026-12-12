package mpbuilder.ui.storefront

import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.storefront.StorefrontFacade
import mpbuilder.ui.files.{BlobLinks, FileSlicer, UploadTransport}

/** File plumbing of the JVM UI tests: in-process uploads of in-memory files and fake download links. */
object TestFiles:
  val links: BlobLinks = key => Some(s"/test-blobs/${key.value}")

  def storefront(client: StorefrontFacade): UploadTransport = UploadTransport.ofStorefront(client, FileSlicer.inMemory)
