package mpbuilder.customers

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.customers.core.Customer
import mpbuilder.json.DomainCodecs.given
import mpbuilder.json.JsonSupport.derived

/** Exporter-only codecs for the `private[customers]` aggregate (no codec in `modules/json`), in the JsonSupport
  * wire conventions — the Rust `mp-demo-data` crate mirrors this derived shape.
  */
object RustFixtureCodecs:
  given customerCodec: JsonValueCodec[Customer]           = derived
  given customerListCodec: JsonValueCodec[List[Customer]] = derived

  def customersJson(customers: List[Customer]): String =
    com.github.plokhotnyuk.jsoniter_scala.core.writeToString(customers)
