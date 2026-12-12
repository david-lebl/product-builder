package mpbuilder.api

import sttp.tapir.Schema

/** On Scala.js the shared Tapir endpoints are only interpreted by the HTTP client, never for OpenAPI generation.
  * A single erased schema keeps the 270+ OpenAPI schema derivations out of the browser bundles while keeping every
  * endpoint definition 100% shared between backend and frontend.
  */
object ApiSchemas:
  given anySchema[A]: Schema[A] = Schema.any[A]
