package mpbuilder.ui.kit.theme

import kyo.{<, Frame, Kyo, Sync}
import mpbuilder.ui.kit.state.Ref

/** Color-scheme preference. `System` follows the OS `prefers-color-scheme` setting. */
enum ThemeMode(val code: String) derives CanEqual:
  case System extends ThemeMode("system")
  case Light  extends ThemeMode("light")
  case Dark   extends ThemeMode("dark")

object ThemeMode:
  def fromCode(raw: String): ThemeMode =
    values.find(_.code == raw.trim.toLowerCase).getOrElse(System)

/** Reactive theme preference shared by Storefront and Backoffice.
  *
  * Browser hosts pass `onApply`, which sets `data-theme` on `<html>` (matching the variable blocks in
  * [[KitTheme.themeCss]]) and persists the choice.
  */
final class ThemeController(
    val mode: Ref[ThemeMode],
    onApply: ThemeMode => Unit < Sync
):
  def set(next: ThemeMode)(using Frame): Unit < Sync =
    mode.set(next).andThen(onApply(next))

object ThemeController:
  def init(
      initial: ThemeMode = ThemeMode.System,
      onApply: ThemeMode => Unit < Sync = _ => Kyo.unit
  )(using Frame): ThemeController < Sync =
    for
      ref <- Ref.init(initial)
      _   <- onApply(initial)
    yield ThemeController(ref, onApply)
