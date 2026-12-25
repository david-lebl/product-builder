package mpbuilder.ui.kit.components

import mpbuilder.ui.kit.components.Icons.Icon

/** The meaning of a message, shown by its colour and icon. */
enum Tone derives CanEqual:
  case Info, Success, Warning, Danger

  def icon: Icon = this match
    case Info    => Icon.Info
    case Success => Icon.CheckCircle
    case Warning => Icon.AlertTriangle
    case Danger  => Icon.XCircle

  private[components] def cssSuffix: String = toString.toLowerCase
