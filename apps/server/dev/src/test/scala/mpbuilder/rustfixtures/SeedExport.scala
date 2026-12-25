package mpbuilder.rustfixtures

import com.github.plokhotnyuk.jsoniter_scala.core.{writeToString, JsonValueCodec}
import mpbuilder.artwork.RustFixtureCodecs as ArtworkCodecsX
import mpbuilder.artwork.demo.SampleArtworks
import mpbuilder.catalog.sample.{SampleCatalog, SampleRules}
import mpbuilder.customers.RustFixtureCodecs as CustomerCodecsX
import mpbuilder.customers.RegisteredCompany
import mpbuilder.customers.demo.{SampleCompanyRegistry, SampleCustomers}
import mpbuilder.identity.{Principal, RegisterPasswordCmd}
import mpbuilder.identity.demo.SampleIdentity
import mpbuilder.json.DomainCodecs.given
import mpbuilder.json.JsonSupport.derived
import mpbuilder.manufacturing.{Employee, Machine, SpeedAvailabilityPolicy, WorkingHours}
import mpbuilder.manufacturing.demo.SampleManufacturing
import mpbuilder.manufacturing.sample.SampleSpeedPolicies
import mpbuilder.ordering.{BankAccountConfig, CourierServiceOption, ShopPickupLocation}
import mpbuilder.ordering.RustFixtureCodecs as OrderingCodecsX
import mpbuilder.ordering.demo.{SampleDeliveryCatalog, SampleSeedOrders}
import mpbuilder.pricing.{CustomerPriceAgreement, Pricelist, ProductionCostSheet, PromoCode}
import mpbuilder.pricing.sample.{SampleAgreements, SampleCostSheets, SamplePricelist, SamplePromoCodes}
import mpbuilder.customers.CustomerView
import mpbuilder.shared.*
import zio.*

import java.nio.file.Path

/** Codecs the exporter derives for seed / demo types that have none in `modules/json` (JsonSupport conventions). */
object ExportCodecs:
  given speedPolicyCodec: JsonValueCodec[SpeedAvailabilityPolicy]               = derived
  given speedPolicyListCodec: JsonValueCodec[List[SpeedAvailabilityPolicy]]     = derived
  given employeeCodec: JsonValueCodec[Employee]                                 = derived
  given employeeListCodec: JsonValueCodec[List[Employee]]                       = derived
  given machineCodec: JsonValueCodec[Machine]                                   = derived
  given machineListCodec: JsonValueCodec[List[Machine]]                         = derived
  given workingHoursCodec: JsonValueCodec[WorkingHours]                         = derived
  given registerPasswordCmdCodec: JsonValueCodec[RegisterPasswordCmd]           = derived
  given registerPasswordCmdListCodec: JsonValueCodec[List[RegisterPasswordCmd]] = derived

  given pricelistListCodec: JsonValueCodec[List[Pricelist]]                      = derived
  given agreementListCodec: JsonValueCodec[List[CustomerPriceAgreement]]         = derived
  given promoListCodec: JsonValueCodec[List[PromoCode]]                          = derived
  given costSheetListCodec: JsonValueCodec[List[ProductionCostSheet]]            = derived
  given companyListCodec: JsonValueCodec[List[RegisteredCompany]]                = derived
  given customerViewListCodec: JsonValueCodec[List[CustomerView]]                = derived
  given pickupListCodec: JsonValueCodec[List[ShopPickupLocation]]                = derived
  given couriersCodec: JsonValueCodec[Map[Currency, List[CourierServiceOption]]] = derived
  given banksCodec: JsonValueCodec[Map[Currency, BankAccountConfig]]             = derived

import ExportCodecs.given

