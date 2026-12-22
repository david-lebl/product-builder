import { err, ok, type Result } from '@mpb/shared'
import { z } from 'zod'
import { DesignDocument } from './document.ts'
import { DesignProject } from './project.ts'
import { validate } from './design-validation.ts'

/** Parsing of stored or foreign JSON (encoding is `JSON.stringify`).
 *
 * Evolution rule: new document fields get a default (old documents keep decoding); anything else bumps
 * `DesignDocument.CurrentFormatVersion` and adds a migration step in [[decodeDocument]].
 */
const parse = <T>(schema: z.ZodType<T>, json: string): Result<T, string> => {
  let raw: unknown
  try {
    raw = JSON.parse(json)
  } catch (e) {
    return err((e as Error).message)
  }
  const r = schema.safeParse(raw)
  return r.success ? ok(r.data) : err(z.prettifyError(r.error))
}

/** Decodes a stored document, applying format migrations, then the structural validation. */
export function decodeDocument(json: string): Result<DesignDocument, string> {
  const doc = parse(DesignDocument, json)
  if (!doc.ok) return doc
  const valid = validate(doc.value)
  return valid.ok ? valid : err(valid.error.join('; '))
}

export const decodeProject = (json: string): Result<DesignProject, string> => parse(DesignProject, json)
