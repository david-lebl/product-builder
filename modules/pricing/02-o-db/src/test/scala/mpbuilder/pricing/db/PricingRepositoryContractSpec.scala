package mpbuilder.pricing
package db

import core.*
import kyo.*
import kyo.test.*
import mpbuilder.platform.PostgresTestSupport
import mpbuilder.pricing.memory.PricingMemory
import mpbuilder.pricing.sample.*
import mpbuilder.shared.*

class PricingRepositoryContractSpec extends Test[Any]:

  private final case class Repos(
      pricelists: PricelistRepository,
      agreements: CustomerAgreementRepository,
      promoCodes: PromoCodeRepository,
      costSheets: CostSheetRepository
  )

  private type Fresh = Repos < (Async & Scope & Abort[Throwable])

  private def inMemory: Fresh =
    for
      pl <- PricingMemory.pricelistRepository()
      ag <- PricingMemory.agreementRepository()
      pc <- PricingMemory.promoRepository()
      cs <- PricingMemory.costSheetRepository()
    yield Repos(pl, ag, pc, cs)

  private def postgres: Fresh =
    PostgresTestSupport.database(List(PricingDb.migrations)).map { db =>
      val r = PricingDb.repositories(db)
      Repos(r.pricelists, r.agreements, r.promoCodes, r.costSheets)
    }

  /** The decorators `PricingDb.service` uses: every write through them must be visible on the next read. */
  private def cachedPostgres: Fresh =
    for
      r  <- postgres
      pl <- CachedPricingRepositories.pricelists(r.pricelists)
      ag <- CachedPricingRepositories.agreements(r.agreements)
      cs <- CachedPricingRepositories.costSheets(r.costSheets)
    yield Repos(pl, ag, r.promoCodes, cs)

  private def contract(label: String, fresh: => Fresh): Unit =
    label - {
      "pricelists: one active per currency, missing currency fails" in {
        CallContext.asSystem("test") {
          for
            repo    <- fresh.map(_.pricelists)
            missing <- repo.findActive(Currency.USD).either
            _       <- repo.save(SamplePricelist.pricelistCzk)
            _       <- repo.save(SamplePricelist.pricelistCzkSheet)
            _       <- repo.save(SamplePricelist.pricelistUsd)
            czk     <- repo.findActive(Currency.CZK)
            all     <- repo.listAll
          yield {
            assert(missing.isLeft)
            assert(czk == SamplePricelist.pricelistCzkSheet)
            assert(all.size == 2)
          }
        }
      }

      "agreements: upsert by (target, currency), lookup by customer & tier, delete" in {
        CallContext.asSystem("test") {
          for
            repo <- fresh.map(_.agreements)
            _    <- Kyo.foreachDiscard(SampleAgreements.all)(repo.save)
            all  <- repo.listAll
            first = SampleAgreements.all.head
            _      <- repo.save(first.copy(globalDiscount = Some(Percentage.unsafe(BigDecimal(42)))))
            again  <- repo.listAll
            byCust <- Kyo.foreach(
              SampleAgreements.all.flatMap(a =>
                a.target match
                  case AgreementTarget.SpecificCustomer(c) => List((c, a.currency))
                  case _                                   => Nil
              )
            )((c, cur) => repo.findForCustomer(c, cur))
            byTier <- Kyo.foreach(
              SampleAgreements.all.flatMap(a =>
                a.target match
                  case AgreementTarget.TierDefault(t) => List((t, a.currency))
                  case _                              => Nil
              )
            )((t, cur) => repo.findForTier(t, cur))
            _     <- repo.delete(first.target, first.currency)
            after <- repo.listAll
          yield {
            assert(all.toSet == SampleAgreements.all.toSet)
            assert(again.size == all.size)
            assert(again.exists(_.globalDiscount.contains(Percentage.unsafe(BigDecimal(42)))))
            assert(byCust.forall(_.isDefined))
            assert(byTier.forall(_.isDefined))
            assert(after.size == all.size - 1)
          }
        }
      }

      "promo codes: every benefit kind and constraint round-trips" in {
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
        CallContext.asSystem("test") {
          for
            repo <- fresh.map(_.promoCodes)
            _    <- Kyo.foreachDiscard(promos)(repo.save)
            back <- Kyo.foreach(promos)(p => repo.findById(p.id))
          yield assert(back == promos.map(Some(_)))
        }
      }

      "promo codes: case-insensitive lookup, atomic usage increment, replace by id, delete" in {
        val promo = SamplePromoCodes.all.head
        CallContext.asSystem("test") {
          for
            repo   <- fresh.map(_.promoCodes)
            _      <- Kyo.foreachDiscard(SamplePromoCodes.all)(repo.save)
            byCode <- repo.findByCode("  " + promo.code.value.toLowerCase + " ")
            _      <- repo.incrementUsage(promo.id)
            _      <- repo.incrementUsage(promo.id)
            used   <- repo.findById(promo.id)
            renamed = promo.copy(code = NonEmptyString.unsafe("RENAMED-CODE"))
            _     <- repo.save(renamed)
            old   <- repo.findByCode(promo.code.value)
            newer <- repo.findByCode("renamed-code")
            _     <- repo.delete(promo.id)
            gone  <- repo.findById(promo.id)
            all   <- repo.listAll
          yield {
            assert(byCode.map(_.id).contains(promo.id))
            assert(used.map(_.constraints.currentUses).contains(promo.constraints.currentUses + 2))
            assert(old.isEmpty)
            assert(newer.map(_.id).contains(promo.id))
            assert(gone.isEmpty)
            assert(all.size == SamplePromoCodes.all.size - 1)
          }
        }
      }

      "cost sheets: one per currency" in {
        CallContext.asSystem("test") {
          for
            repo <- fresh.map(_.costSheets)
            _    <- repo.save(SampleCostSheets.costSheetUsd)
            _    <- repo.save(SampleCostSheets.costSheetCzk)
            usd  <- repo.findActive(Currency.USD)
            all  <- repo.listAll
          yield {
            assert(usd.contains(SampleCostSheets.costSheetUsd))
            assert(all.size == 2)
          }
        }
      }

    }

  "Pricing repository contract" - {
    contract("in-memory", inMemory)
    contract("postgres", postgres)
    contract("postgres (cached)", cachedPostgres)

    "cached pricing documents are read once and re-read only after a write" in {
      CallContext.asSystem("test") {
        for
          db <- PostgresTestSupport.database(List(PricingDb.migrations))
          r = PricingDb.repositories(db)
          _      <- r.pricelists.save(SamplePricelist.pricelistCzk)
          cached <- CachedPricingRepositories.pricelists(r.pricelists)
          first  <- cached.findActive(Currency.CZK)
          before <- Sync.defer(db.blockCount)
          _      <- Kyo.foreachDiscard(1 to 5)(_ => cached.findActive(Currency.CZK))
          hits   <- Sync.defer(db.blockCount - before)
          _      <- cached.save(SamplePricelist.pricelistCzkSheet)
          after  <- cached.findActive(Currency.CZK)
        yield {
          assert(first == SamplePricelist.pricelistCzk)
          assert(hits == 0L)
          assert(after == SamplePricelist.pricelistCzkSheet)
        }
      }
    }
  }
