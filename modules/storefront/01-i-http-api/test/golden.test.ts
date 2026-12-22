import { checkRoundTrip, type HttpExchange, httpExchanges, normalize } from '@mpb/golden'
import { describe, expect, it } from 'vitest'
import { z } from 'zod'
import {
  AddToCartRequest,
  ApplyPromoRequest,
  CartResponse,
  CheckDesignAssetsRequest,
  CheckDesignAssetsResponse,
  CheckoutOptionsRequest,
  CheckoutPreviewRequest,
  CompatibleFinishesRequest,
  ConfigureAndQuoteRequest,
  CreateDesignRequest,
  DraftArtworkRequest,
  DuplicateDesignRequest,
  FinishLimitsRequest,
  OrderLineArtworkRequest,
  OtpRequest,
  OtpVerifyRequest,
  PasswordLoginRequest,
  PriceMatrixRequest,
  PricePresetRequest,
  ProductionNoteRequest,
  RegisterDesignAssetRequest,
  RenameDesignRequest,
  SaveDesignRequest,
  StorefrontApi,
  UpdateAddressesRequest,
  UpdateCartLineRequest,
  UpdateCopiesRequest,
} from '../src/index.ts'

const requests = {
  CompatibleFinishesRequest,
  FinishLimitsRequest,
  ConfigureAndQuoteRequest,
  PricePresetRequest,
  PriceMatrixRequest,
  PasswordLoginRequest,
  OtpRequest,
  OtpVerifyRequest,
  UpdateCartLineRequest,
  AddToCartRequest,
  UpdateCopiesRequest,
  ProductionNoteRequest,
  ApplyPromoRequest,
  CartResponse,
  CheckoutOptionsRequest,
  CheckoutPreviewRequest,
  UpdateAddressesRequest,
  DraftArtworkRequest,
  OrderLineArtworkRequest,
  CreateDesignRequest,
  SaveDesignRequest,
  RenameDesignRequest,
  DuplicateDesignRequest,
  CheckDesignAssetsRequest,
  CheckDesignAssetsResponse,
  RegisterDesignAssetRequest,
}

describe('storefront request bodies', () => {
  it.each(Object.entries(requests))('%s round-trips', (name, schema) => {
    expect(checkRoundTrip(`storefront/${name}`, schema).mismatches).toEqual([])
  })
})

type AnyEndpoint = (typeof endpoints)[number][1]
const endpoints = Object.entries(StorefrontApi.endpoints)
const matching = (x: HttpExchange): AnyEndpoint[] => {
  const path = x.path.split('?')[0]!.split('/')
  const candidates = endpoints.filter(([, ep]) => {
    const template = (StorefrontApi.base + ep.path).split('/')
    return (
      ep.method === x.method &&
      template.length === path.length &&
      template.every((s, i) => s[0] === '{' || s === path[i])
    )
  })
  // Literal segments win over parameters, as in the router: `/designs/assets` is not `/designs/{designId}`.
  const literals = (path: string) => path.split('/').filter(s => s && s[0] !== '{').length
  const best = Math.max(...candidates.map(([, ep]) => literals(ep.path)))
  return candidates.map(([, ep]) => ep).filter(ep => literals(ep.path) === best)
}
const encoded = (value: unknown) => normalize(JSON.parse(JSON.stringify(value)))

describe('recorded storefront exchanges', () => {
  const exchanges = httpExchanges('storefront').filter(x => x.method !== 'OPTIONS')

  it.each(exchanges.map(x => [x.name, x] as const))('%s fits its endpoint', (_name, x) => {
    const [ep, ...others] = matching(x)
    if (!ep) {
      expect(x.status).toBe(404)
      return
    }
    expect(others).toEqual([])
    if (x.status === 400 && !(x.responseBody && 'error' in (x.responseBody as object))) return // refused before the handler
    const body = 'body' in ep ? ep.body : undefined
    if (body instanceof z.ZodType && x.requestBody !== null && x.requestBody !== undefined) {
      // One recording checks that an unknown key is ignored.
      const { unexpected: _, ...known } = encoded(x.requestBody) as Record<string, unknown>
      expect(encoded(body.parse(x.requestBody))).toMatchObject(known)
    }
    if (x.status >= 400 && !x.responseBody) return // refused by the server (body limit, rate limit)
    if (x.status >= 400) {
      const { error } = x.responseBody as { error: unknown }
      expect(encoded(StorefrontApi.error.parse(error))).toEqual(normalize(error))
      return
    }
    const response = 'response' in ep ? ep.response : undefined
    expect(x.status).toBe(response === undefined ? 204 : 'status' in ep ? ep.status : 200)
    if (response instanceof z.ZodType)
      expect(encoded(response.parse(x.responseBody))).toEqual(normalize(x.responseBody))
  })

  it('every endpoint was recorded', () => {
    const recorded = new Set(exchanges.flatMap(matching))
    expect(endpoints.filter(([, ep]) => !recorded.has(ep)).map(([name]) => name)).toEqual([])
  })
})
