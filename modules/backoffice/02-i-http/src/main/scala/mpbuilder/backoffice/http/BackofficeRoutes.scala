package mpbuilder.backoffice
package http

import api.*
import api.BackofficeEndpoints as E
import cats.data.EitherT
import cats.effect.IO
import mpbuilder.api.ApiEndpoints.*
import mpbuilder.api.server.ApiServer.*
import mpbuilder.api.{UploadInstruction, UploadReceipt}
import mpbuilder.identity.SessionToken
import mpbuilder.shared.*
import sttp.capabilities.fs2.Fs2Streams
import sttp.model.Header
import sttp.tapir.server.ServerEndpoint

/** Inbound HTTP adapter: binds the shared [[BackofficeEndpoints]] (`/api/v1/admin`) to `BackofficeFacade`.
  * Every endpoint except login requires `Authorization: Bearer <staff SessionToken>`; role checks
  * (Operator / Prepress / Manager / Admin) are enforced by the facade.
  */
final class BackofficeRoutes private[backoffice] (
    f: BackofficeFacade,
    /** Size of upload parts (`ArtworkStoragePolicy.uploadPartSize`): the most of a refused part's body read to drop. */
    uploadPartSize: ByteSize
):
  private type Out[A] = IO[Either[Failure[BackofficeError], A]]

  private def run[A](v: EitherT[IO, BackofficeError, A]): Out[A] = v.leftMap(e => failure(e, e.message)).value
  private def ok[A](v: EitherT[IO, BackofficeError, A]): Out[A]  = run(v)
  private def ok[A](v: IO[A]): Out[A]                            = v.map(Right(_))

  /** Resolves the bearer token (401 `Unauthenticated` when absent) before running `fn`. */
  private def authed[A](token: Option[SessionToken])(fn: SessionToken => Out[A]): Out[A] =
    token match
      case Some(tok) => fn(tok)
      case None      =>
        val e = BackofficeError.Unauthenticated()
        IO.pure(Left(failure(e, e.message)))

  val endpoints: List[ServerEndpoint[Fs2Streams[IO], IO]] = List(
    E.loginStaff.serverLogic(body => ok(f.loginStaff(body.email, body.password))),
    E.validateStaffSession.serverLogic(authed(_)(t => ok(f.validateStaffSession(t)))),
    E.logoutStaff.serverLogic(authed(_)(t => ok(f.logoutStaff(t)))),
    E.getDashboardSummary.serverLogic(authed(_)(t => ok(f.getDashboardSummary(t)))),
    E.listOrders.serverLogic { (token, body) =>
      authed(token)(t => ok(f.listOrders(t, body)))
    },
    E.getOrder.serverLogic { (orderId, token) =>
      authed(token)(t => ok(f.getOrder(t, orderId)))
    },
    E.acceptOrder.serverLogic { (orderId, token, body) =>
      authed(token)(t => ok(f.acceptOrder(t, orderId, body.note)))
    },
    E.putOrderOnHold.serverLogic { (orderId, token, body) =>
      authed(token)(t => ok(f.putOrderOnHold(t, orderId, body.reason)))
    },
    E.resumeOrderFromHold.serverLogic { (orderId, token, body) =>
      authed(token)(t => ok(f.resumeOrderFromHold(t, orderId, body.note)))
    },
    E.advanceOrderStage.serverLogic { (orderId, token, body) =>
      authed(token)(t => ok(f.advanceOrderStage(t, orderId, body.target, body.note)))
    },
    E.confirmOrderPayment.serverLogic { (orderId, token, body) =>
      authed(token)(t => ok(f.confirmOrderPayment(t, orderId, body.note)))
    },
    E.markOrderPaymentStatus.serverLogic { (orderId, token, body) =>
      authed(token)(t => ok(f.markOrderPaymentStatus(t, orderId, body.status, body.note)))
    },
    E.editOrderLine.serverLogic { (token, body) =>
      authed(token)(t => ok(f.editOrderLine(t, body)))
    },
    E.cancelOrder.serverLogic { (orderId, token, body) =>
      authed(token)(t => ok(f.cancelOrder(t, orderId, body.reason)))
    },
    E.addOrderInternalNote.serverLogic { (orderId, token, body) =>
      authed(token)(t => ok(f.addOrderInternalNote(t, orderId, body.text)))
    },
    E.beginUpload.serverLogic { (token, body) =>
      authed(token)(t =>
        run(
          f.beginUpload(t, body.purpose, body.fileName, body.sizeBytes)
            .map(UploadInstruction.of(_, BackofficeApi.uploadParts))
        )
      )
    },
    E.receiveUploadBase
      .in(contentLength)
      .in(octets)
      .serverLogic { (uploadId, part, token, length, body) =>
        consumingBody(body, length, uploadPartSize)(b =>
          authed(token)(t => ok(f.receiveUpload(t, uploadId, part, b).map(UploadReceipt.of)))
        )
      },
    E.listOrderArtwork.serverLogic { (orderId, token) =>
      authed(token)(t => ok(f.listOrderArtwork(t, orderId)))
    },
    E.approveArtwork.serverLogic { (artworkId, token, body) =>
      authed(token)(t => ok(f.approveArtwork(t, artworkId, body.overrideFailures)))
    },
    E.requestArtworkChanges.serverLogic { (artworkId, token, body) =>
      authed(token)(t => ok(f.requestArtworkChanges(t, artworkId, body.text)))
    },
    E.rejectArtwork.serverLogic { (artworkId, token, body) =>
      authed(token)(t => ok(f.rejectArtwork(t, artworkId, body.reason)))
    },
    E.uploadStaffArtworkRevision.serverLogic { (orderId, artworkId, token, body) =>
      authed(token)(t => ok(f.uploadStaffArtworkRevision(t, orderId, artworkId, body)))
    },
    E.uploadStaffOrderLineArtwork.serverLogic { (orderId, token, body) =>
      authed(token)(t => ok(f.uploadStaffOrderLineArtwork(t, orderId, body.lineIndex, body.componentKey, body.payload)))
    },
    E.rerunArtworkPreflight.serverLogic { (orderId, artworkId, token) =>
      authed(token)(t => ok(f.rerunArtworkPreflight(t, orderId, artworkId)))
    },
    E.getCatalog.serverLogic(authed(_)(t => ok(f.getCatalog(t)))),
    E.getRuleset.serverLogic(authed(_)(t => ok(f.getRuleset(t)))),
    E.upsertCategory.serverLogic { (token, body) =>
      authed(token)(t => ok(f.upsertCategory(t, body)))
    },
    E.deleteCategory.serverLogic { (id, token) =>
      authed(token)(t => ok(f.deleteCategory(t, id)))
    },
    E.upsertMaterial.serverLogic { (token, body) =>
      authed(token)(t => ok(f.upsertMaterial(t, body)))
    },
    E.deleteMaterial.serverLogic { (id, token) =>
      authed(token)(t => ok(f.deleteMaterial(t, id)))
    },
    E.upsertFinish.serverLogic { (token, body) =>
      authed(token)(t => ok(f.upsertFinish(t, body)))
    },
    E.deleteFinish.serverLogic { (id, token) =>
      authed(token)(t => ok(f.deleteFinish(t, id)))
    },
    E.upsertPrintingMethod.serverLogic { (token, body) =>
      authed(token)(t => ok(f.upsertPrintingMethod(t, body)))
    },
    E.deletePrintingMethod.serverLogic { (id, token) =>
      authed(token)(t => ok(f.deletePrintingMethod(t, id)))
    },
    E.upsertShowcaseListing.serverLogic { (token, body) =>
      authed(token)(t => ok(f.upsertShowcaseListing(t, body)))
    },
    E.deleteShowcaseListing.serverLogic { (categoryId, token) =>
      authed(token)(t => ok(f.deleteShowcaseListing(t, categoryId)))
    },
    E.upsertRule.serverLogic { (token, body) =>
      authed(token)(t => ok(f.upsertRule(t, body)))
    },
    E.deleteRule.serverLogic { (id, token) =>
      authed(token)(t => ok(f.deleteRule(t, id)))
    },
    E.listPricelists.serverLogic(authed(_)(t => ok(f.listPricelists(t)))),
    E.savePricelist.serverLogic { (token, body) =>
      authed(token)(t => ok(f.savePricelist(t, body)))
    },
    E.listAgreements.serverLogic(authed(_)(t => ok(f.listAgreements(t)))),
    E.saveAgreement.serverLogic { (token, body) =>
      authed(token)(t => ok(f.saveAgreement(t, body)))
    },
    E.deleteAgreement.serverLogic { (token, body) =>
      authed(token)(t => run(f.deleteAgreement(t, body.target, body.currency)))
    },
    E.listPromoCodes.serverLogic(authed(_)(t => ok(f.listPromoCodes(t)))),
    E.savePromoCode.serverLogic { (token, body) =>
      authed(token)(t => ok(f.savePromoCode(t, body)))
    },
    E.setPromoCodeActive.serverLogic { (id, token, body) =>
      authed(token)(t => ok(f.setPromoCodeActive(t, id, body.active)))
    },
    E.deletePromoCode.serverLogic { (id, token) =>
      authed(token)(t => run(f.deletePromoCode(t, id)))
    },
    E.listCostSheets.serverLogic(authed(_)(t => ok(f.listCostSheets(t)))),
    E.saveCostSheet.serverLogic { (token, body) =>
      authed(token)(t => ok(f.saveCostSheet(t, body)))
    },
    E.simulateMargin.serverLogic { (token, body) =>
      authed(token)(t => ok(f.simulateMargin(t, body)))
    },
    E.listCustomers.serverLogic { (token, body) =>
      authed(token)(t => ok(f.listCustomers(t, body)))
    },
    E.getCustomerDetail.serverLogic { (customerId, token) =>
      authed(token)(t => ok(f.getCustomerDetail(t, customerId)))
    },
    E.lookupCompany.serverLogic { (query, token) =>
      authed(token)(t => ok(f.lookupCompany(t, query)))
    },
    E.registerCustomer.serverLogic { (token, body) =>
      authed(token)(t => ok(f.registerCustomer(t, body)))
    },
    E.approveCustomer.serverLogic { (customerId, token) =>
      authed(token)(t => ok(f.approveCustomer(t, customerId)))
    },
    E.suspendCustomer.serverLogic { (customerId, token, body) =>
      authed(token)(t => ok(f.suspendCustomer(t, customerId, body.reason)))
    },
    E.deactivateCustomer.serverLogic { (customerId, token, body) =>
      authed(token)(t => ok(f.deactivateCustomer(t, customerId, body.reason)))
    },
    E.changeCustomerTier.serverLogic { (customerId, token, body) =>
      authed(token)(t => ok(f.changeCustomerTier(t, customerId, body.tier)))
    },
    E.grantCustomerPaymentTerms.serverLogic { (customerId, token, body) =>
      authed(token)(t => ok(f.grantCustomerPaymentTerms(t, customerId, body)))
    },
    E.updateCustomerProfile.serverLogic { (token, body) =>
      authed(token)(t => ok(f.updateCustomerProfile(t, body)))
    },
    E.addCustomerNote.serverLogic { (customerId, token, body) =>
      authed(token)(t => ok(f.addCustomerNote(t, customerId, body.text)))
    },
    E.listStaffMembers.serverLogic(authed(_)(t => ok(f.listStaffMembers(t)))),
    E.createStaffMember.serverLogic { (token, body) =>
      authed(token)(t => ok(f.createStaffMember(t, body)))
    },
    E.updateStaffRoles.serverLogic { (employeeId, token, body) =>
      authed(token)(t => ok(f.updateStaffRoles(t, employeeId, body.roles)))
    },
    E.setStaffActive.serverLogic { (employeeId, token, body) =>
      authed(token)(t => ok(f.setStaffActive(t, employeeId, body.active)))
    },
    E.resetStaffPassword.serverLogic { (token, body) =>
      authed(token)(t => run(f.resetStaffPassword(t, body.email, body.newPassword)))
    },
    E.getStoreDeliverySettings.serverLogic(authed(_)(t => ok(f.getStoreDeliverySettings(t)))),
    E.upsertPickupLocation.serverLogic { (token, body) =>
      authed(token)(t => ok(f.upsertPickupLocation(t, body)))
    },
    E.deletePickupLocation.serverLogic { (id, token) =>
      authed(token)(t => ok(f.deletePickupLocation(t, id)))
    },
    E.upsertCourierOption.serverLogic { (token, body) =>
      authed(token)(t => ok(f.upsertCourierOption(t, body)))
    },
    E.deleteCourierOption.serverLogic { (currency, id, token) =>
      authed(token)(t => ok(f.deleteCourierOption(t, currency, id)))
    },
    E.upsertBankAccount.serverLogic { (currency, token, body) =>
      authed(token)(t => ok(f.upsertBankAccount(t, currency, body)))
    },
    E.listProductionProfiles.serverLogic(authed(_)(t => ok(f.listProductionProfiles(t)))),
    E.listOrderDesignSnapshots.serverLogic { (orderId, token) =>
      authed(token)(t => ok(f.listOrderDesignSnapshots(t, orderId)))
    },
    E.listOrderProductionOutputs.serverLogic { (orderId, token) =>
      authed(token)(t => ok(f.listOrderProductionOutputs(t, orderId)))
    },
    E.generateProductionPdf.serverLogic { (orderId, token, body) =>
      authed(token)(t => ok(f.generateProductionPdf(t, orderId, body.snapshotId, body.profileId)))
    },
    E.downloadProductionFileBase
      .out(octets)
      .serverLogic { (outputId, role, token) =>
        authed(token)(t =>
          run(f.downloadProductionFile(t, outputId, role).map { case (file, content) =>
            val fileName = file.fileName.value.replaceAll("[^A-Za-z0-9._-]", "_")
            val headers  = List(
              Header("Content-Type", content.info.contentType.value),
              Header("Content-Disposition", s"""attachment; filename="$fileName""""),
              Header("X-Content-Type-Options", "nosniff"),
              Header("Cache-Control", "private, no-store")
            )
            (headers, content.body)
          })
        )
      }
  )

object BackofficeRoutes:
  /** Public constructor for composition roots: endpoints over any `BackofficeFacade`. */
  def apply(facade: BackofficeFacade, uploadPartSize: ByteSize): BackofficeRoutes =
    new BackofficeRoutes(facade, uploadPartSize)
