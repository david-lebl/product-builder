package mpbuilder.admin.views

import zio.*
import mpbuilder.admin.{AdminDomTest, TestFiles}
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.pricing.AgreementForm
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.customers.demo.SampleCustomers
import mpbuilder.identity.EmployeeRole
import mpbuilder.ordering.OrderStatus
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.shared.Effects.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

/** What the pages do with the tabs, menus and choices of the kit. */
object BackofficeControlsSpec extends ZSpec:
  import AdminDomTest.*

  private def withState[A](route: AdminRoute)(f: BackofficeState => ZIO[Scope, Any, A]): ZIO[Scope, Any, A] =
    for
      rt    <- SampleShowcaseRuntime.make()
      i18n  <- AdminTranslations.init(Language.En)
      state <- BackofficeState.init(rt.backoffice, i18n)(TestFiles.staff(rt.backoffice), TestFiles.links)
      _     <- state.login(EmailAddress.unsafe("admin@printshop.cz"), NonEmptyString.unsafe("staff1234"))
      _     <- state.navigate(route)
      res   <- f(state)
    yield res

  private def canBeHeld(status: OrderStatus): Boolean = status match
    case OrderStatus.Placed | OrderStatus.AwaitingPayment | OrderStatus.Confirmed | OrderStatus.Accepted => true
    case _                                                                                               => false

  extension (root: dom.Element)
    private def all(selector: String): List[dom.HTMLElement] =
      root.querySelectorAll(selector).toList.map(_.asInstanceOf[dom.HTMLElement])

    private def tab(name: String): dom.HTMLElement =
      root.all("[role=tab]").find(_.textContent.startsWith(name)).getOrElse(throw new AssertionError(s"no tab “$name”"))

    /** The text of the panel with the content of the active tab. */
    private def panel: String = root.all("[role=tabpanel]").map(_.textContent).mkString

    /** The native radio or checkbox of the choice called `name` in the group called `group`. */
    private def choice(group: String, name: String): dom.HTMLInputElement =
      root
        .all("[role=radiogroup], [role=group]")
        .filter { box =>
          val label = Option(box.getAttribute("aria-labelledby")).flatMap(id => Option(dom.document.getElementById(id)))
          label.map(_.textContent).orElse(Option(box.getAttribute("aria-label"))).exists(_.startsWith(group))
        }
        .flatMap(_.all("label"))
        .find(_.textContent.contains(name))
        .map(_.querySelector("input").asInstanceOf[dom.HTMLInputElement])
        .getOrElse(throw new AssertionError(s"no choice “$name” in “$group”"))

  "Tabs" - {
    "show their counts and content again when the page is opened a second time" in {
      withState(AdminRoute.StaffAndSettings) { state =>
        for
          page  <- StaffSettingsView.render(state)
          count <- state.deliverySettings.get.map(_.fold(0)(_.pickupLocations.size))
        yield
          HtmlSnapshot.mounted(page) { root =>
            assert(root.panel.contains("admin@printshop.cz"))
            root.tab("Pickup & Couriers").click()
            assert(root.tab("Pickup & Couriers").textContent.endsWith(count.toString))
            assert(root.panel.contains("Shop Pickup Locations") && !root.panel.contains("admin@printshop.cz"))
          }
          HtmlSnapshot.mounted(page) { root =>
            assert(root.tab("Pickup & Couriers").getAttribute("aria-selected") == "true")
            assert(root.panel.contains("Shop Pickup Locations"))
            root.tab("Staff Directory").click()
            assert(root.panel.contains("admin@printshop.cz"))
          }
      }
    }

    "of the catalog and the pricing page open their tables" in {
      withState(AdminRoute.Catalog) { state =>
        for
          catalog <- CatalogManagerView.render(state)
          pricing <- PricingManagerView.render(state)
        yield
          HtmlSnapshot.mounted(catalog) { root =>
            root.tab("Materials").click()
            assert(root.panel.contains("Materials & Substrates"))
          }
          HtmlSnapshot.mounted(catalog)(root => assert(root.panel.contains("Materials & Substrates")))
          HtmlSnapshot.mounted(pricing) { root =>
            root.tab("Promo Codes").click()
            assert(root.has(".mp-dt-table") && state.pricingFocusTab.now() == "promos")
          }
      }
    }
  }

  "The menu of an order" - {
    "asks before it puts the order on hold, and is closed then" in {
      withState(AdminRoute.Orders) { state =>
        for
          open <- state.orders.get.map(_.find(o => canBeHeld(o.status)).get.id)
          _    <- state.navigate(AdminRoute.OrderDetail(open))
          page <- OrderDetailView.render(state)
        yield HtmlSnapshot.mounted(page) { root =>
          assert(!root.has("[role=menu]"))
          root.clickButton("Actions")
          val items = root.all("[role=menuitem]")
          assert(items.map(_.textContent).exists(_.contains("Cancel")))
          items.find(_.textContent.contains("Hold")).foreach(_.click())
          assert(!root.has("[role=menu]"))
          assert(dom.document.body.textContent.contains("Hold reason"))
        }
      }
    }
  }

  "Choices" - {
    "the roles of a staff member are saved one by one" in {
      withState(AdminRoute.StaffAndSettings) { state =>
        for
          page   <- StaffSettingsView.render(state)
          before <- state.staffMembers.get
          member = before.find(_.roles.size == 1).get
          added  = EmployeeRole.values.find(r => !member.roles(r)).get
          _ <- ZIO.succeed(HtmlSnapshot.mounted(page) { root =>
            val box = root.choice(s"Roles: ${member.displayName.value}", added.toString)
            assert(!box.checked)
            box.click()
          })
          after <- state.staffMembers.get
        yield assert(after.find(_.employeeId == member.employeeId).exists(_.roles == member.roles + added))
      }
    }

    "a pricing tier waits for the confirmation" in {
      withState(AdminRoute.Customers) { state =>
        for
          _    <- state.openCustomer(SampleCustomers.printShopProId)
          tier <- state.customers.get.map(_.find(_.id == SampleCustomers.printShopProId).get.tier)
          next = CustomerTier.values.find(_ != tier).get
          page <- CustomerManagerView.render(state)
          _    <- ZIO.succeed(HtmlSnapshot.mounted(page) { root =>
            root.tab("Pricing & Terms").click()
            assert(root.choice("Pricing Tier", tier.toString).checked)
            root.choice("Pricing Tier", next.toString).click()
            assert(root.choice("Pricing Tier", next.toString).checked)
            assert(root.textContent.contains(s"Change tier from $tier to $next?"))
            assert(state.customers.now().find(_.id == SampleCustomers.printShopProId).exists(_.tier == tier))
            root.clickButton("Apply tier change")
          })
          saved <- state.customers.get.map(_.find(_.id == SampleCustomers.printShopProId).get.tier)
        yield assert(saved == next)
      }
    }

    "the mode of the agreement editor stays when what is typed is not valid" in {
      withState(AdminRoute.Pricing) { state =>
        val form   = AgreementForm(state, "agr-test")
        val editor = AgreementEditor(
          state,
          form,
          original = ZIO.succeed(None),
          submitLabel = state.i18n.t("adm-pri-agr-create"),
          onClose = ZIO.unit
        )
        ZIO.succeed(HtmlSnapshot.mounted(editor.ui) { root =>
          root.enter("agr-test-global", "200")
          root.choice("Editor mode", "JSON").click()
          assert(root.choice("Editor mode", "Form").checked && !root.choice("Editor mode", "JSON").checked)
          root.enter("agr-test-global", "5")
          root.choice("Editor mode", "JSON").click()
          assert(root.choice("Editor mode", "JSON").checked && root.has("textarea"))
        })
      }
    }

    "a demo account of the sign-in page fills both fields and stays chosen only with them" in {
      withState(AdminRoute.Dashboard) { state =>
        val session = AdminLoginView.Session(state)
        ZIO.succeed(HtmlSnapshot.mounted(AdminLoginView.view(state, session)) { root =>
          val radio = root.all("input[type=radio]").last.asInstanceOf[dom.HTMLInputElement]
          radio.click()
          assert(radio.checked && session.email.now().contains("@") && session.password.now().nonEmpty)
          session.email.edit("someone@else.cz")
          assert(!radio.checked)
        })
      }
    }
  }
end BackofficeControlsSpec
