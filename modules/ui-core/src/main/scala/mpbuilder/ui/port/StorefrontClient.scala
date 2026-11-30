package mpbuilder.ui.port

import kyo.*
import mpbuilder.identity.*
import mpbuilder.storefront.*

/** Storefront port used by the UI: exactly the [[StorefrontFacade]] API, plus the demo OTP inbox.
  *
  * The facade behind it is either the in-memory `SampleShowcaseRuntime` (static demo) or `HttpStorefrontFacade`
  * (`/api/v1`); the UI cannot tell them apart.
  */
trait StorefrontClient extends StorefrontFacade:

  /** Demo-only OTP lookup so the static showcase UI can display the generated 6-digit code.
    * Real deployments always return `None`.
    */
  def demoOtpCode(challengeId: OtpChallengeId): Option[OtpCode] < Async = None

object StorefrontClient:

  def fromFacade(
      facade: StorefrontFacade,
      demoOtpLookup: OtpChallengeId => Option[OtpCode] < Async = _ => None,
  ): StorefrontClient =
    new Delegate(facade, demoOtpLookup)

  private final class Delegate(facade: StorefrontFacade, demoOtpLookup: OtpChallengeId => Option[OtpCode] < Async)
      extends StorefrontClient:
    export facade.*

    override def demoOtpCode(challengeId: OtpChallengeId): Option[OtpCode] < Async =
      demoOtpLookup(challengeId)
