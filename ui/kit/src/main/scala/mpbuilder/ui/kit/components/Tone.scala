package mpbuilder.ui.kit.components

import mpbuilder.ui.kit.components.Icons.Icon

/** What a colour says. `Brand` is for neutral information that should be seen. */
enum Tone derives CanEqual:
  case Neutral, Brand, Success, Warning, Danger

  /** The suffix of CSS classes. */
  private[components] def css: String = toString.toLowerCase

  private[components] def icon: Icon = this match
    case Neutral | Brand => Icon.Info
    case Success         => Icon.CheckCircle
    case Warning         => Icon.AlertTriangle
    case Danger          => Icon.XCircle

/** Chained setters of the tone. */
trait ToneBuilder[Self]:
  def tone(value: Tone): Self

  def neutral: Self = tone(Tone.Neutral)
  def brand: Self   = tone(Tone.Brand)
  def success: Self = tone(Tone.Success)
  def warning: Self = tone(Tone.Warning)
  def danger: Self  = tone(Tone.Danger)
