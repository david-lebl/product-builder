package mpbuilder.backoffice
package http

import api.*
import api.BackofficeEndpoints as E
import mpbuilder.api.{UploadInstruction, UploadReceipt}
import mpbuilder.api.ApiTapir.{ApiFailure, apiFailure}
import mpbuilder.api.server.ApiServer.{bearerToken, throttleWhen}
import mpbuilder.identity.*
import mpbuilder.shared.*
import sttp.model.Method
import sttp.shared.Identity
import sttp.tapir.AnyEndpoint
import sttp.tapir.model.ServerRequest
import sttp.tapir.server.ServerEndpoint
import sttp.tapir.server.interceptor.RequestInterceptor

/** Inbound HTTP adapter: Tapir → direct-style (`Identity`) server endpoints for `/api/v1/admin`, bound to
  * `BackofficeFacade`. Every route except login requires `Authorization: Bearer <staff SessionToken>`; role checks
  * (Operator / Prepress / Manager / Admin) are enforced by the facade.
  */
final class BackofficeRoutes private[backoffice] (
    f: BackofficeFacade,
    /** Applied to the upload routes — announcing a file and receiving its parts (rate limiting). */
    uploadLimit: RequestInterceptor[Identity],
    /** Size of upload parts (`ArtworkStoragePolicy.uploadPartSize`). */
    uploadPartSize: ByteSize
):

  private def fail(e: BackofficeError): ApiFailure[BackofficeError] =
    apiFailure(e, e.message)

  private def run[A](v: Either[BackofficeError, A]): Either[ApiFailure[BackofficeError], A] =
    v.left.map(fail)

  /** Resolves the bearer token (401 `Unauthenticated` when absent) before running `fn`. */
  private def authed[A](header: Option[String])(
      fn: SessionToken => Either[ApiFailure[BackofficeError], A]
  ): Either[ApiFailure[BackofficeError], A] =
    bearerToken(header) match
      case Some(token) => fn(token)
      case None        => Left(fail(BackofficeError.Unauthenticated()))

  private val standardEndpoints: List[ServerEndpoint[Any, Identity]] = List(
    // ── Auth
    E.loginStaff.serverLogic[Identity](body => run(f.loginStaff(body.email, body.password))),
    E.validateStaffSession.serverLogic[Identity](auth => authed(auth)(t => run(f.validateStaffSession(t)))),
    E.logoutStaff.serverLogic[Identity](auth => authed(auth)(t => Right(f.logoutStaff(t)))),
    // ── Dashboard
    E.getDashboardSummary.serverLogic[Identity](auth => authed(auth)(t => run(f.getDashboardSummary(t)))),
    // ── Orders
    E.listOrders.serverLogic[Identity] { case (auth, body) => authed(auth)(t => run(f.listOrders(t, body))) },
    E.editOrderLine.serverLogic[Identity] { case (auth, body) => authed(auth)(t => run(f.editOrderLine(t, body))) },
    E.getOrder.serverLogic[Identity] { case (orderId, auth) => authed(auth)(t => run(f.getOrder(t, orderId))) },
    E.acceptOrder.serverLogic[Identity] { case (orderId, auth, body) =>
      authed(auth)(t => run(f.acceptOrder(t, orderId, body.note)))
    },
    E.putOrderOnHold.serverLogic[Identity] { case (orderId, auth, body) =>
      authed(auth)(t => run(f.putOrderOnHold(t, orderId, body.reason)))
    },
    E.resumeOrderFromHold.serverLogic[Identity] { case (orderId, auth, body) =>
      authed(auth)(t => run(f.resumeOrderFromHold(t, orderId, body.note)))
    },
    E.advanceOrderStage.serverLogic[Identity] { case (orderId, auth, body) =>
      authed(auth)(t => run(f.advanceOrderStage(t, orderId, body.target, body.note)))
    },
    E.confirmOrderPayment.serverLogic[Identity] { case (orderId, auth, body) =>
      authed(auth)(t => run(f.confirmOrderPayment(t, orderId, body.note)))
    },
    E.markOrderPaymentStatus.serverLogic[Identity] { case (orderId, auth, body) =>
      authed(auth)(t => run(f.markOrderPaymentStatus(t, orderId, body.status, body.note)))
    },
    E.cancelOrder.serverLogic[Identity] { case (orderId, auth, body) =>
      authed(auth)(t => run(f.cancelOrder(t, orderId, body.reason)))
    },
    E.addOrderInternalNote.serverLogic[Identity] { case (orderId, auth, body) =>
      authed(auth)(t => run(f.addOrderInternalNote(t, orderId, body.text)))
    },
    // ── Artwork
    E.listOrderArtwork.serverLogic[Identity] { case (orderId, auth) =>
      authed(auth)(t => run(f.listOrderArtwork(t, orderId)))
    },
    E.approveArtwork.serverLogic[Identity] { case (artworkId, auth, body) =>
      authed(auth)(t => run(f.approveArtwork(t, artworkId, body.overrideFailures)))
    },
    E.requestArtworkChanges.serverLogic[Identity] { case (artworkId, auth, body) =>
      authed(auth)(t => run(f.requestArtworkChanges(t, artworkId, body.text)))
    },
    E.rejectArtwork.serverLogic[Identity] { case (artworkId, auth, body) =>
      authed(auth)(t => run(f.rejectArtwork(t, artworkId, body.reason)))
    },
    E.uploadStaffArtworkRevision.serverLogic[Identity] { case (orderId, artworkId, auth, body) =>
      authed(auth)(t => run(f.uploadStaffArtworkRevision(t, orderId, artworkId, body)))
    },
    E.uploadStaffOrderLineArtwork.serverLogic[Identity] { case (orderId, auth, body) =>
      authed(auth)(t => run(f.uploadStaffOrderLineArtwork(t, orderId, body.lineIndex, body.componentKey, body.payload)))
    },
    E.rerunArtworkPreflight.serverLogic[Identity] { case (orderId, artworkId, auth) =>
      authed(auth)(t => run(f.rerunArtworkPreflight(t, orderId, artworkId)))
    },
    // ── Production
    E.listProductionProfiles.serverLogic[Identity](auth => authed(auth)(t => run(f.listProductionProfiles(t)))),
    E.listOrderDesignSnapshots.serverLogic[Identity] { case (orderId, auth) =>
      authed(auth)(t => run(f.listOrderDesignSnapshots(t, orderId)))
    },
    E.listOrderProductionOutputs.serverLogic[Identity] { case (orderId, auth) =>
      authed(auth)(t => run(f.listOrderProductionOutputs(t, orderId)))
    },
    E.generateProductionPdf.serverLogic[Identity] { case (orderId, auth, r) =>
      authed(auth)(t => run(f.generateProductionPdf(t, orderId, r.snapshotId, r.profileId)))
    },
    E.downloadProductionFile.serverLogic[Identity] { case (outputId, role, auth) =>
      authed(auth) { t =>
        run(f.downloadProductionFile(t, outputId, role)).flatMap { case (file, content) =>
          BlobStorage
            .collect(content.body)
            .left
            .map(e => fail(BackofficeError.DesignFailure(mpbuilder.design.DesignError.StorageUnavailable(e.message))))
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
    E.getCatalog.serverLogic[Identity](auth => authed(auth)(t => run(f.getCatalog(t)))),
    E.getRuleset.serverLogic[Identity](auth => authed(auth)(t => run(f.getRuleset(t)))),
    E.upsertCategory.serverLogic[Identity] { case (auth, body) => authed(auth)(t => run(f.upsertCategory(t, body))) },
    E.deleteCategory.serverLogic[Identity] { case (id, auth) => authed(auth)(t => run(f.deleteCategory(t, id))) },
    E.upsertMaterial.serverLogic[Identity] { case (auth, body) => authed(auth)(t => run(f.upsertMaterial(t, body))) },
    E.deleteMaterial.serverLogic[Identity] { case (id, auth) => authed(auth)(t => run(f.deleteMaterial(t, id))) },
    E.upsertFinish.serverLogic[Identity] { case (auth, body) => authed(auth)(t => run(f.upsertFinish(t, body))) },
    E.deleteFinish.serverLogic[Identity] { case (id, auth) => authed(auth)(t => run(f.deleteFinish(t, id))) },
    E.upsertPrintingMethod.serverLogic[Identity] { case (auth, body) =>
      authed(auth)(t => run(f.upsertPrintingMethod(t, body)))
    },
    E.deletePrintingMethod.serverLogic[Identity] { case (id, auth) =>
      authed(auth)(t => run(f.deletePrintingMethod(t, id)))
    },
    E.upsertShowcaseListing.serverLogic[Identity] { case (auth, body) =>
      authed(auth)(t => run(f.upsertShowcaseListing(t, body)))
    },
    E.deleteShowcaseListing.serverLogic[Identity] { case (categoryId, auth) =>
      authed(auth)(t => run(f.deleteShowcaseListing(t, categoryId)))
    },
    E.upsertRule.serverLogic[Identity] { case (auth, body) => authed(auth)(t => run(f.upsertRule(t, body))) },
    E.deleteRule.serverLogic[Identity] { case (id, auth) => authed(auth)(t => run(f.deleteRule(t, id))) },
    // ── Pricing
    E.listPricelists.serverLogic[Identity](auth => authed(auth)(t => run(f.listPricelists(t)))),
    E.savePricelist.serverLogic[Identity] { case (auth, body) => authed(auth)(t => run(f.savePricelist(t, body))) },
    E.listAgreements.serverLogic[Identity](auth => authed(auth)(t => run(f.listAgreements(t)))),
    E.saveAgreement.serverLogic[Identity] { case (auth, body) => authed(auth)(t => run(f.saveAgreement(t, body))) },
    E.deleteAgreement.serverLogic[Identity] { case (auth, body) =>
      authed(auth)(t => run(f.deleteAgreement(t, body.target, body.currency)))
    },
    E.listPromoCodes.serverLogic[Identity](auth => authed(auth)(t => run(f.listPromoCodes(t)))),
    E.savePromoCode.serverLogic[Identity] { case (auth, body) => authed(auth)(t => run(f.savePromoCode(t, body))) },
    E.setPromoCodeActive.serverLogic[Identity] { case (id, auth, body) =>
      authed(auth)(t => run(f.setPromoCodeActive(t, id, body.active)))
    },
    E.deletePromoCode.serverLogic[Identity] { case (id, auth) => authed(auth)(t => run(f.deletePromoCode(t, id))) },
    E.listCostSheets.serverLogic[Identity](auth => authed(auth)(t => run(f.listCostSheets(t)))),
    E.saveCostSheet.serverLogic[Identity] { case (auth, body) => authed(auth)(t => run(f.saveCostSheet(t, body))) },
    E.simulateMargin.serverLogic[Identity] { case (auth, body) => authed(auth)(t => run(f.simulateMargin(t, body))) },
    // ── Customers
    E.listCustomers.serverLogic[Identity] { case (auth, body) => authed(auth)(t => run(f.listCustomers(t, body))) },
    E.updateCustomerProfile.serverLogic[Identity] { case (auth, body) =>
      authed(auth)(t => run(f.updateCustomerProfile(t, body)))
    },
    E.getCustomerDetail.serverLogic[Identity] { case (customerId, auth) =>
      authed(auth)(t => run(f.getCustomerDetail(t, customerId)))
    },
    E.lookupCompany.serverLogic[Identity] { case (query, auth) => authed(auth)(t => run(f.lookupCompany(t, query))) },
    E.registerCustomer.serverLogic[Identity] { case (auth, body) =>
      authed(auth)(t => run(f.registerCustomer(t, body)))
    },
    E.approveCustomer.serverLogic[Identity] { case (customerId, auth) =>
      authed(auth)(t => run(f.approveCustomer(t, customerId)))
    },
    E.suspendCustomer.serverLogic[Identity] { case (customerId, auth, body) =>
      authed(auth)(t => run(f.suspendCustomer(t, customerId, body.reason)))
    },
    E.deactivateCustomer.serverLogic[Identity] { case (customerId, auth, body) =>
      authed(auth)(t => run(f.deactivateCustomer(t, customerId, body.reason)))
    },
    E.changeCustomerTier.serverLogic[Identity] { case (customerId, auth, body) =>
      authed(auth)(t => run(f.changeCustomerTier(t, customerId, body.tier)))
    },
    E.grantCustomerPaymentTerms.serverLogic[Identity] { case (customerId, auth, body) =>
      authed(auth)(t => run(f.grantCustomerPaymentTerms(t, customerId, body)))
    },
    E.addCustomerNote.serverLogic[Identity] { case (customerId, auth, body) =>
      authed(auth)(t => run(f.addCustomerNote(t, customerId, body.text)))
    },
    // ── Staff
    E.listStaffMembers.serverLogic[Identity](auth => authed(auth)(t => run(f.listStaffMembers(t)))),
    E.createStaffMember.serverLogic[Identity] { case (auth, body) =>
      authed(auth)(t => run(f.createStaffMember(t, body)))
    },
    E.resetStaffPassword.serverLogic[Identity] { case (auth, body) =>
      authed(auth)(t => run(f.resetStaffPassword(t, body.email, body.newPassword)))
    },
    E.updateStaffRoles.serverLogic[Identity] { case (employeeId, auth, body) =>
      authed(auth)(t => run(f.updateStaffRoles(t, employeeId, body.roles)))
    },
    E.setStaffActive.serverLogic[Identity] { case (employeeId, auth, body) =>
      authed(auth)(t => run(f.setStaffActive(t, employeeId, body.active)))
    },
    // ── Settings
    E.getStoreDeliverySettings.serverLogic[Identity](auth => authed(auth)(t => run(f.getStoreDeliverySettings(t)))),
    E.upsertPickupLocation.serverLogic[Identity] { case (auth, body) =>
      authed(auth)(t => run(f.upsertPickupLocation(t, body)))
    },
    E.deletePickupLocation.serverLogic[Identity] { case (id, auth) =>
      authed(auth)(t => run(f.deletePickupLocation(t, id)))
    },
    E.upsertCourierOption.serverLogic[Identity] { case (auth, body) =>
      authed(auth)(t => run(f.upsertCourierOption(t, body)))
    },
    E.deleteCourierOption.serverLogic[Identity] { case (currency, id, auth) =>
      authed(auth)(t => run(f.deleteCourierOption(t, currency, id)))
    },
    E.upsertBankAccount.serverLogic[Identity] { case (currency, auth, body) =>
      authed(auth)(t => run(f.upsertBankAccount(t, currency, body)))
    }
  )

  private val uploadEndpoints: List[ServerEndpoint[Any, Identity]] = List(
    E.beginUpload.serverLogic[Identity] { case (auth, r) =>
      authed(auth) { t =>
        run(f.beginUpload(t, r.purpose, r.fileName, r.sizeBytes))
          .map(ticket => UploadInstruction.of(ticket, BackofficeApi.uploadParts))
      }
    },
    E.receiveUpload.serverLogic[Identity] { case (uploadId, part, auth, bytes) =>
      authed(auth)(t => run(f.receiveUpload(t, uploadId, part, BlobStorage.streamOf(bytes)).map(UploadReceipt.of)))
    }
  )

  private val uploadsPath      = s"${BackofficeApi.Base}/uploads"
  private val uploadPartsStart = s"${BackofficeApi.Base}/uploads/"

  private def requestPath(req: ServerRequest): String =
    "/" + req.pathSegments.mkString("/")

  /** Every backoffice server endpoint; [[endpoints]] lists the documented ones (for OpenAPI). */
  lazy val serverEndpoints: List[ServerEndpoint[Any, Identity]] =
    standardEndpoints ++ uploadEndpoints

  /** Rate-limiting interceptors guarding staged uploads. */
  lazy val interceptors: List[RequestInterceptor[Identity]] = List(
    throttleWhen(uploadLimit) { req =>
      val path = requestPath(req)
      (req.method == Method.POST && path == uploadsPath) ||
      (req.method == Method.PUT && path.startsWith(uploadPartsStart))
    }
  )

  def endpoints: List[AnyEndpoint] = E.all

object BackofficeRoutes:
  /** Public constructor for composition roots: server endpoints over any `BackofficeFacade`. */
  def apply(
      facade: BackofficeFacade,
      uploadLimit: RequestInterceptor[Identity],
      uploadPartSize: ByteSize
  ): BackofficeRoutes =
    new BackofficeRoutes(facade, uploadLimit, uploadPartSize)
