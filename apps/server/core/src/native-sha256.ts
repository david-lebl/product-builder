import { createHash } from 'node:crypto'
import { Sha256, type Sha256Digest } from '@mpb/shared'

/** Hashes uploads with OpenSSL instead of the portable implementation. Every server entrypoint calls it first. */
export const useNativeSha256 = (): void =>
  Sha256.use(() => {
    const hash = createHash('sha256')
    return { update: bytes => void hash.update(bytes), digest: () => hash.digest('hex') as Sha256Digest }
  })
