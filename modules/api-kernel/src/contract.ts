import type { ByteStream, Newtype, Result } from '@mpb/shared'
import type { z } from 'zod'

/** Endpoint contracts: one definition drives the server routes, the typed client and the OpenAPI document. */

export type Method = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'

/** `none`: anonymous. `optional`: the session token is passed when present. `session`: 401 without a token. */
export type Auth = 'none' | 'optional' | 'session'

/** String-valued inputs (path parameters, query parameters, headers): schemas over strings. */
export type StringInputs = Readonly<Record<string, z.ZodType>>

export type Endpoint = {
  readonly method: Method
  /** Relative to the API's base, with `{name}` parameters: `/cart/lines/{lineId}`. */
  readonly path: string
  readonly tag: string
  readonly summary: string
  readonly auth: Auth
  readonly params?: StringInputs
  readonly query?: StringInputs
  readonly headers?: StringInputs
  /** A JSON body, or `octets`: a raw `application/octet-stream` body, streamed. */
  readonly body?: z.ZodType | 'octets'
  /** A JSON answer, `download`: a streamed file; absent: `204 No Content`. */
  readonly response?: z.ZodType | 'download'
  /** Success status of a JSON answer; default 200. */
  readonly status?: 200 | 201
  /** Name of the rate limit guarding this endpoint (see the server's `throttles`). */
  readonly throttle?: string
}

/** A file answered by a `download` endpoint. */
export type Download = {
  readonly contentType: string
  readonly size?: number | undefined
  readonly headers?: Readonly<Record<string, string>>
  readonly body: ByteStream
}

export type ApiContract<
  Token = string,
  E = unknown,
  Eps extends Record<string, Endpoint> = Record<string, Endpoint>,
> = {
  readonly base: string
  readonly title: string
  readonly token: Newtype<Token, string>
  readonly error: z.ZodType<E>
  readonly endpoints: Eps
}

/** Declares an endpoint, keeping its literal types. */
export const endpoint = <const Ep extends Endpoint>(ep: Ep): Ep => ep

/** Declares endpoints sharing a tag and an authentication mode. */
export const endpointGroup =
  <const A extends Auth>(tag: string, auth: A) =>
  <const Ep extends Omit<Endpoint, 'tag' | 'auth'>>(ep: Ep): Ep & { readonly tag: string; readonly auth: A } => ({
    ...ep,
    tag,
    auth,
  })

export const defineApi = <Token, E, const Eps extends Record<string, Endpoint>>(
  api: ApiContract<Token, E, Eps>,
): ApiContract<Token, E, Eps> => api

type OptionalKeys<S extends StringInputs> = { [K in keyof S]: undefined extends z.output<S[K]> ? K : never }[keyof S]
type Fields<S> = S extends StringInputs
  ? { [K in Exclude<keyof S, OptionalKeys<S>>]: z.output<S[K]> } & { [K in OptionalKeys<S>]?: z.output<S[K]> }
  : never
type Has<Ep, K extends string> = Ep extends { readonly [P in K]: infer V } ? V : never

/** What a handler receives and a client call takes (`token` is separate for clients). */
export type EndpointInput<Ep extends Endpoint> = ([Has<Ep, 'params'>] extends [never]
  ? unknown
  : { params: Fields<Has<Ep, 'params'>> }) &
  ([Has<Ep, 'query'>] extends [never] ? unknown : { query: Fields<Has<Ep, 'query'>> }) &
  ([Has<Ep, 'headers'>] extends [never] ? unknown : { headers: Fields<Has<Ep, 'headers'>> }) &
  ([Has<Ep, 'body'>] extends [never]
    ? unknown
    : { body: Has<Ep, 'body'> extends z.ZodType ? z.output<Has<Ep, 'body'>> : ByteStream })

export type EndpointOutput<Ep extends Endpoint> = [Has<Ep, 'response'>] extends [never]
  ? void
  : Has<Ep, 'response'> extends z.ZodType
    ? z.output<Has<Ep, 'response'>>
    : Download

export type TokenInput<Ep extends Endpoint, Token> = Ep['auth'] extends 'session'
  ? { token: Token }
  : Ep['auth'] extends 'optional'
    ? { token?: Token | undefined }
    : unknown

export type Handler<Ep extends Endpoint, Token, E> = (
  input: EndpointInput<Ep> & TokenInput<Ep, Token>,
) => Promise<Result<EndpointOutput<Ep>, E>>

/** One handler per endpoint. */
export type Handlers<Api> =
  Api extends ApiContract<infer Token, infer E, infer Eps> ? { [K in keyof Eps]: Handler<Eps[K], Token, E> } : never
