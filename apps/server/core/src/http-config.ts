export type HttpConfig = {
  readonly host: string
  readonly port: number
  /** Browser origin allowed by CORS: `*` (any) or exactly one origin. The static sites may run on another origin. */
  readonly corsOrigin: string
}
export const HttpConfig = {
  default: { host: '0.0.0.0', port: 8080, corsOrigin: '*' } satisfies HttpConfig,
}