/** `rust/crates/seed/data/`: the catalog & pricing bootstrap (`apps/runtime/seed`) every runtime seeds. */
object SeedExport:

  def json[A](value: A)(using JsonValueCodec[A]): String = Golden.pretty(writeToString(value)) + "\n"

  def write(dir: Path): UIO[Unit] = ZIO.succeed {
    Golden.write(dir.resolve("catalog.json"), json(SampleCatalog.catalog))
    Golden.write(dir.resolve("ruleset.json"), json(SampleRules.ruleset))
    // `SamplePricelist.defaultPricelists(useSheetCzk).values.toList`, in that order (what the adapters receive).
    Golden.write(
      dir.resolve("pricelists-sheet-czk.json"),
      json(SamplePricelist.defaultPricelists(useSheetCzk = true).values.toList)
    )
    Golden.write(
      dir.resolve("pricelists-unit-czk.json"),
      json(SamplePricelist.defaultPricelists(useSheetCzk = false).values.toList)
    )
    Golden.write(dir.resolve("agreements.json"), json(SampleAgreements.all))
    Golden.write(dir.resolve("promo-codes.json"), json(SamplePromoCodes.all))
    Golden.write(
      dir.resolve("cost-sheets.json"),
      json(List(SampleCostSheets.costSheetUsd, SampleCostSheets.costSheetCzk))
    )
    Golden.write(dir.resolve("speed-policies.json"), json(SampleSpeedPolicies.all))
  }

/** `rust/crates/demo-data/data/`: the demo fixtures (`apps/runtime/demo-data`) of the demo runtimes. */
object DemoExport:
  import SeedExport.json

  def write(dir: Path): ZIO[Any, Any, Unit] =
    for
      _ <- ZIO.succeed {
        Golden.write(
          dir.resolve("customers.json"),
          Golden.pretty(CustomerCodecsX.customersJson(SampleCustomers.all)) + "\n"
        )
        Golden.write(dir.resolve("customer-views.json"), json(SampleCustomers.allViews))
        Golden.write(dir.resolve("company-registry.json"), json(SampleCompanyRegistry.companies))
        Golden.write(dir.resolve("company-registry-prospects.json"), json(SampleCompanyRegistry.prospects))
        // `SampleIdentity.registerDemoCredentials`: these commands, in this order (customers, then staff).
        val customerCmds = SampleIdentity.demoCustomerLogins.map { case (cid, name, email) =>
          RegisterPasswordCmd(
            Principal.Customer(cid, NonEmptyString.unsafe(name), email),
            email,
            SampleIdentity.demoCustomerPassword
          )
        }
        val staffCmds =
          SampleIdentity.demoStaff.map(emp => RegisterPasswordCmd(emp, emp.email, SampleIdentity.demoEmployeePassword))
        Golden.write(dir.resolve("demo-credentials.json"), json(customerCmds ++ staffCmds))
        Golden.write(dir.resolve("employees.json"), json(SampleManufacturing.employees))
        Golden.write(dir.resolve("machines.json"), json(SampleManufacturing.machines))
        Golden.write(dir.resolve("working-hours.json"), json(SampleManufacturing.workingHours))
        Golden.write(dir.resolve("pickup-locations.json"), json(SampleDeliveryCatalog.pickupLocations))
        Golden.write(dir.resolve("couriers-by-currency.json"), json(SampleDeliveryCatalog.courierOptionsByCurrency))
        Golden.write(dir.resolve("bank-accounts.json"), json(SampleDeliveryCatalog.bankAccounts))
        Golden.write(
          dir.resolve("orders.json"),
          Golden.pretty(OrderingCodecsX.ordersJson(SampleSeedOrders.initialOrders)) + "\n"
        )
        Golden.write(
          dir.resolve("artwork-submissions.json"),
          Golden.pretty(ArtworkCodecsX.submissionsJson(SampleArtworks.submissions)) + "\n"
        )
      }
      // The files `SampleArtworks.seedFiles` puts into the blob store, under their keys.
      blobs <- BlobStorage.inMemory
      _     <- SampleArtworks.seedFiles(blobs)
      files = ArtworkCodecsX.storedFiles(SampleArtworks.submissions)
      manifest <- ZIO.foreach(files) { f =>
        blobs.open(f.key).someOrFail(new IllegalStateException(s"missing ${f.key.value}")).flatMap { c =>
          BlobStorage.collect(c.body).map { bytes =>
            Golden.writeBytes(dir.resolve("artwork-files").resolve(f.key.value), bytes)
            s"""{"key":${Golden.str(f.key.value)},"contentType":${Golden.str(
                c.info.contentType.value
              )},"size":${bytes.length},"sha256":${Golden
                .str(Sha256.digest(bytes).value)},"path":${Golden.str("artwork-files/" + f.key.value)}}"""
          }
        }
      }
      _ <- ZIO.succeed(
        Golden.write(dir.resolve("artwork-files.json"), Golden.pretty(manifest.mkString("[", ",", "]")) + "\n")
      )
    yield ()
