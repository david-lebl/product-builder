import { checkRoundTrip, golden } from '@mpb/golden'
import { describe, expect, it } from 'vitest'
import * as Identity from '../src/index.ts'

const types = {
  AuthMethod: Identity.AuthMethod,
  AuthSession: Identity.AuthSession,
  CreateStaffCmd: Identity.CreateStaffCmd,
  EmployeeRole: Identity.EmployeeRole,
  IdentityError: Identity.IdentityError,
  LoginIdentifier: Identity.LoginIdentifier,
  OtpChallengeId: Identity.OtpChallengeId,
  OtpChallengeView: Identity.OtpChallengeView,
  OtpCode: Identity.OtpCode,
  Principal: Identity.Principal,
  SessionSubject: Identity.SessionSubject,
  SessionToken: Identity.SessionToken,
  StaffMemberView: Identity.StaffMemberView,
}

describe('identity golden values', () => {
  it.each(Object.entries(types))('%s round-trips', (name, schema) => {
    expect(checkRoundTrip(`identity/${name}`, schema).mismatches).toEqual([])
  })
  it('error messages match', () => {
    for (const { value, message } of golden<{ value: Identity.IdentityError; message: string }[]>(
      'identity/IdentityError.messages',
    ))
      expect(Identity.IdentityError.message(value)).toBe(message)
  })
})
