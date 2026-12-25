import { createHash } from 'node:crypto'
import { createServer, type IncomingMessage } from 'node:http'
import type { AddressInfo } from 'node:net'
import { CRC32C } from '@google-cloud/storage'

type Stored = { bytes: Buffer; contentType: string; generation: string }

/** The part of the GCS JSON API the adapter uses, in memory: metadata, media, resumable uploads (committed only by a
 * chunk that names the total size), rewrites and deletes.
 */
export async function startFakeGcs() {
  const objects = new Map<string, Stored>()
  const sessions = new Map<string, { name: string; contentType: string; bytes: Buffer }>()
  const requests: string[] = []
  let generation = 0
  const store = (name: string, bytes: Buffer, contentType: string) => {
    const stored = { bytes, contentType, generation: String(++generation) }
    objects.set(name, stored)
    return resource(name, stored)
  }
  const hashes = (bytes: Buffer) => {
    const crc = new CRC32C()
    crc.update(bytes)
    return { crc32c: crc.toString(), md5: createHash('md5').update(bytes).digest('base64') }
  }
  const resource = (name: string, o: Stored) => ({
    kind: 'storage#object',
    name,
    bucket: 'bucket',
    contentType: o.contentType,
    size: String(o.bytes.length),
    generation: o.generation,
    crc32c: hashes(o.bytes).crc32c,
    md5Hash: hashes(o.bytes).md5,
  })
  const bodyOf = async (req: IncomingMessage) => {
    const chunks: Buffer[] = []
    for await (const c of req) chunks.push(c as Buffer)
    return Buffer.concat(chunks)
  }

  const server = createServer(async (req, res) => {
    const url = new URL(req.url!, 'http://fake')
    const path = url.pathname
    requests.push(`${req.method} ${path}`)
    const json = (status: number, value: unknown, headers: Record<string, string> = {}) =>
      res.writeHead(status, { 'content-type': 'application/json', ...headers }).end(JSON.stringify(value))
    const notFound = () => json(404, { error: { code: 404, message: 'No such object' } })
    let body: Buffer
    try {
      body = await bodyOf(req)
    } catch {
      return // the client went away mid-request
    }

    if (path === '/upload/storage/v1/b/bucket/o') {
      const metadata = JSON.parse(body.toString() || '{}')
      const id = String(sessions.size)
      const contentType = String(req.headers['x-upload-content-type'] ?? metadata.contentType)
      sessions.set(id, { name: url.searchParams.get('name')!, contentType, bytes: Buffer.alloc(0) })
      return json(200, {}, { location: `http://${req.headers.host}/session/${id}` })
    }
    if (path.startsWith('/session/')) {
      const session = sessions.get(path.slice('/session/'.length))!
      session.bytes = Buffer.concat([session.bytes, body])
      const total = String(req.headers['content-range']).split('/')[1]
      if (total === '*')
        return res.writeHead(308, { range: `bytes=0-${session.bytes.length - 1}`, 'content-length': '0' }).end()
      return json(200, store(session.name, session.bytes, session.contentType))
    }

    const [source, target] = path
      .replace('/storage/v1/b/bucket/o/', '')
      .split('/rewriteTo/b/bucket/o/')
      .map(decodeURIComponent) as [string, string | undefined]
    const found = objects.get(source)
    if (!found) return notFound()
    if (target !== undefined) {
      const { contentType = found.contentType } = JSON.parse(body.toString() || '{}')
      return json(200, { done: true, resource: store(target, found.bytes, contentType) })
    }
    if (req.method === 'DELETE') {
      objects.delete(source)
      return res.writeHead(204).end()
    }
    if (url.searchParams.get('alt') !== 'media') return json(200, resource(source, found))
    const pinned = url.searchParams.get('generation')
    if (pinned !== null && pinned !== found.generation) return notFound()
    const { crc32c: crc, md5 } = hashes(found.bytes)
    return res
      .writeHead(200, {
        'content-type': found.contentType,
        'content-length': found.bytes.length,
        'x-goog-hash': `crc32c=${crc},md5=${md5}`,
        'x-goog-stored-content-encoding': 'identity',
      })
      .end(found.bytes)
  })
  await new Promise<void>(done => server.listen(0, '127.0.0.1', done))
  return {
    endpoint: `http://127.0.0.1:${(server.address() as AddressInfo).port}`,
    objects,
    requests,
    close: () => {
      server.closeAllConnections()
      return new Promise(done => server.close(done))
    },
  }
}
