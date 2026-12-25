import { type EmployeePrincipal, type IdentityService, Principal, type RegisterPasswordCmd } from '@mpb/identity-core'
import { EmailAddress, NonEmptyString } from '@mpb/shared'
import credentialsJson from './data/demo-credentials.json' with { type: 'json' }

const credentials: RegisterPasswordCmd[] = credentialsJson.map(c => ({
  principal: Principal.parse(c.principal),
  email: EmailAddress.unsafe(c.email),
  rawPassword: NonEmptyString.unsafe(c.rawPassword),
}))
const demoStaff = credentials.flatMap(({ principal }) => (principal._tag === 'Employee' ? [principal] : []))
const staff = (email: string): EmployeePrincipal => {
  const found = demoStaff.find(e => e.email === email)
  if (!found) throw new Error(`No demo staff account '${email}'`)
  return found
}

/** Demo staff & customer logins of every demo runtime. */
export const SampleIdentity = {
  demoCustomerPassword: NonEmptyString.unsafe('demo1234'),
  demoEmployeePassword: NonEmptyString.unsafe('staff1234'),
  adminEmployeePrincipal: staff('admin@printshop.cz'),
  prepressEmployeePrincipal: staff('prepress@printshop.cz'),
  managerEmployeePrincipal: staff('manager@printshop.cz'),
  demoStaff,

  /** Registers the demo customer & staff passwords (idempotent). Returns how many were new. */
  registerDemoCredentials: async (identity: IdentityService): Promise<number> => {
    let added = 0
    for (const c of credentials) if ((await identity.registerPasswordCredential(c)).ok) added++
    return added
  },
}
