import { expect, it } from 'vitest'
import { RateLimiter, RateLimits } from '../src/server/index.ts'

const forwarded = { 'x-forwarded-for': '1.1.1.1, 10.0.0.1' }
const realIp = { 'x-real-ip': '2.2.2.2' }

it('per-client and global budgets reset with the window; proxy headers are ignored unless trusted', () => {
  let now = 0
  const limiter = new RateLimiter(
    { perClientMaxRequests: 1, globalMaxRequests: 3, windowSeconds: 10, trustProxyHeaders: true },
    () => now,
  )
  expect([forwarded, forwarded, realIp].map(h => limiter.allow(h))).toEqual([true, false, true])
  now = 10_000
  expect(limiter.allow(forwarded)).toBe(true)
  expect(limiter.clientKey(forwarded)).toBe('1.1.1.1')
  expect(new RateLimiter({ ...RateLimits.uploads, trustProxyHeaders: false }).clientKey(forwarded)).toBeUndefined()
})

it('the global budget holds across clients', () => {
  const limiter = new RateLimiter(
    { perClientMaxRequests: 5, globalMaxRequests: 2, windowSeconds: 10, trustProxyHeaders: true },
    () => 0,
  )
  expect(['a', 'b', 'c'].map(ip => limiter.allow({ 'x-real-ip': ip }))).toEqual([true, true, false])
})

it('remembers a bounded number of clients, however many addresses are made up', () => {
  let now = 0
  const limiter = new RateLimiter(
    { perClientMaxRequests: 1, globalMaxRequests: 1e9, windowSeconds: 10, trustProxyHeaders: true },
    () => now,
  )
  const started = performance.now()
  for (let i = 0; i < 200_000; i++) limiter.allow({ 'x-real-ip': `10.${i}` })
  expect(limiter.trackedClients).toBe(20_000)
  // Every request costs the same, also beyond the bound.
  expect(performance.now() - started).toBeLessThan(5000)
  expect(limiter.allow({ 'x-real-ip': '10.199999' })).toBe(false)
  expect(limiter.clientKey({ 'x-real-ip': 'x'.repeat(5000) })).toBe('invalid')
  now = 10_000
  limiter.allow({ 'x-real-ip': 'later' })
  expect(limiter.trackedClients).toBe(1)
})
