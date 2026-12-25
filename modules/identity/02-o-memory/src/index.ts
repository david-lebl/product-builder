import {
  createIdentityService,
  type IdentityService,
  type IdentityServiceDeps,
  OtpChallengeId,
  OtpCode,
  SessionToken,
} from '@mpb/identity-core'
import type {
  IdentityRepositories,
  OtpChallenge,
  OtpDeliveryPort,
  PasswordCredential,
  StoredSession,
  TokenGenerator,
} from '@mpb/identity-core/ports'
import { GuestId } from '@mpb/shared'

export function createMemoryIdentityRepositories(): IdentityRepositories {
  const credentials = new Map<string, PasswordCredential>()
  const otps = new Map<string, OtpChallenge>()
  const sessions = new Map<string, StoredSession>()
  return {
    credentials: {
      findByEmail: async email => credentials.get(email),
      listAll: async () => [...credentials.values()].sort((a, b) => (a.email < b.email ? -1 : 1)),
      save: async c => {
        credentials.set(c.email, c)
      },
    },
    otps: {
      findById: async id => otps.get(id),
      save: async o => {
        otps.set(o.id, o)
      },
    },
    sessions: {
      findByToken: async token => sessions.get(token),
      save: async s => {
        sessions.set(s.token, s)
      },
      revoke: async token => {
        const s = sessions.get(token)
        if (s) sessions.set(token, { ...s, revoked: true })
      },
      deleteEnded: async now => {
        const ended = [...sessions.values()].filter(s => s.revoked || s.expiresAt < now)
        for (const s of ended) sessions.delete(s.token)
        return ended.length
      },
    },
  }
}

/** Deterministic, sequential tokens & OTP codes: predictable demo sessions, NEVER for a real deployment. */
export function createSequentialTokenGenerator(start = 1000): TokenGenerator {
  let n = start
  return {
    generateSessionToken: () => SessionToken.unsafe(`sess-token-${++n}`),
    generateGuestId: () => GuestId.unsafe(`guest-${++n}`),
    generateOtpChallengeId: () => OtpChallengeId.unsafe(`otp-ch-${++n}`),
    generateOtpCode: () => OtpCode.unsafe(String(((123456 + ++n) % 900000) + 100000)),
    generateSalt: () => `sample-salt-${++n}`,
  }
}

/** Remembers every sign-in code sent, so demo UIs & tests can read the 6-digit code of a challenge. */
export type MemoryOtpInbox = {
  codeFor(challengeId: OtpChallengeId): Promise<OtpCode | undefined>
  /** OTP delivery recording each code here before forwarding it to `delegate` (e.g. the e-mail sender). */
  recording(delegate: OtpDeliveryPort): OtpDeliveryPort
}

export function createMemoryOtpInbox(): MemoryOtpInbox {
  const codes = new Map<string, OtpCode>()
  return {
    codeFor: async challengeId => codes.get(challengeId),
    recording: delegate => ({
      sendOtp: (challengeId, principal, code, language, ttl) => {
        codes.set(challengeId, code)
        return delegate.sendOtp(challengeId, principal, code, language, ttl)
      },
    }),
  }
}

/** In-memory `IdentityService` with sequential demo tokens. */
export const createMemoryIdentityService = (
  deps: Omit<IdentityServiceDeps, keyof IdentityRepositories | 'tokens'>,
): IdentityService =>
  createIdentityService({ ...deps, ...createMemoryIdentityRepositories(), tokens: createSequentialTokenGenerator() })
