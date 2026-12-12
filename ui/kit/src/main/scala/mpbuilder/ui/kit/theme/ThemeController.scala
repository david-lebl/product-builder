package mpbuilder.ui.kit.theme

import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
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
    onApply: ThemeMode => IO[Unit]
):
  def set(next: ThemeMode): IO[Unit] =
    mode.set(next).flatMap(_ => onApply(next))

object ThemeController:
  def init(
      initial: ThemeMode = ThemeMode.System,
      onApply: ThemeMode => IO[Unit] = _ => IO.unit
  ): IO[ThemeController] =
    for
      ref <- Ref.init(initial)
      _   <- onApply(initial)
    yield ThemeController(ref, onApply)
