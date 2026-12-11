package mpbuilder.storefront

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import java.math.MathContext

/** Outbound port providing currency exchange rates to the Storefront BFF.
  *
  * Ships with `ExchangeRateProvider.hardcoded` (fixed CZK ↔ EUR rate) and can be
  * backed by an external adapter (e.g. ČNB, ECB, or database-backed rates) in the future.
  */
trait ExchangeRateProvider:
  /** Returns the multiplier converting 1 unit of `from` into `to`. */
  def rate(from: Currency, to: Currency): EitherT[IO, StorefrontError, BigDecimal]

object ExchangeRateProvider:
  /** Default hardcoded exchange rate: 1 EUR = 25.00 CZK. */
  val defaultCzkPerEur: BigDecimal = BigDecimal("25.00")

  /** Simple hardcoded adapter for CZK ↔ EUR conversion. */
  def hardcoded(czkPerEur: BigDecimal = defaultCzkPerEur): ExchangeRateProvider =
    new ExchangeRateProvider:
      private val eurPerCzk: BigDecimal =
        BigDecimal(BigDecimal(1).bigDecimal.divide(czkPerEur.bigDecimal, MathContext.DECIMAL128))

      override def rate(from: Currency, to: Currency): EitherT[IO, StorefrontError, BigDecimal] =
        (from, to) match
          case (a, b) if a == b             => Effects.pure(BigDecimal(1))
          case (Currency.CZK, Currency.EUR) => Effects.pure(eurPerCzk)
          case (Currency.EUR, Currency.CZK) => Effects.pure(czkPerEur)
          case _                            => Effects.fail(StorefrontError.UnsupportedCurrencyConversion(from, to))

/** Storefront-layer currency conversion service backed by an `ExchangeRateProvider` adapter. */
final class CurrencyConversionService(provider: ExchangeRateProvider):

  def getExchangeRate(from: Currency, to: Currency): EitherT[IO, StorefrontError, ExchangeRateQuote] =
    provider.rate(from, to).map(r => ExchangeRateQuote(from, to, r))

  def convertMoney(amount: Money, from: Currency, to: Currency): EitherT[IO, StorefrontError, Price] =
    if from == to then Effects.pure(Price(amount.rounded, to))
    else provider.rate(from, to).map(r => Price((amount * r).rounded, to))

  def convertQuoteResult(
      result: ProductBuilderQuoteResult,
      targetCurrency: Currency
  ): EitherT[IO, StorefrontError, ProductBuilderQuoteResult] =
    val sourceCurrency = result.pricing.effectiveQuote.currency
    if sourceCurrency == targetCurrency then Effects.pure(result)
    else
      provider.rate(sourceCurrency, targetCurrency).map { rate =>
        def conv(m: Money): Money = (m * rate).rounded

        def convChargeLine(l: ChargeLine): ChargeLine =
          l.copy(unitPrice = conv(l.unitPrice), total = conv(l.total))

        def convQuote(q: PriceQuote): PriceQuote =
          val net   = conv(q.netTotal)
          val taxA  = q.tax.rate.taxOnNet(net)
          val gross = (net + taxA).rounded
          q.copy(
            currency = targetCurrency,
            componentQuotes = q.componentQuotes.map { cq =>
              cq.copy(
                materialLine = convChargeLine(cq.materialLine),
                cuttingLine = cq.cuttingLine.map(convChargeLine),
                inkLine = cq.inkLine.map(convChargeLine),
                finishLines = cq.finishLines.map(convChargeLine)
              )
            },
            orderCharges = q.orderCharges.map(convChargeLine),
            variableSubtotalNet = conv(q.variableSubtotalNet),
            discountedSubtotalNet = conv(q.discountedSubtotalNet),
            speedAdjustment = q.speedAdjustment.map(convChargeLine),
            setupFees = q.setupFees.map(convChargeLine),
            minimumAdjustment = q.minimumAdjustment.map(convChargeLine),
            promoDiscount = q.promoDiscount.map(convChargeLine),
            tax = TaxSummary(q.tax.rate, net, taxA, gross),
            netTotal = net,
            grossTotal = gross
          )

        val effConv    = convQuote(result.pricing.effectiveQuote)
        val walkInConv = result.pricing.walkInBaseQuote.map(convQuote)
        val savingsNet = walkInConv
          .map(w => (w.netTotal - effConv.netTotal).rounded)
          .orElse(result.pricing.savingsNet.map(conv))

        result.copy(
          pricing = result.pricing.copy(
            effectiveQuote = effConv,
            walkInBaseQuote = walkInConv,
            savingsNet = savingsNet
          ),
          localizedBreakdown = result.localizedBreakdown.map { l =>
            l.copy(unitPrice = conv(l.unitPrice), total = conv(l.total))
          }
        )
      }

  def convertPriceMatrix(
      matrix: PriceMatrix,
      targetCurrency: Currency
  ): EitherT[IO, StorefrontError, PriceMatrix] =
    if matrix.currency == targetCurrency then Effects.pure(matrix)
    else
      provider.rate(matrix.currency, targetCurrency).map { rate =>
        def conv(m: Money): Money = (m * rate).rounded
        matrix.copy(
          currency = targetCurrency,
          rows = matrix.rows.map { row =>
            val q = BigDecimal(row.quantity.value.max(1))
            row.copy(
              cells = row.cells.map { c =>
                val net   = conv(c.netTotal)
                val gross = conv(c.grossTotal)
                c.copy(
                  netTotal = net,
                  grossTotal = gross,
                  unitNet = Money(net.value / q).rounded,
                  unitGross = Money(gross.value / q).rounded
                )
              }
            )
          }
        )
      }

object CurrencyConversionService:
  def make(provider: ExchangeRateProvider = ExchangeRateProvider.hardcoded()): CurrencyConversionService =
    new CurrencyConversionService(provider)
