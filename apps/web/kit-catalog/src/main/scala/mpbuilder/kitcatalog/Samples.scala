package mpbuilder.kitcatalog

import mpbuilder.ui.kit.components.Icons.Icon

/** Sample choices the demos pick from. */
enum Paper(val key: String) derives CanEqual:
  case Matte    extends Paper("matte")
  case Gloss    extends Paper("gloss")
  case Uncoated extends Paper("uncoated")
  case Recycled extends Paper("recycled")

enum Delivery(val key: String, val icon: Icon) derives CanEqual:
  case Pickup  extends Delivery("pickup", Icon.Store)
  case Courier extends Delivery("courier", Icon.Truck)
  case Express extends Delivery("express", Icon.Zap)

enum Region(val key: String) derives CanEqual:
  case Bohemia extends Region("bohemia")
  case Moravia extends Region("moravia")

final case class City(name: String, region: Region)

enum ProductLabel(val key: String) derives CanEqual:
  case Offset  extends ProductLabel("offset")
  case Digital extends ProductLabel("digital")
  case Large   extends ProductLabel("large")
  case Eco     extends ProductLabel("eco")
  case Promo   extends ProductLabel("promo")
  case Textile extends ProductLabel("textile")

/** A row of the data table demo. */
final case class Product(id: Int, name: String, price: Int, active: Boolean)

object Samples:

  val cities: List[City] = List(
    City("Praha", Region.Bohemia),
    City("Plzeň", Region.Bohemia),
    City("Liberec", Region.Bohemia),
    City("Brno", Region.Moravia),
    City("Ostrava", Region.Moravia),
    City("Olomouc", Region.Moravia)
  )

  val products: List[Product] = List(
    Product(1, "Business cards", 390, active = true),
    Product(2, "Flyers A5", 1190, active = true),
    Product(3, "Posters A2", 2490, active = true),
    Product(4, "Roll-up banner", 3890, active = false),
    Product(5, "Stickers", 540, active = true),
    Product(6, "Brochures", 5200, active = false),
    Product(7, "Letterheads", 780, active = true)
  )
