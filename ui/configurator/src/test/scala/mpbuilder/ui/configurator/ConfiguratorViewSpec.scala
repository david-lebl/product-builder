package mpbuilder.ui.configurator

import org.scalajs.dom
import zio.*
import mpbuilder.catalog.{ProductCatalog, ProductDimensions}
import mpbuilder.identity.SessionToken
import mpbuilder.ordering.OrderLineId
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.configurator.i18n.ConfiguratorTranslations
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.testkit.Dom

object ConfiguratorViewSpec extends ZSpec:

  private val Flyers = CategoryId.unsafe("cat-flyers")
  private val Swap   = ".mp-cfg-swap"
  private val Reset  = ".mp-cfg-reset"

  /** The configurator on the flyers' first preset, mounted. */
  private def withFlyers[A](f: (ConfiguratorController, Dom.Page) => ZIO[Scope, Any, A]): ZIO[Scope, Any, A] =
    for
      client   <- SampleShowcaseRuntime.make().map(_.storefront)
      catalog  <- client.getCatalog
      i18n     <- Languages.init(Language.En, ConfiguratorTranslations.bundles)
      currency <- VarRef.make(Currency.CZK)
      session  <- VarRef.make(Option.empty[SessionToken])
      ctrl     <- ConfiguratorController.init(client, catalog, i18n, currency.signal, session.signal, Some(Flyers))
      _        <- ctrl.settled
      page     <- Dom.mount(ConfiguratorView.render(ctrl, ConfiguratorHost.Calculator(None, (_, _) => ZIO.unit)))
      out      <- f(ctrl, page)
    yield out

  private def size(width: Int, height: Int): ProductDimensions =
    ProductDimensions.Flat2D(Dimension2D(PositiveMm.unsafe(width), PositiveMm.unsafe(height)))

  private def dimensions(ctrl: ConfiguratorController): UIO[ProductDimensions] =
    ctrl.draft.get.map(_.specs.dimensions)

  private def isDisabled(page: Dom.Page, selector: String): Boolean = page.get(selector).hasAttribute("disabled")

  private def fieldText(page: Dom.Page, id: String): String =
    page.get(s"#$id").asInstanceOf[dom.HTMLInputElement].value

  "The swap button" - {
    "exchanges width and height, and drops a text the field did not accept" in {
      withFlyers { (ctrl, page) =>
        for
          _       <- ctrl.updateSpecs(_.copy(dimensions = size(120, 77)))
          _       <- page.fill("#mp-cfg-width", "0")
          _       <- page.click(Swap)
          swapped <- dimensions(ctrl)
        yield
          assert(swapped == size(77, 120))
          assert(fieldText(page, "mp-cfg-width") == "77" && fieldText(page, "mp-cfg-height") == "120")
      }
    }

    "has nothing to do for a square, and is missing where the product has no two sides" in {
      withFlyers { (ctrl, page) =>
        for
          _        <- ctrl.updateSpecs(_.copy(dimensions = size(120, 77)))
          enabled  <- ZIO.succeed(!isDisabled(page, Swap))
          _        <- ctrl.updateSpecs(_.copy(dimensions = size(100, 100)))
          disabled <- ZIO.succeed(isDisabled(page, Swap))
          _        <- ctrl.updateSpecs(_.copy(dimensions = ProductDimensions.Circular(PositiveMm.unsafe(50))))
        yield assert(enabled && disabled && page.find(Swap).isEmpty)
      }
    }
  }

  "The reset button" - {
    "shows once an option differs from the preset and brings the preset back" in {
      withFlyers { (ctrl, page) =>
        for
          preset <- ctrl.draft.get
          before <- ZIO.succeed(page.find(Reset).isEmpty)
          _      <- page.fill("#mp-cfg-quantity", "333")
          label  <- ZIO.succeed(page.get(Reset).textContent)
          edited <- ctrl.hasUserEdits
          _      <- page.click(Reset)
          after  <- ctrl.draft.get
          left   <- ctrl.hasUserEdits
        yield
          assert(preset.activePresetId.isDefined && before)
          assert(edited && label.contains("Reset to preset"))
          assert(after == preset && !left && page.find(Reset).isEmpty)
          assert(fieldText(page, "mp-cfg-quantity") == preset.specs.quantity.value.toString)
      }
    }

    "takes a re-opened cart line back to how it was saved, not to the category's defaults" in {
      withFlyers { (ctrl, page) =>
        for
          draft <- ctrl.draft.get
          cmd   <- ctrl.buildConfigureCmd(draft.copy(specs = draft.specs.copy(quantity = Quantity.unsafe(777))))
          line = OrderLineId.unsafe("line-1")
          mode = CartLineMode.Edit(line, CartLineReturn.CartDrawer)
          _ <- ctrl.loadCartLine(
            CartLineConfiguration(line, cmd, draft.speed, Quantity.one, Map.empty, Some("Mind the fold")),
            mode
          )
          pristine <- ZIO.succeed(page.find(Reset).isEmpty)
          _        <- page.fill("#mp-cfg-quantity", "10")
          label    <- ZIO.succeed(page.get(Reset).textContent)
          _        <- page.click(Reset)
          after    <- ctrl.draft.get
          note     <- ctrl.productionNote.get
          kept     <- ctrl.lineMode.get
        yield
          assert(pristine && label.contains("Undo my changes"))
          assert(after.specs.quantity.value == 777)
          assert(note == "Mind the fold" && kept.contains(mode))
      }
    }

    "never brings back a material the catalog has withdrawn meanwhile" in {
      withFlyers { (ctrl, page) =>
        for
          catalog <- ctrl.catalogRef.get
          preset  <- ctrl.draft.get
          gone = preset.components.head.materialId
          _ <- page.fill("#mp-cfg-quantity", "333")
          _ <- ctrl.updateCatalog(withdraw(catalog, gone))
          _ <- page.click(Reset)
          d <- ctrl.draft.get
        yield
          assert(d.specs.quantity == preset.specs.quantity)
          assert(d.components.head.materialId != gone)
      }
    }
  }

  private def withdraw(catalog: ProductCatalog, id: MaterialId): ProductCatalog =
    catalog.copy(materials = catalog.materials.updatedWith(id)(_.map(_.copy(enabled = false))))
end ConfiguratorViewSpec
