package mpbuilder.pricing
package db

import core.*
import mpbuilder.testkit.OxSpec
import mpbuilder.platform.db.PostgresTestSupport
import mpbuilder.pricing.memory.PricingMemory
import mpbuilder.pricing.sample.*
import mpbuilder.shared.*
import ox.{Ox, supervised}

class PricingRepositoryContractSpec extends OxSpec:

  private final case class Repos(
      pricelists: PricelistRepository,
      agreements: CustomerAgreementRepository,
      promoCodes: PromoCodeRepository,
      costSheets: CostSheetRepository
  )

  private type Fresh = Ox ?=> Repos

  private def inMemory: Fresh =
    Repos(
      PricingMemory.pricelistRepository(),
      PricingMemory.agreementRepository(),
      PricingMemory.promoRepository(),
      PricingMemory.costSheetRepository()
    )

  private def postgres: Fresh =
    val db = PostgresTestSupport.database(List(PricingDb.migrations))
    val r  = PricingDb.repositories(db)
    Repos(r.pricelists, r.agreements, r.promoCodes, r.costSheets)

  /** The decorators `PricingDb.service` uses: every write through them must be visible on the next read. */
  private def cachedPostgres: Fresh =
    val r: Repos = postgres
    Repos(
      CachedPricingRepositories.pricelists(r.pricelists),
      CachedPricingRepositories.agreements(r.agreements),
      r.promoCodes,
      CachedPricingRepositories.costSheets(r.costSheets)
    )

  private def contract(label: String, make: Fresh): Unit =
    def fresh(using Ox): Repos = make
    label - {
      "pricelists: one active per currency, missing currency fails" in supervised {
        val repo    = fresh.pricelists
        val missing = repo.findActive(Currency.USD)
        repo.save(SamplePricelist.pricelistCzk)
        repo.save(SamplePricelist.pricelistCzkSheet)
        repo.save(SamplePricelist.pricelistUsd)
        val czk = repo.findActive(Currency.CZK).orDieAny
        val all = repo.listAll
        assert(missing.isLeft)
        assert(czk == SamplePricelist.pricelistCzkSheet)
        assert(all.size == 2)
      }

      "agreements: upsert by (target, currency), lookup by customer & tier, delete" in supervised {
        val repo = fresh.agreements
        SampleAgreements.all.foreach(repo.save)
        val all   = repo.listAll
        val first = SampleAgreements.all.head
        repo.save(first.copy(globalDiscount = Some(Percentage.unsafe(BigDecimal(42)))))
        val again  = repo.listAll
        val byCust = SampleAgreements.all
          .flatMap(a =>
            a.target match
              case AgreementTarget.SpecificCustomer(c) => List((c, a.currency))
              case _                                   => Nil
          )
          .map((c, cur) => repo.findForCustomer(c, cur))
        val byTier = SampleAgreements.all
          .flatMap(a =>
            a.target match
              case AgreementTarget.TierDefault(t) => List((t, a.currency))
              case _                              => Nil
          )
          .map((t, cur) => repo.findForTier(t, cur))
        repo.delete(first.target, first.currency)
        val after = repo.listAll
        assert(all.toSet == SampleAgreements.all.toSet)
        assert(again.size == all.size)
        assert(again.exists(_.globalDiscount.contains(Percentage.unsafe(BigDecimal(42)))))
        assert(byCust.forall(_.isDefined))
        assert(byTier.forall(_.isDefined))
        assert(after.size == all.size - 1)
      }

      "promo codes: every benefit kind and constraint round-trips" in supervised {
        val t0         = java.time.Instant.parse("2026-05-01T00:00:00Z")
        val restricted = PromoCode(
          DiscountCodeId.unsafe("promo-full"),
          NonEmptyString.unsafe("B2B-ONLY"),
          PromoBenefit.FixedAmountOff(Price(Money("250.00"), Currency.CZK)),
          PromoConstraints(
            validFrom = Some(t0),
            validUntil = Some(t0.plusSeconds(86400)),
            maxUses = Some(50),
            currentUses = 7,
            minimumOrderNet = Some(Money("1000")),
            allowedCategories = Set(CategoryId.unsafe("cat-flyers"), CategoryId.unsafe("cat-cards")),
            allowedSegments = Set(CustomerSegment.Business, CustomerSegment.Agency),
            allowedCustomerIds = Set(CustomerId.unsafe("cust-1"))
          ),
          isActive = false,
          createdAt = t0
        )
        val promos = restricted :: SamplePromoCodes.all
        val repo   = fresh.promoCodes
        promos.foreach(repo.save)
        val back = promos.map(p => repo.findById(p.id))
        assert(back == promos.map(Some(_)))
      }

      "promo codes: case-insensitive lookup, atomic usage increment, replace by id, delete" in supervised {
        val promo = SamplePromoCodes.all.head
        val repo  = fresh.promoCodes
        SamplePromoCodes.all.foreach(repo.save)
        val byCode = repo.findByCode("  " + promo.code.value.toLowerCase + " ")
        repo.incrementUsage(promo.id)
        repo.incrementUsage(promo.id)
        val used    = repo.findById(promo.id)
        val renamed = promo.copy(code = NonEmptyString.unsafe("RENAMED-CODE"))
        repo.save(renamed)
        val old   = repo.findByCode(promo.code.value)
        val newer = repo.findByCode("renamed-code")
        repo.delete(promo.id)
        val gone = repo.findById(promo.id)
        val all  = repo.listAll
        assert(byCode.map(_.id).contains(promo.id))
        assert(used.map(_.constraints.currentUses).contains(promo.constraints.currentUses + 2))
        assert(old.isEmpty)
        assert(newer.map(_.id).contains(promo.id))
        assert(gone.isEmpty)
        assert(all.size == SamplePromoCodes.all.size - 1)
      }

      "cost sheets: one per currency" in supervised {
        val repo = fresh.costSheets
        repo.save(SampleCostSheets.costSheetUsd)
        repo.save(SampleCostSheets.costSheetCzk)
        val usd = repo.findActive(Currency.USD)
        val all = repo.listAll
        assert(usd.contains(SampleCostSheets.costSheetUsd))
        assert(all.size == 2)
      }

    }

  "Pricing repository contract" - {
    contract("in-memory", inMemory)
    contract("postgres", postgres)
    contract("postgres (cached)", cachedPostgres)

    "cached pricing documents are read once and re-read only after a write" in supervised {
      val db = PostgresTestSupport.database(List(PricingDb.migrations))
      val r  = PricingDb.repositories(db)
      r.pricelists.save(SamplePricelist.pricelistCzk)
      val cached = CachedPricingRepositories.pricelists(r.pricelists)
      val first  = cached.findActive(Currency.CZK).orDieAny
      val before = db.blockCount
      (1 to 5).foreach { _ =>
        val _ = cached.findActive(Currency.CZK)
      }
      val hits = db.blockCount - before
      cached.save(SamplePricelist.pricelistCzkSheet)
      val after = cached.findActive(Currency.CZK).orDieAny
      assert(first == SamplePricelist.pricelistCzk)
      assert(hits == 0L)
      assert(after == SamplePricelist.pricelistCzkSheet)
    }
  }
