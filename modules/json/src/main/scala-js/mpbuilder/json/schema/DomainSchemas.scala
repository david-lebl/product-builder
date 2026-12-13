package mpbuilder.json.schema

import sttp.tapir.Schema

/** Lightweight schemas on Scala.js: OpenAPI generation runs on the JVM only, so browser bundles
  * do not carry OpenAPI schema metadata.
  */
trait LowPriorityDomainSchemas:
  given anySchema[A]: Schema[A] = Schema.any[A]

object DomainSchemas extends LowPriorityDomainSchemas
