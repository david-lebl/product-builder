import { randomBytes, randomInt, randomUUID } from 'node:crypto'
import { OtpChallengeId, OtpCode, SessionToken } from '@mpb/identity-core'
import type { TokenGenerator } from '@mpb/identity-core/ports'
import { GuestId } from '@mpb/shared'

/** Cryptographically secure tokens for real deployments (in-memory runtimes use sequential demo tokens). */
export const createSecureTokenGenerator = (): TokenGenerator => ({
  generateSessionToken: () => SessionToken.unsafe(randomBytes(32).toString('base64url')),
  generateGuestId: () => GuestId.unsafe(`guest-${randomUUID()}`),
  generateOtpChallengeId: () => OtpChallengeId.unsafe(`otp-${randomUUID()}`),
  generateOtpCode: () => OtpCode.unsafe(String(randomInt(100_000, 1_000_000))),
  generateSalt: () => randomBytes(16).toString('hex'),
})
