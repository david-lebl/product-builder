package mpbuilder.app
package dev

import kyo.*
import mpbuilder.artwork.wiring.ArtworkWiring
import mpbuilder.customers.CompanyRegistry
import mpbuilder.customers.ares.AresCompanyRegistry
import mpbuilder.customers.sample.SampleCompanyRegistry
import mpbuilder.customers.wiring.CustomerWiring
import mpbuilder.identity.{IdentityService, Principal, RegisterPasswordCmd}
import mpbuilder.identity.sample.SampleIdentity
import mpbuilder.notifications.{NotificationChannel, NotificationSender}
import mpbuilder.notifications.email.{EmailEnvelopeConfig, EmailNotificationSender}
import mpbuilder.notifications.templates.EmailNotificationRenderer
import mpbuilder.ordering.wiring.OrderingWiring
import mpbuilder.platform.db.{Database, DbError}
import mpbuilder.platform.mail.{FileDropMailClient, FilteredMailClient, SmtpClient}
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*

/** Local development runtimes (`MemoryMain` & `DevPostgresMain`) and full demo database seeder. */
object DevRuntime:

  def companyRegistry(mode: CompanyRegistryMode)(using Frame): CompanyRegistry < Sync =
    mode match
      case CompanyRegistryMode.Ares   => CompanyRegistry.cached(AresCompanyRegistry())
      case CompanyRegistryMode.Sample => SampleCompanyRegistry.registry

  def notificationSender(
      mode: DevMailMode,
      envelope: EmailEnvelopeConfig,
      allowedSuffixes: List[String] = Nil,
  ): NotificationSender =
    mode match
      case DevMailMode.Log => NotificationSender.logging
      case DevMailMode.File(dir) =>
        val client = FilteredMailClient.wrap(new FileDropMailClient(dir), allowedSuffixes)
        NotificationSender.byChannel(Map(NotificationChannel.Email -> new EmailNotificationSender(client, envelope)))
      case DevMailMode.Smtp(cfg) =>
        val client = FilteredMailClient.wrap(new SmtpClient(cfg), allowedSuffixes)
        NotificationSender.byChannel(Map(NotificationChannel.Email -> new EmailNotificationSender(client, envelope)))

  /** Zero-DB in-memory sample showcase runtime behind HTTP. */
  def memory(cfg: MemoryConfig)(using Frame): AppRuntime < Async =
    val policy = cfg.artworkPolicy
    companyRegistry(cfg.companyRegistry).map { registry =>
      SampleShowcaseRuntime.make(
        blobStorage = BlobStorage.inMemory(publicBaseUrl = Some(cfg.blobPublicBaseUrl), maxBytes = policy.maxFileBytes),
        storagePolicy = policy,
        companyRegistry = registry,
        notificationRenderer = new EmailNotificationRenderer(cfg.branding),
        notificationSender = notificationSender(cfg.mail, cfg.emailEnvelope, cfg.mailAllowSuffixes),
      )
    }.map { rt =>
      AppRuntime(rt.storefront, rt.backoffice, rt.identity, rt.notifications, rt.blobs, "memory", () => ())
    }

  /** Registers demo customer & staff password credentials (idempotent). Returns how many were new. */
  def seedDemoCredentials(svc: IdentityService): Int < Async =
    val customers = SampleIdentity.demoCustomerLogins.map { case (cid, name, email) =>
      RegisterPasswordCmd(Principal.Customer(cid, NonEmptyString.unsafe(name), email), email, SampleIdentity.demoCustomerPassword)
    }
    val staff = SampleIdentity.demoStaff.map(emp => RegisterPasswordCmd(emp, emp.email, SampleIdentity.demoEmployeePassword))
    Kyo.foldLeft(customers ++ staff)(0)((n, cmd) => svc.registerPasswordCredential(cmd).either.map(r => if r.isRight then n + 1 else n))

  /** Full local-dev DB seeder: catalog & pricing bootstrap PLUS demo customers, orders, artwork & logins (idempotent). */
  def seedDemoIfEmpty(db: Database, identity: IdentityService)(using Frame): Unit < Async =
    for
      (catalog, pricing) <- PostgresRuntime.seedCatalogAndPricingIfEmpty(db)
      customers          <- CustomerWiring.seedIfEmpty(db)
      ordering           <- OrderingWiring.seedIfEmpty(db)
      artwork            <- ArtworkWiring.seedIfEmpty(db)
      logins             <- seedDemoCredentials(identity)
      _                  <- Log.info(
                              s"Dev DB seeder: catalog=$catalog pricing=$pricing customers=$customers ordering=$ordering " +
                                s"artwork=$artwork newCredentials=$logins"
                            )
    yield ()

  /** Local PostgreSQL runtime with optional full demo seeding. */
  def postgres(cfg: DevPostgresConfig)(using Frame): AppRuntime < (Async & Scope & Abort[DbError]) =
    for
      registry <- companyRegistry(cfg.companyRegistry)
      svc      <- PostgresRuntime.init(
                    dbConfig = cfg.db,
                    blobDir = cfg.blobDir,
                    blobPublicBaseUrl = cfg.blobPublicBaseUrl,
                    artworkPolicy = cfg.artworkPolicy,
                    companyRegistry = registry,
                    notificationRenderer = new EmailNotificationRenderer(cfg.branding),
                    notificationSender = notificationSender(cfg.mail, cfg.emailEnvelope, cfg.mailAllowSuffixes),
                    seedCatalogAndPricing = false, // handled below (with or without demo data)
                  )
      _        <- if cfg.seedDemoData then seedDemoIfEmpty(svc.db, svc.identity)
                  else PostgresRuntime.seedCatalogAndPricingIfEmpty(svc.db).unit
    yield svc.toAppRuntime
