import { z } from 'zod'
import type { ApiContract, Endpoint, StringInputs } from '../contract.ts'

type Json = Record<string, unknown>
type AnyApi = ApiContract<never, unknown> | ApiContract<unknown, unknown>

/** The OpenAPI 3.1 document of `apis`. Schemas exported by `modules` (`import * as X`) become named components. */
export function openApiDocument(options: {
  title: string
  version: string
  description: string
  apis: readonly AnyApi[]
  modules: readonly Record<string, unknown>[]
}): Json {
  const registry = z.registry<{ id: string }>()
  const names = new Set<string>()
  const register = (schema: z.ZodType, name: string): string => {
    const known = registry.get(schema)
    if (known) return known.id
    let id = name
    for (let i = 2; names.has(id); i++) id = `${name}${i}`
    names.add(id)
    registry.add(schema, { id })
    return id
  }
  for (const module of options.modules)
    for (const [name, value] of Object.entries(module)) if (value instanceof z.ZodType) register(value, name)

  const ref = (id: string): Json => ({ $ref: `#/components/schemas/${id}` })
  const inline = (schema: z.ZodType): Json => {
    const { $schema, '~standard': _, ...rest } = z.toJSONSchema(schema, { io: 'input', unrepresentable: 'any' }) as Json
    return rest
  }
  const parameters = (inputs: StringInputs | undefined, where: 'path' | 'query' | 'header'): Json[] =>
    Object.entries(inputs ?? {}).map(([name, schema]) => ({
      name,
      in: where,
      required: where === 'path' || !schema.safeParse(undefined).success,
      schema: inline(schema),
    }))

  const paths: Record<string, Json> = {}
  for (const api of options.apis) {
    const errorId = register(api.error, `${api.title}Error`)
    for (const [name, ep] of Object.entries(api.endpoints as Record<string, Endpoint>)) {
      const operationId = `${api.title.charAt(0).toLowerCase()}${api.title.slice(1)}_${name}`
      const capital = name.charAt(0).toUpperCase() + name.slice(1)
      const json = (schema: z.ZodType, suffix: string) => ({
        content: { 'application/json': { schema: ref(register(schema, capital + suffix)) } },
      })
      const operation: Json = {
        operationId,
        tags: [ep.tag],
        summary: ep.summary,
        ...(ep.auth !== 'none' && { security: ep.auth === 'session' ? [{ session: [] }] : [{ session: [] }, {}] }),
        parameters: [
          ...parameters(ep.params, 'path'),
          ...parameters(ep.query, 'query'),
          ...parameters(ep.headers, 'header'),
        ],
        ...(ep.body && {
          requestBody: {
            required: true,
            ...(ep.body === 'octets'
              ? { content: { 'application/octet-stream': { schema: { type: 'string', format: 'binary' } } } }
              : json(ep.body, 'Request')),
          },
        }),
        responses: {
          ...(ep.response === undefined
            ? { 204: { description: 'No content' } }
            : ep.response === 'download'
              ? {
                  200: {
                    description: 'The file',
                    content: { '*/*': { schema: { type: 'string', format: 'binary' } } },
                  },
                }
              : { [ep.status ?? 200]: { description: 'OK', ...json(ep.response, 'Response') } }),
          default: {
            description: 'A typed error; the status follows from its case',
            content: {
              'application/json': {
                schema: {
                  type: 'object',
                  properties: { message: { type: 'string' }, error: ref(errorId) },
                  required: ['message', 'error'],
                },
              },
            },
          },
        },
      }
      const path = api.base + ep.path
      paths[path] = { ...paths[path], [ep.method.toLowerCase()]: operation }
    }
  }

  const { schemas } = z.toJSONSchema(registry, {
    io: 'input',
    unrepresentable: 'any',
    uri: id => `#/components/schemas/${id}`,
  }) as { schemas: Record<string, Json> }
  for (const s of Object.values(schemas)) {
    delete s.$schema
    delete s.$id
  }
  return {
    openapi: '3.1.0',
    info: { title: options.title, version: options.version, description: options.description },
    paths,
    components: { schemas, securitySchemes: { session: { type: 'http', scheme: 'bearer' } } },
  }
}
