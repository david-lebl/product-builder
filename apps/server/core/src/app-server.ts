import { RateLimiter, RateLimits } from '@mpb/api-kernel/server'
import { ProductionPdfDispatcher } from '@mpb/design-core'
import { NotificationDispatcher } from '@mpb/notifications-core'
import { Durations, type Result } from '@mpb/shared'
import { type ApiServer, type ApiServerOptions, startApiServer } from './api-server.ts'
import { type AppRuntime, Housekeeping } from './app-runtime.ts'
import type { HttpConfig } from './http-config.ts'
import { useNativeSha256 } from './native-sha256.ts'

/** Serves `rt` and runs its background work: clean-ups, notification delivery and manufacturing PDFs. `close` answers
 * the running requests, lets the running background work finish and releases the runtime.
 */
export async function startAppServer(
  rt: AppRuntime,
  http: HttpConfig,
  options: Omit<ApiServerOptions, 'corsOrigin'> = {},
): Promise<ApiServer> {
  const throttles = {
    uploads: new RateLimiter(RateLimits.uploads),
    guestSessions: new RateLimiter(RateLimits.guestSessions),
  }
  const server = await startApiServer(rt, http, { throttles, ...options })
  const stopping = new AbortController()
  const { signal } = stopping
  const background = Promise.all([
    ...rt.housekeeping.map(job => Housekeeping.loop(job, signal)),
    NotificationDispatcher.loop(rt.notifications, Durations.seconds(2), signal),
    ProductionPdfDispatcher.loop(rt.production, signal, Durations.seconds(1)),
  ])
  return {
    port: server.port,
    close: async () => {
      await server.close()
      stopping.abort()
      await background
      await rt.close()
    },
  }
}

/** How long running requests and background work may take after a stop signal; Docker kills after 10 s. */
const ShutdownTimeout = Durations.seconds(9)

/** The body of every server entrypoint: reads the configuration, starts the runtime and serves it until SIGTERM or
 * SIGINT, then shuts down gracefully (a second signal ends the process at once).
 */
export async function runServer<Config extends { readonly http: HttpConfig }>(app: {
  readonly name: string
  readonly config: Result<Config, string>
  /** For the log, without secrets. */
  show(config: Config): string
  start(config: Config): Promise<AppRuntime>
}): Promise<void> {
  const { name, config, show, start } = app
  if (!config.ok) {
    console.error(`Invalid configuration: ${config.error}`)
    process.exitCode = 1
    return
  }
  useNativeSha256()
  console.info(`Starting ${name}: ${show(config.value)}`)
  let server: ApiServer | undefined
  const stop = async (signal: NodeJS.Signals) => {
    if (!server) process.exit(1)
    const { close } = server
    server = undefined
    console.info(`${signal}: shutting down`)
    setTimeout(() => {
      console.error('Shutdown timed out')
      process.exit(1)
    }, ShutdownTimeout).unref()
    try {
      await close()
      process.exit(0)
    } catch (e) {
      console.error('Shutdown failed', e)
      process.exit(1)
    }
  }
  process.on('SIGTERM', stop).on('SIGINT', stop)
  try {
    const rt = await start(config.value)
    server = await startAppServer(rt, config.value.http)
  } catch (e) {
    console.error(`${name} failed to start`, e)
    process.exit(1)
  }
}
