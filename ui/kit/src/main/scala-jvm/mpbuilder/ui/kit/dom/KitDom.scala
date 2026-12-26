package mpbuilder.ui.kit.dom

import kyo.*

/** The few DOM actions the kit components need; there is no DOM on the JVM. */
object KitDom:
  def focus(id: String): Unit < Sync                                                                  = Kyo.unit
  def reveal(id: String): Unit < Sync                                                                 = Kyo.unit
  def whileChecking(id: String)(edit: => Unit < Async)(states: => Seq[Boolean] < Async): Unit < Async = edit
  def blurActive: Unit < Sync                                                                         = Kyo.unit
  def silenceNativeValidation(): Unit                                                                 = ()
  def guardInputs(): Unit                                                                             = ()
  def keepOverlays(): Unit                                                                            = ()
  def keepKeys(): Unit                                                                                = ()
  def keepSplits(): Unit                                                                              = ()
  def dialogOpen: Boolean                                                                             = false
