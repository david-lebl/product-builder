import {
  type AsyncResult,
  type CustomerId,
  type CustomerTier,
  type EmployeeId,
  type EventBus,
  err,
  Instant,
  type NonEmptyString,
  ok,
  Result,
} from '@mpb/shared'
import { Customer } from './customer.ts'
import {
  CustomerActor,
  type CustomerApproved,
  type CustomerError,
  type CustomerFilter,
  type CustomerIdentifier,
  type CustomerNotFound,
  type CustomerNotFoundByIdentifier,
  type CustomerRegistered,
  type CustomerTierChanged,
  type CustomerView,
  type PaymentTerms,
  type RegisterCustomerCmd,
  type UpdateCustomerAddressesCmd,
  type UpdateCustomerProfileCmd,
} from './model.ts'
import type { CustomerRepository } from './ports.ts'

/** Public API of the customers context. `actor` defaults to the system. */
export type CustomerService = {
  register(cmd: RegisterCustomerCmd): AsyncResult<CustomerView, CustomerError>
  getById(id: CustomerId): AsyncResult<CustomerView, CustomerNotFound>
  findByIdentifier(identifier: CustomerIdentifier): AsyncResult<CustomerView, CustomerNotFoundByIdentifier>
  /** Newest first. */
  listCustomers(filter?: CustomerFilter): Promise<CustomerView[]>
  approve(id: CustomerId, actor?: CustomerActor): AsyncResult<CustomerView, CustomerError>
  suspend(
    id: CustomerId,
    reason: NonEmptyString,
    by?: EmployeeId,
    byName?: NonEmptyString,
  ): AsyncResult<CustomerView, CustomerError>
  deactivate(
    id: CustomerId,
    reason: NonEmptyString,
    by?: EmployeeId,
    byName?: NonEmptyString,
  ): AsyncResult<CustomerView, CustomerError>
  changeTier(id: CustomerId, newTier: CustomerTier, actor?: CustomerActor): AsyncResult<CustomerView, CustomerError>
  grantPaymentTerms(
    id: CustomerId,
    terms: PaymentTerms,
    actor?: CustomerActor,
  ): AsyncResult<CustomerView, CustomerError>
  updateProfile(cmd: UpdateCustomerProfileCmd): AsyncResult<CustomerView, CustomerError>
  updateAddresses(cmd: UpdateCustomerAddressesCmd): AsyncResult<CustomerView, CustomerError>
  addNote(
    id: CustomerId,
    text: NonEmptyString,
    by?: EmployeeId,
    byName?: NonEmptyString,
  ): AsyncResult<CustomerView, CustomerError>
}

export type CustomerServiceDeps = { readonly repository: CustomerRepository; readonly eventBus: EventBus }

type CustomerEvent = CustomerRegistered | CustomerApproved | CustomerTierChanged
type MaybePromise<A> = A | Promise<A>

const actorOf = (by: EmployeeId | undefined, byName: NonEmptyString | undefined): CustomerActor =>
  by === undefined ? CustomerActor.System : CustomerActor.Employee(by, byName)

export function createCustomerService({ repository, eventBus }: CustomerServiceDeps): CustomerService {
  const getById = async (id: CustomerId): AsyncResult<CustomerView, CustomerNotFound> =>
    Result.fromOption(await repository.findById(id), () => ({ _tag: 'NotFound' as const, id }))

  /** Loads the account, applies `change`, stores the result and publishes the resulting event, if any. */
  const modify = async (
    id: CustomerId,
    change: (customer: Customer, now: Instant) => MaybePromise<Result<Customer, CustomerError>>,
    eventOf?: (before: Customer, after: Customer, now: Instant) => CustomerEvent | undefined,
  ): AsyncResult<CustomerView, CustomerError> => {
    const now = Instant.now()
    const found = await getById(id)
    if (!found.ok) return found
    const updated = await change(found.value, now)
    if (!updated.ok) return updated
    await repository.save(updated.value)
    const event = eventOf?.(found.value, updated.value, now)
    if (event) await eventBus.publish(event)
    return updated
  }

  return {
    async register(cmd) {
      const now = Instant.now()
      if (await repository.findById(cmd.id)) return err({ _tag: 'CustomerIdAlreadyExists', id: cmd.id })
      if (await repository.findByEmail(cmd.contact.email))
        return err({ _tag: 'EmailAlreadyRegistered', email: cmd.contact.email })
      const customer = Customer.register(cmd, now)
      if (!customer.ok) return customer
      const { id, segment, tier } = customer.value
      await repository.save(customer.value)
      const event: CustomerEvent = { _tag: 'CustomerRegistered', customerId: id, segment, tier, occurredAt: now }
      await eventBus.publish(event)
      return customer
    },

    getById,

    async findByIdentifier(identifier) {
      const found =
        identifier._tag === 'Email'
          ? await repository.findByEmail(identifier.email)
          : identifier._tag === 'CompanyRegNo'
            ? await repository.findByRegistrationNumber(identifier.registrationNumber)
            : await repository.findByVatId(identifier.vatId)
      return Result.fromOption(found, () => ({ _tag: 'NotFoundByIdentifier' as const, identifier }))
    },

    listCustomers: (filter = {}) => repository.search(filter),

    approve: (id, actor = CustomerActor.System) =>
      modify(
        id,
        (c, now) => Customer.approve(c, actor, now),
        (_, c, now) => ({ _tag: 'CustomerApproved', customerId: c.id, occurredAt: now }),
      ),

    suspend: (id, reason, by, byName) =>
      modify(id, (c, now) => Customer.suspend(c, reason, by, actorOf(by, byName), now)),

    deactivate: (id, reason, by, byName) =>
      modify(id, (c, now) => Customer.deactivate(c, reason, by, actorOf(by, byName), now)),

    changeTier: (id, newTier, actor = CustomerActor.System) =>
      modify(
        id,
        (c, now) => ok(Customer.withTier(c, newTier, actor, now)),
        ({ tier: previousTier }, _, now) =>
          previousTier === newTier
            ? undefined
            : { _tag: 'CustomerTierChanged', customerId: id, previousTier, newTier, occurredAt: now },
      ),

    grantPaymentTerms: (id, terms, actor = CustomerActor.System) =>
      modify(id, (c, now) => Customer.withPaymentTerms(c, terms, actor, now)),

    updateProfile: cmd =>
      modify(cmd.id, async (c, now) => {
        const { email } = cmd.contact
        if (email !== c.contact.email) {
          const owner = await repository.findByEmail(email)
          if (owner && owner.id !== cmd.id) return err({ _tag: 'EmailAlreadyRegistered', email })
        }
        return Customer.updateProfile(c, cmd, now)
      }),

    updateAddresses: cmd => modify(cmd.id, (c, now) => ok(Customer.updateAddresses(c, cmd, now))),

    addNote: (id, text, by, byName) =>
      modify(id, (c, now) => ok(Customer.addNote(c, text, by, actorOf(by, byName), now))),
  }
}
