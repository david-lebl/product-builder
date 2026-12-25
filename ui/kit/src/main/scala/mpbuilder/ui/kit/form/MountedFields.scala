package mpbuilder.ui.kit.form

import com.raquo.laminar.api.L.*
import zio.*

/** The fields of a page whose set of inputs is decided by what is rendered: a control tracks its field while mounted.
  * Where the fields are known up front, use a [[Form]].
  */
final class MountedFields:

  private val fields = scala.collection.mutable.LinkedHashSet.empty[Field[?, ?]]
  private val form   = Form.dynamic(fields.toSeq)

  /** For the control bound to `field`. */
  def track(field: Field[?, ?]): Mod[HtmlElement] =
    onMountUnmountCallback(_ => fields += field, _ => fields -= field)

  /** Runs `program` if every mounted field is valid; otherwise reveals the issues and focuses the first of them. */
  def whenValid(program: => UIO[Unit]): UIO[Unit] = form.validate.flatMap(ZIO.whenDiscard(_)(program))
