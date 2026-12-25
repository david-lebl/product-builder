package mpbuilder.ordering

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.json.DomainCodecs.given
import mpbuilder.json.JsonSupport.{derived, given}
import mpbuilder.ordering.core.Order

/** Exporter-only codecs for the `private[ordering]` `Order` aggregate (no codec in `modules/json`), in the
  * JsonSupport wire conventions — the Rust `mp-demo-data` crate mirrors this derived shape.
  */
object RustFixtureCodecs:
  given orderCodec: JsonValueCodec[Order]           = derived
  given orderListCodec: JsonValueCodec[List[Order]] = derived

  def ordersJson(orders: List[Order]): String =
    com.github.plokhotnyuk.jsoniter_scala.core.writeToString(orders)
