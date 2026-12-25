package mpbuilder.kitcatalog

/** Sample choices the demos pick from. */
enum Paper(val key: String) derives CanEqual:
  case Matte    extends Paper("matte")
  case Gloss    extends Paper("gloss")
  case Uncoated extends Paper("uncoated")
  case Recycled extends Paper("recycled")

/** A row of the data table demo. */
final case class Product(id: Int, name: String, price: Int, active: Boolean)

object Samples:

  val products: List[Product] = List(
    Product(1, "Business cards", 390, active = true),
    Product(2, "Flyers A5", 1190, active = true),
    Product(3, "Posters A2", 2490, active = true),
    Product(4, "Roll-up banner", 3890, active = false),
    Product(5, "Stickers", 540, active = true),
    Product(6, "Brochures", 5200, active = false),
    Product(7, "Letterheads", 780, active = true)
  )
