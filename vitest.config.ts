import solid from 'vite-plugin-solid'
import { defineConfig } from 'vitest/config'

/** `node`: domain, adapters and servers. `ui`: Solid components mounted into jsdom. */
export default defineConfig({
  test: {
    projects: [
      {
        test: {
          name: 'node',
          environment: 'node',
          include: [
            '{platform,modules,apps,fixtures,scripts}/**/test/**/*.test.ts',
            'ui/{files,http-client}/test/**/*.test.ts',
          ],
          testTimeout: 30_000,
          hookTimeout: 120_000,
        },
      },
      {
        plugins: [solid({ ssr: false })],
        resolve: { conditions: ['development', 'browser'] },
        test: {
          name: 'ui',
          environment: 'jsdom',
          include: ['ui/{kit,shared,configurator,storefront,calculator,backoffice,studio,e2e}/test/**/*.test.{ts,tsx}'],
          testTimeout: 30_000,
        },
      },
    ],
  },
})
