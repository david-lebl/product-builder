import * as ApiKernel from '@mpb/api-kernel'
import { openApiDocument } from '@mpb/api-kernel/server'
import * as Artwork from '@mpb/artwork-core'
import * as Backoffice from '@mpb/backoffice-api'
import * as BackofficeHttp from '@mpb/backoffice-http-api'
import * as Catalog from '@mpb/catalog-core'
import * as Customers from '@mpb/customers-core'
import * as Design from '@mpb/design-core'
import * as Identity from '@mpb/identity-core'
import * as Manufacturing from '@mpb/manufacturing-core'
import * as Notifications from '@mpb/notifications-core'
import * as Ordering from '@mpb/ordering-core'
import * as Pricing from '@mpb/pricing-core'
import * as Shared from '@mpb/shared'
import * as Storefront from '@mpb/storefront-api'
import * as StorefrontHttp from '@mpb/storefront-http-api'

export const ApiTitle = 'PrintCraft Platform API'
export const ApiVersion = '1.0.0'

const probe = (operationId: string, summary: string, statuses: Record<number, string>) => ({
  get: {
    operationId,
    tags: ['System'],
    summary,
    responses: Object.fromEntries(
      Object.entries(statuses).map(([status, description]) => [
        status,
        { description, content: { 'application/json': { schema: { $ref: '#/components/schemas/HealthStatus' } } } },
      ]),
    ),
  },
})

/** The OpenAPI document of every endpoint. */
export function platformOpenApi(): { readonly paths: Readonly<Record<string, Record<string, unknown>>> } {
  const document = openApiDocument({
    title: ApiTitle,
    version: ApiVersion,
    description: 'Storefront (`/api/v1/storefront`) and Staff Backoffice (`/api/v1/admin`) BFF APIs.',
    apis: [StorefrontHttp.StorefrontApi, BackofficeHttp.BackofficeApi],
    // Where a schema gets its name; the shared kernel first, as every other module builds on it.
    modules: [
      Shared,
      Catalog,
      Pricing,
      Customers,
      Identity,
      Ordering,
      Artwork,
      Design,
      Manufacturing,
      Notifications,
      Storefront,
      Backoffice,
      ApiKernel,
      StorefrontHttp,
      BackofficeHttp,
    ],
  })
  return {
    ...document,
    paths: {
      ...(document.paths as Record<string, Record<string, unknown>>),
      '/healthz': probe('healthz', 'Liveness probe', { 200: 'Alive' }),
      '/readyz': probe('readyz', 'Readiness probe (database reachable)', { 200: 'Ready', 503: 'Not ready' }),
    },
  }
}
