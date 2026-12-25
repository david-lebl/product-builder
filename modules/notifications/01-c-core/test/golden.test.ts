import { checkRoundTrip, golden, goldenFiles } from '@mpb/golden'
import { describe, expect, it } from 'vitest'
import type { z } from 'zod'
import * as Core from '../src/index.ts'

const schemas: Record<string, z.ZodType> = {
  DeliveryInfo: Core.DeliveryInfo,
  DeliveryStatus: Core.DeliveryStatus,
  NotificationChannel: Core.NotificationChannel,
  NotificationContent: Core.NotificationContent,
  NotificationError: Core.NotificationError,
  NotificationId: Core.NotificationId,
  NotificationKind: Core.NotificationKind,
  OrderPage: Core.OrderPage,
  PaymentInfo: Core.PaymentInfo,
  Recipient: Core.Recipient,
  RecipientAddress: Core.RecipientAddress,
  RenderedMessage: Core.RenderedMessage,
}

describe('notifications golden values', () => {
  it.each(goldenFiles('notifications').filter(f => !f.endsWith('.messages')))('%s round-trips', name => {
    expect(checkRoundTrip(`notifications/${name}`, schemas[name]!).mismatches).toEqual([])
  })
  it('error messages match', () => {
    const cases = golden<{ value: Core.NotificationError; message: string }[]>(
      'notifications/NotificationError.messages',
    )
    for (const { value, message } of cases) expect(Core.NotificationError.message(value)).toBe(message)
  })
})
