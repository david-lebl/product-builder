import { type AddressInfo, createServer } from 'node:net'
import { createInterface } from 'node:readline'

/** An SMTP server speaking just enough of RFC 5321 to accept messages; `replies` override its answer to a verb. */
export async function startFakeSmtp(replies: Record<string, string> = {}) {
  const commands: string[] = []
  const messages: string[] = []
  const answers: Record<string, string> = {
    EHLO: '250-fake.smtp\r\n250-AUTH PLAIN\r\n250 8BITMIME',
    MAIL: '250 OK',
    RCPT: '250 OK',
    DATA: '354 go ahead',
    RSET: '250 OK',
    QUIT: '221 bye',
    ...replies,
  }
  const server = createServer(socket => {
    const reply = (s: string) => socket.write(`${s}\r\n`)
    let data: string[] | undefined
    socket.on('error', () => {})
    createInterface({ input: socket }).on('line', line => {
      if (data) {
        if (line !== '.') return data.push(line)
        messages.push(data.join('\n'))
        data = undefined
        return reply(answers.BODY ?? '250 queued')
      }
      commands.push(line)
      const verb = line.split(' ')[0]!.toUpperCase()
      const answer = answers[verb] ?? '502 unsupported'
      if (verb === 'DATA' && answer.startsWith('354')) data = []
      reply(answer)
      if (verb === 'QUIT') socket.end()
      return undefined
    })
    reply('220 fake.smtp ESMTP')
  })
  await new Promise<void>(done => server.listen(0, '127.0.0.1', done))
  return {
    port: (server.address() as AddressInfo).port,
    commands,
    messages,
    close: () => new Promise(done => server.close(done)),
  }
}
