import { absurd, Language } from '@mpb/shared'

type Row = readonly [label: string, value: string]

/** Content blocks a mail is made of. */
export type Block =
  | { _tag: 'Para'; text: string }
  /** Highlighted quote of what staff wrote (hold reason, artwork notes, …). */
  | { _tag: 'Callout'; label: string; text: string }
  /** Label/value rows; `total` is emphasised under them. */
  | { _tag: 'Table'; rows: readonly Row[]; total?: Row | undefined }
  | { _tag: 'Button'; label: string; url: string }

export const para = (text: string): Block => ({ _tag: 'Para', text })
export const callout = (label: string, text: string): Block => ({ _tag: 'Callout', label, text })
export const table = (rows: readonly Row[], total?: Row): Block => ({ _tag: 'Table', rows, total })
export const button = (label: string, url: string): Block => ({ _tag: 'Button', label, url })

export type Mail = { subject: string; heading: string; blocks: readonly Block[] }

/** What surrounds the mail's own content. */
export type Frame = { greeting: string; signOff: readonly string[]; shopName: string; lang: Language }

export const renderText = (mail: Mail, { greeting, signOff }: Frame): string =>
  `${[greeting, mail.heading, ...mail.blocks.map(blockText), ...signOff].join('\n\n')}\n`

function blockText(block: Block): string {
  switch (block._tag) {
    case 'Para':
      return block.text
    case 'Callout':
      return `${block.label}:\n${lines(block.text)
        .map(l => `> ${l}`)
        .join('\n')}`
    case 'Table': {
      const all = block.total ? [...block.rows, block.total] : block.rows
      const width = Math.max(0, ...all.map(([label]) => label.length))
      return all.map(([label, value]) => `  ${label.padEnd(width)}  ${value}`).join('\n')
    }
    case 'Button':
      return `${block.label}: ${block.url}`
    default:
      return absurd(block)
  }
}

const lines = (text: string): string[] => {
  const all = text.split(/\r\n|\r|\n/)
  return all.at(-1) === '' ? all.slice(0, -1) : all
}

const INK = '#1f2937'
const MUTED = '#6b7280'
const ACCENT = '#4f46e5'
const LINE = '#e5e7eb'
const PARA = `margin:0 0 16px;font-size:15px;line-height:1.55;color:${INK}`

const ENTITIES: Record<string, string> = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }
const esc = (s: string): string => s.replace(/[&<>"']/g, c => ENTITIES[c]!)

/** Simple, inline-styled HTML that survives mail clients. */
export const renderHtml = (mail: Mail, { greeting, signOff, shopName, lang }: Frame): string =>
  `<!doctype html>
<html lang="${Language.code(lang)}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${esc(mail.subject)}</title></head>
<body style="margin:0;padding:0;background:#f3f4f6;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="background:#f3f4f6"><tr><td align="center" style="padding:24px 12px">
<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="max-width:600px;background:#ffffff;border-radius:8px;border:1px solid ${LINE}">
<tr><td style="padding:20px 28px;border-bottom:1px solid ${LINE};font-size:18px;font-weight:700;color:${ACCENT}">${esc(shopName)}</td></tr>
<tr><td style="padding:28px">
<p style="${PARA}">${esc(greeting)}</p>
<h1 style="margin:0 0 16px;font-size:22px;line-height:1.3;color:${INK}">${esc(mail.heading)}</h1>
${mail.blocks.map(blockHtml).join('\n')}
<div style="margin-top:24px;padding-top:16px;border-top:1px solid ${LINE}">${signOff.map(footerHtml).join('')}</div>
</td></tr></table>
</td></tr></table>
</body></html>
`

const footerHtml = (s: string): string =>
  `<p style="margin:0 0 8px;font-size:14px;line-height:1.5;color:${MUTED};white-space:pre-line">${esc(s)}</p>`

function blockHtml(block: Block): string {
  switch (block._tag) {
    case 'Para':
      return `<p style="${PARA}">${esc(block.text)}</p>`
    case 'Callout':
      return (
        '<div style="margin:0 0 16px;padding:12px 16px;border-left:4px solid #f59e0b;background:#fffbeb;border-radius:4px">' +
        `<div style="font-size:12px;font-weight:700;text-transform:uppercase;letter-spacing:.04em;color:#92400e;margin-bottom:4px">${esc(block.label)}</div>` +
        `<div style="font-size:15px;line-height:1.5;color:${INK};white-space:pre-line">${esc(block.text)}</div></div>`
      )
    case 'Table': {
      const cell = `padding:8px 0;border-bottom:1px solid ${LINE};font-size:14px;color:${INK}`
      const totalCell = `padding:10px 0;font-size:15px;font-weight:700;color:${INK}`
      const row = (style: string, [label, value]: Row) =>
        `<tr><td style="${style}">${esc(label)}</td><td style="${style};text-align:right;white-space:nowrap">${esc(value)}</td></tr>`
      const rows = [...block.rows.map(r => row(cell, r)), ...(block.total ? [row(totalCell, block.total)] : [])]
      return `<table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="border-collapse:collapse;margin:0 0 16px">${rows.join('')}</table>`
    }
    case 'Button':
      return `<p style="margin:8px 0 24px"><a href="${esc(block.url)}" style="display:inline-block;padding:12px 20px;background:${ACCENT};color:#ffffff;text-decoration:none;border-radius:6px;font-weight:600;font-size:15px">${esc(block.label)}</a></p>`
    default:
      return absurd(block)
  }
}
