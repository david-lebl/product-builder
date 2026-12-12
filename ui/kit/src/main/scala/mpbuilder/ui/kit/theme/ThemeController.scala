package mpbuilder.ui.kit.theme

import mpbuilder.ui.kit.reactive.VarRef
import zio.*

/** Color-scheme preference. `System` follows the OS `prefers-color-scheme` setting. */
enum ThemeMode(val code: String):
  case System extends ThemeMode("system")
  case Light  extends ThemeMode("light")
  case Dark   extends ThemeMode("dark")

object ThemeMode:
  def fromCode(raw: String): ThemeMode =
    values.find(_.code == raw.trim.toLowerCase).getOrElse(System)

/** Reactive theme preference shared by Storefront and Backoffice.
  *
  * Browser hosts pass `onApply`, which sets `data-theme` on `<html>` (matching the `[data-theme=…]` variable blocks
  * of [[KitTheme.themeCss]]) and persists the choice.
  */
final class ThemeController(val mode: VarRef[ThemeMode], onApply: ThemeMode => UIO[Unit]):
  def set(next: ThemeMode): UIO[Unit] =
    mode.set(next) *> onApply(next)

object ThemeController:
  def make(
      initial: ThemeMode = ThemeMode.System,
      onApply: ThemeMode => UIO[Unit] = _ => ZIO.unit
  ): UIO[ThemeController] =
    onApply(initial).as(ThemeController(VarRef(initial), onApply))
