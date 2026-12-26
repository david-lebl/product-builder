package mpbuilder.ui.kit.components

import scala.scalajs.js

import cats.effect.IO
import com.raquo.laminar.api.L.{label as labelTag, *, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.task.Run
import org.scalajs.dom

/** A place to drop files on, or to click and choose them. It hands the files over and keeps nothing: what is uploading
  * is state of the page, shown in the `progress` slot.
  *
  * {{{
  * FileDrop("artwork", t("artwork"))(files => uploads.add(files))(
  *   _.accept := Seq(".pdf", ".png"),
  *   _.multiple,
  *   _.hint <-- t("artwork-hint"),
  *   _.progress(uploadList)
  * )
  * }}}
  */
object FileDrop:

  final case class Options private[FileDrop] (
      private[FileDrop] val types: Seq[String] = Nil,
      private[FileDrop] val isMultiple: Boolean = false,
      private[FileDrop] val note: Option[Signal[String]] = None,
      private[FileDrop] val isCompact: Boolean = false,
      private[FileDrop] val isDisabled: Signal[Boolean] = Val(false),
      private[FileDrop] val below: UI = UI.empty
  ):
    /** Extensions (`.pdf`) and media types, one (`image/png`) or a whole group as in the HTML attribute. Others are
      * refused, also when they are dropped.
      */
    def accept: Setting[Seq[String], Options] = Setting(v => copy(types = v))

    /** Takes more than one file at once. */
    def multiple: Options = copy(isMultiple = true)

    /** What the files should be like. Takes the place of the list of accepted types. */
    def hint: LiveSetting[String, Options] = LiveSetting(v => copy(note = Some(v)))

    /** One line, for lists and side panes. */
    def compact: Options = copy(isCompact = true)

    def disabled: LiveSetting[Boolean, Options] = LiveSetting(v => copy(isDisabled = v))

    /** Shown below: a progress bar, the files. */
    def progress(content: UI): Options = copy(below = content)
  end Options

  private enum Refusal derives CanEqual:
    case Types(names: String)
    case TooMany

  /** `id` is the id of the file input, unique on the page. */
  def apply(id: String, label: Live[String])(onFiles: Seq[dom.File] => IO[Any])(mods: KitMod[Options]*)(using
      i18n: AppI18n[?]
  ): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val refusal    = Var(Option.empty[Refusal])
    val isOver     = Var(false)
    val hintId     = s"$id-hint"

    def text(of: KitLabels => String): Signal[String] = i18n.locale.map(l => of(KitLabels.of(l)))

    def take(files: Seq[dom.File]): Unit =
      if !o.isMultiple && files.size > 1 then refusal.set(Some(Refusal.TooMany))
      else
        val (good, bad) = files.partition(f => accepts(o.types, f.name, f.`type`))
        refusal.set(Option.when(bad.nonEmpty)(Refusal.Types(bad.map(_.name).mkString(", "))))
        if good.nonEmpty then Run.handle(onFiles(good).void)

    val note: Option[Signal[String]] =
      o.note.orElse(Option.when(o.types.nonEmpty)(text(_.fileTypes(o.types.map(shortType).mkString(", ")))))

    div(
      cls := "mp-drop",
      labelTag(
        forId := id,
        cls   := "mp-drop-zone",
        cls   := (if o.isCompact then "mp-drop-compact" else ""),
        cls("mp-drop-over") <-- isOver.signal.combineLatest(o.isDisabled).map((over, off) => over && !off),
        cls("mp-drop-off") <-- o.isDisabled,
        input(
          typ    := "file",
          idAttr := id,
          cls    := "mp-visually-hidden",
          aria.label <-- label.signal,
          aria.describedBy := s"$hintId $id-msg",
          multiple         := o.isMultiple,
          if o.types.isEmpty then UI.empty else accept := o.types.mkString(","),
          disabled <-- o.isDisabled,
          onChange --> { e =>
            val field = e.target.asInstanceOf[dom.HTMLInputElement]
            val files = field.files.toSeq
            // So that choosing the same file again is a change too.
            field.value = ""
            take(files)
          },
          extra
        ),
        span(cls := "mp-drop-icon", Icons(Icon.Upload, if o.isCompact then 14 else 18)),
        span(
          cls := "mp-drop-text",
          span(cls := "mp-drop-name", child.text <-- label.signal),
          span(
            cls := "mp-drop-how",
            child.text <-- text(l => s"${if o.isMultiple then l.dropFiles else l.dropFile} ${l.chooseFiles}")
          ),
          span(idAttr := hintId, cls := "mp-drop-hint", note.fold(UI.empty)(child.text <-- _))
        ),
        // Without these two the browser would open the file instead.
        onDragOver.preventDefault --> (_ => isOver.set(true)),
        onDrop.preventDefault.compose(_.withCurrentValueOf(o.isDisabled)) --> { (e, off) =>
          isOver.set(false)
          if !off then take(e.dataTransfer.files.toSeq)
        },
        inContext { zone =>
          onDragLeave --> { e =>
            e.relatedTarget match
              case to: dom.Node if zone.ref.contains(to) => ()
              case _                                     => isOver.set(false)
          }
        }
      ),
      div(
        idAttr    := s"$id-msg",
        cls       := "mp-drop-msg",
        aria.live := "polite",
        child.maybe <-- refusal.signal.map(_.map { why =>
          span(
            cls := "mp-field-msg mp-field-msg-error",
            Icons(Icon.AlertTriangle, 13),
            span(child.text <-- (why match
              case Refusal.Types(names) => text(_.refusedFiles(names))
              case Refusal.TooMany      => text(_.oneFileOnly)))
          )
        })
      ),
      o.below
    )
  end apply

  private def shortType(of: String): String = of.stripPrefix(".").stripSuffix("/*").split('/').last.toUpperCase

  /** As the `accept` attribute of a file input: that one only filters the file dialog, not what is dropped. */
  private[components] def accepts(types: Seq[String], name: String, mediaType: String): Boolean =
    types.isEmpty || types.exists { wanted =>
      val want = wanted.trim.toLowerCase
      if want.startsWith(".") then name.toLowerCase.endsWith(want)
      else if want.endsWith("/*") then mediaType.toLowerCase.startsWith(want.dropRight(1))
      else mediaType.toLowerCase == want
    }
end FileDrop
