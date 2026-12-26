package mpbuilder.ui.kit

import mpbuilder.ui.kit.i18n.{AppI18n, Locale}

/** An app's i18n for component specs: the language is the locale code. */
object KitI18n:

  def make(): AppI18n[String] =
    AppI18n.unsafeMake(
      Map(
        Locale("en") -> "email = Email\nhint = We never share it\nerr-taken = { $email } is already registered",
        Locale("cs") -> "email = E-mail\nhint = Nikomu ho nedáme\nerr-taken = { $email } je už registrovaný"
      ),
      "en",
      Locale(_)
    )
