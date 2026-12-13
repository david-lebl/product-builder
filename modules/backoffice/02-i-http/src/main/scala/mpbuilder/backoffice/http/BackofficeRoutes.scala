package mpbuilder.backoffice
package http

import api.*
import api.BackofficeEndpoints as E
import mpbuilder.api.{UploadInstruction, UploadReceipt}
import mpbuilder.api.ApiTapir.{ApiFailure, apiFailure}
import mpbuilder.api.server.ApiServer.*
import mpbuilder.identity.*
import mpbuilder.shared.*
import sttp.tapir.AnyEndpoint
import sttp.tapir.ztapir.*
import zio.*
import zio.http.*

/** Inbound HTTP adapter: Tapir → zio-http routes for `/api/v1/admin`, bound to `BackofficeFacade`.
  * Every route except login requires `Authorization: Bearer <staff SessionToken>`; role checks
  * (Operator / Prepress / Manager / Admin) are enforced by the facade.
  */
final class BackofficeRoutes private[backoffice] (
    f: BackofficeFacade,
    /** Applied to the upload routes — announcing a file and receiving its parts (rate limiting). */
    uploadLimit: HandlerAspect[Any, Unit],
    /** Size of upload parts (`ArtworkStoragePolicy.uploadPartSize`). */
    uploadPartSize: ByteSize
):

  private def fail(e: BackofficeError): ApiFailure[BackofficeError] =
    apiFailure(e, e.message)

  private def run[A](v: IO[BackofficeError, A]): IO[ApiFailure[BackofficeError], A] =
    v.mapError(fail)

  /** Resolves the bearer token (401 `Unauthenticated` when absent) before running `fn`. */
  private def authed[A](header: Option[String])(
      fn: SessionToken => IO[ApiFailure[BackofficeError], A]
  ): IO[ApiFailure[BackofficeError], A] =
    bearerToken(header) match
      case Some(token) => fn(token)
      case None        => ZIO.fail(fail(BackofficeError.Unauthenticated()))

  private val standardEndpoints: List[ZServerEndpoint[Any, Any]] = List(
    // ── Auth
    E.loginStaff.zServerLogic(body => run(f.loginStaff(body.email, body.password))),
    E.validateStaffSession.zServerLogic(auth => authed(auth)(t => run(f.validateStaffSession(t)))),
    E.logoutStaff.zServerLogic(auth => authed(auth)(t => run(f.logoutStaff(t)).unit)),
    // ── Dashboard
    E.getDashboardSummary.zServerLogic(auth => authed(auth)(t => run(f.getDashboardSummary(t)))),
    // ── Orders
    E.listOrders.zServerLogic { case (auth, body) => authed(auth)(t => run(f.listOrders(t, body))) },
    E.editOrderLine.zServerLogic { case (auth, body) => authed(auth)(t => run(f.editOrderLine(t, body))) },
    E.getOrder.zServerLogic { case (orderId, auth) => authed(auth)(t => run(f.getOrder(t, orderId))) },
    E.acceptOrder.zServerLogic { case (orderId, auth, body) =>
      authed(auth)(t => run(f.acceptOrder(t, orderId, body.note)))
    },
    E.putOrderOnHold.zServerLogic { case (orderId, auth, body) =>
      authed(auth)(t => run(f.putOrderOnHold(t, orderId, body.reason)))
    },
    E.resumeOrderFromHold.zServerLogic { case (orderId, auth, body) =>
      authed(auth)(t => run(f.resumeOrderFromHold(t, orderId, body.note)))
    },
    E.advanceOrderStage.zServerLogic { case (orderId, auth, body) =>
      authed(auth)(t => run(f.advanceOrderStage(t, orderId, body.target, body.note)))
    },
    E.confirmOrderPayment.zServerLogic { case (orderId, auth, body) =>
      authed(auth)(t => run(f.confirmOrderPayment(t, orderId, body.note)))
    },
    E.markOrderPaymentStatus.zServerLogic { case (orderId, auth, body) =>
      authed(auth)(t => run(f.markOrderPaymentStatus(t, orderId, body.status, body.note)))
    },
    E.cancelOrder.zServerLogic { case (orderId, auth, body) =>
      authed(auth)(t => run(f.cancelOrder(t, orderId, body.reason)))
    },
    E.addOrderInternalNote.zServerLogic { case (orderId, auth, body) =>
      authed(auth)(t => run(f.addOrderInternalNote(t, orderId, body.text)))
    },
    // ── Artwork
    E.listOrderArtwork.zServerLogic { case (orderId, auth) => authed(auth)(t => run(f.listOrderArtwork(t, orderId))) },
    E.approveArtwork.zServerLogic { case (artworkId, auth, body) =>
      authed(auth)(t => run(f.approveArtwork(t, artworkId, body.overrideFailures)))
    },
    E.requestArtworkChanges.zServerLogic { case (artworkId, auth, body) =>
      authed(auth)(t => run(f.requestArtworkChanges(t, artworkId, body.text)))
    },
    E.rejectArtwork.zServerLogic { case (artworkId, auth, body) =>
      authed(auth)(t => run(f.rejectArtwork(t, artworkId, body.reason)))
    },
    E.uploadStaffArtworkRevision.zServerLogic { case (orderId, artworkId, auth, body) =>
      authed(auth)(t => run(f.uploadStaffArtworkRevision(t, orderId, artworkId, body)))
    },
    E.uploadStaffOrderLineArtwork.zServerLogic { case (orderId, auth, body) =>
      authed(auth)(t => run(f.uploadStaffOrderLineArtwork(t, orderId, body.lineIndex, body.componentKey, body.payload)))
    },
    E.rerunArtworkPreflight.zServerLogic { case (orderId, artworkId, auth) =>
      authed(auth)(t => run(f.rerunArtworkPreflight(t, orderId, artworkId)))
    },
    // ── Production
    E.listProductionProfiles.zServerLogic(auth => authed(auth)(t => run(f.listProductionProfiles(t)))),
    E.listOrderDesignSnapshots.zServerLogic { case (orderId, auth) =>
      authed(auth)(t => run(f.listOrderDesignSnapshots(t, orderId)))
    },
    E.listOrderProductionOutputs.zServerLogic { case (orderId, auth) =>
      authed(auth)(t => run(f.listOrderProductionOutputs(t, orderId)))
    },
    E.generateProductionPdf.zServerLogic { case (orderId, auth, r) =>
      authed(auth)(t => run(f.generateProductionPdf(t, orderId, r.snapshotId, r.profileId)))
    },
    E.downloadProductionFile.zServerLogic { case (outputId, role, auth) =>
      authed(auth) { t =>
        run(f.downloadProductionFile(t, outputId, role)).flatMap { case (file, content) =>
          BlobStorage
            .collect(content.body)
            .mapError(e =>
              fail(BackofficeError.DesignFailure(mpbuilder.design.DesignError.StorageUnavailable(e.message)))
            )
            .map { bytes =>
              val fileName = file.fileName.value.replaceAll("[^A-Za-z0-9._-]", "_")
              (
                bytes,
                Some(content.info.contentType.value),
                Some(s"""attachment; filename="$fileName""""),
                Some("nosniff"),
                Some("private, no-store")
              )
            }
        }
      }
    },
    // ── Catalog
    E.getCatalog.zServerLogic(auth => authed(auth)(t => run(f.getCatalog(t)))),
    E.getRuleset.zServerLogic(auth => authed(auth)(t => run(f.getRuleset(t)))),
    E.upsertCategory.zServerLogic { case (auth, body) => authed(auth)(t => run(f.upsertCategory(t, body))) },
    E.deleteCategory.zServerLogic { case (id, auth) => authed(auth)(t => run(f.deleteCategory(t, id))) },
    E.upsertMaterial.zServerLogic { case (auth, body) => authed(auth)(t => run(f.upsertMaterial(t, body))) },
    E.deleteMaterial.zServerLogic { case (id, auth) => authed(auth)(t => run(f.deleteMaterial(t, id))) },
    E.upsertFinish.zServerLogic { case (auth, body) => authed(auth)(t => run(f.upsertFinish(t, body))) },
    E.deleteFinish.zServerLogic { case (id, auth) => authed(auth)(t => run(f.deleteFinish(t, id))) },
    E.upsertPrintingMethod.zServerLogic { case (auth, body) =>
      authed(auth)(t => run(f.upsertPrintingMethod(t, body)))
    },
    E.deletePrintingMethod.zServerLogic { case (id, auth) => authed(auth)(t => run(f.deletePrintingMethod(t, id))) },
    E.upsertShowcaseListing.zServerLogic { case (auth, body) =>
      authed(auth)(t => run(f.upsertShowcaseListing(t, body)))
    },
    E.deleteShowcaseListing.zServerLogic { case (categoryId, auth) =>
      authed(auth)(t => run(f.deleteShowcaseListing(t, categoryId)))
    },
    E.upsertRule.zServerLogic { case (auth, body) => authed(auth)(t => run(f.upsertRule(t, body))) },
    E.deleteRule.zServerLogic { case (id, auth) => authed(auth)(t => run(f.deleteRule(t, id))) },
    // ── Pricing
    E.listPricelists.zServerLogic(auth => authed(auth)(t => run(f.listPricelists(t)))),
    E.savePricelist.zServerLogic { case (auth, body) => authed(auth)(t => run(f.savePricelist(t, body))) },
    E.listAgreements.zServerLogic(auth => authed(auth)(t => run(f.listAgreements(t)))),
    E.saveAgreement.zServerLogic { case (auth, body) => authed(auth)(t => run(f.saveAgreement(t, body))) },
    E.deleteAgreement.zServerLogic { case (auth, body) =>
      authed(auth)(t => run(f.deleteAgreement(t, body.target, body.currency)).unit)
    },
    E.listPromoCodes.zServerLogic(auth => authed(auth)(t => run(f.listPromoCodes(t)))),
    E.savePromoCode.zServerLogic { case (auth, body) => authed(auth)(t => run(f.savePromoCode(t, body))) },
    E.setPromoCodeActive.zServerLogic { case (id, auth, body) =>
      authed(auth)(t => run(f.setPromoCodeActive(t, id, body.active)))
    },
    E.deletePromoCode.zServerLogic { case (id, auth) => authed(auth)(t => run(f.deletePromoCode(t, id)).unit) },
    E.listCostSheets.zServerLogic(auth => authed(auth)(t => run(f.listCostSheets(t)))),
    E.saveCostSheet.zServerLogic { case (auth, body) => authed(auth)(t => run(f.saveCostSheet(t, body))) },
    E.simulateMargin.zServerLogic { case (auth, body) => authed(auth)(t => run(f.simulateMargin(t, body))) },
    // ── Customers
    E.listCustomers.zServerLogic { case (auth, body) => authed(auth)(t => run(f.listCustomers(t, body))) },
    E.updateCustomerProfile.zServerLogic { case (auth, body) =>
      authed(auth)(t => run(f.updateCustomerProfile(t, body)))
    },
    E.getCustomerDetail.zServerLogic { case (customerId, auth) =>
      authed(auth)(t => run(f.getCustomerDetail(t, customerId)))
    },
    E.lookupCompany.zServerLogic { case (query, auth) => authed(auth)(t => run(f.lookupCompany(t, query))) },
    E.registerCustomer.zServerLogic { case (auth, body) => authed(auth)(t => run(f.registerCustomer(t, body))) },
    E.approveCustomer.zServerLogic { case (customerId, auth) =>
      authed(auth)(t => run(f.approveCustomer(t, customerId)))
    },
    E.suspendCustomer.zServerLogic { case (customerId, auth, body) =>
      authed(auth)(t => run(f.suspendCustomer(t, customerId, body.reason)))
    },
    E.deactivateCustomer.zServerLogic { case (customerId, auth, body) =>
      authed(auth)(t => run(f.deactivateCustomer(t, customerId, body.reason)))
    },
    E.changeCustomerTier.zServerLogic { case (customerId, auth, body) =>
      authed(auth)(t => run(f.changeCustomerTier(t, customerId, body.tier)))
    },
    E.grantCustomerPaymentTerms.zServerLogic { case (customerId, auth, body) =>
      authed(auth)(t => run(f.grantCustomerPaymentTerms(t, customerId, body)))
    },
    E.addCustomerNote.zServerLogic { case (customerId, auth, body) =>
      authed(auth)(t => run(f.addCustomerNote(t, customerId, body.text)))
    },
    // ── Staff
    E.listStaffMembers.zServerLogic(auth => authed(auth)(t => run(f.listStaffMembers(t)))),
    E.createStaffMember.zServerLogic { case (auth, body) => authed(auth)(t => run(f.createStaffMember(t, body))) },
    E.resetStaffPassword.zServerLogic { case (auth, body) =>
      authed(auth)(t => run(f.resetStaffPassword(t, body.email, body.newPassword)).unit)
    },
    E.updateStaffRoles.zServerLogic { case (employeeId, auth, body) =>
      authed(auth)(t => run(f.updateStaffRoles(t, employeeId, body.roles)))
    },
    E.setStaffActive.zServerLogic { case (employeeId, auth, body) =>
      authed(auth)(t => run(f.setStaffActive(t, employeeId, body.active)))
    },
    // ── Settings
    E.getStoreDeliverySettings.zServerLogic(auth => authed(auth)(t => run(f.getStoreDeliverySettings(t)))),
    E.upsertPickupLocation.zServerLogic { case (auth, body) =>
      authed(auth)(t => run(f.upsertPickupLocation(t, body)))
    },
    E.deletePickupLocation.zServerLogic { case (id, auth) => authed(auth)(t => run(f.deletePickupLocation(t, id))) },
    E.upsertCourierOption.zServerLogic { case (auth, body) =>
      authed(auth)(t => run(f.upsertCourierOption(t, body)))
    },
    E.deleteCourierOption.zServerLogic { case (currency, id, auth) =>
      authed(auth)(t => run(f.deleteCourierOption(t, currency, id)))
    },
    E.upsertBankAccount.zServerLogic { case (currency, auth, body) =>
      authed(auth)(t => run(f.upsertBankAccount(t, currency, body)))
    }
  )

  private val uploadEndpoints: List[ZServerEndpoint[Any, Any]] = List(
    E.beginUpload.zServerLogic { case (auth, r) =>
      authed(auth) { t =>
        run(f.beginUpload(t, r.purpose, r.fileName, r.sizeBytes))
          .map(ticket => UploadInstruction.of(ticket, BackofficeApi.uploadParts))
      }
    },
    E.receiveUpload.zServerLogic { case (uploadId, part, auth, bytes) =>
      authed(auth)(t => run(f.receiveUpload(t, uploadId, part, BlobStorage.streamOf(bytes)).map(UploadReceipt.of)))
    }
  )

  private val uploadsPath      = s"${BackofficeApi.Base}/uploads"
  private val uploadPartsStart = s"${BackofficeApi.Base}/uploads/"

  /** Every backoffice route; [[endpoints]] lists the documented ones (for OpenAPI). */
  lazy val routes: Routes[Any, Response] =
    toRoutes(standardEndpoints ++ uploadEndpoints) @@
      throttleWhen(uploadLimit)(req =>
        (req.method == Method.POST && req.path.encode == uploadsPath) ||
          (req.method == Method.PUT && req.path.encode.startsWith(uploadPartsStart))
      )

  def endpoints: List[AnyEndpoint] = E.all

object BackofficeRoutes:
  /** Public constructor for composition roots: routes over any `BackofficeFacade`. */
  def apply(
      facade: BackofficeFacade,
      uploadLimit: HandlerAspect[Any, Unit],
      uploadPartSize: ByteSize
  ): BackofficeRoutes =
    new BackofficeRoutes(facade, uploadLimit, uploadPartSize)
