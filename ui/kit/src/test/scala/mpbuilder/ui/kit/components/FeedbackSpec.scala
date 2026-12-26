package mpbuilder.ui.kit.components

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.components.KitDomTest.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

object FeedbackSpec extends ZSpec:

  "Alert" - {
    "shows its parts and can be dismissed" in {
      val reasons = VarRef(Seq("One", "Two"))
      var closed  = 0
      HtmlSnapshot.mounted(
        Alert(Tone.Danger, "Refused")(
          _.text := "Because",
          _.lines(reasons.signal),
          _.action(Button("Retry")(_.small, idAttr := "retry")),
          _.onDismiss(ZIO.succeed { closed += 1 }),
          _.announced,
          idAttr := "alert"
        )
      ) { root =>
        val alert = root.el[dom.Element]("#alert")
        assert(alert.getAttribute("role") == "alert" && alert.classList.contains("mp-tone-danger"))
        assert(root.textOf(".mp-alert-content") == "RefusedBecauseOneTwo")
        assert(root.has(".mp-alert-actions #retry") && root.has(".mp-alert-icon svg"))
        root.click(".mp-alert-close")
        assert(closed == 1)
        reasons.unsafeSet(Nil)
        assert(root.has("ul[hidden]"))
      }
    }

    "is not announced unless asked" in {
      val html = HtmlSnapshot(Alert(Tone.Info, "Note")())
      assert(!html.contains("role=") && !html.contains("<button"))
    }
  }

  "ProgressBar" - {
    "has a name, a value and the percentage in the current language" in {
      val done = VarRef(0.454)
      HtmlSnapshot.mounted(ProgressBar(done.signal, "Uploading")(idAttr := "bar")) { root =>
        val bar = root.el[dom.Element]("progress#bar")
        assert(bar.getAttribute("aria-label") == "Uploading" && bar.getAttribute("value") == "0.454")
        assert(bar.getAttribute("aria-valuetext") == "45%" && root.textOf(".mp-bar-value") == "45%")
        i18n.language.unsafeSet(Locale("cs"))
        val czech = root.textOf(".mp-bar-value")
        i18n.language.unsafeSet(Locale("en"))
        assert(czech == "45\u00a0%")
        done.unsafeSet(2)
        assert(bar.getAttribute("value") == "1")
      }
    }

    "has no value while it is not known" in {
      val waiting = VarRef(true)
      HtmlSnapshot.mounted(ProgressBar(0.5, "Uploading")(_.indeterminate <-- waiting)) { root =>
        val bar = root.el[dom.Element]("progress")
        assert(
          !bar.hasAttribute("value") && !bar.hasAttribute("aria-valuetext") && root.textOf(".mp-bar-value").isEmpty
        )
        waiting.unsafeSet(false)
        assert(bar.getAttribute("value") == "0.5")
      }
    }
  }

  "Meter turns to a warning and to danger, with an icon" in {
    val used = VarRef(10.0)
    HtmlSnapshot.mounted(
      Meter(used.signal, "Credit")(
        _.max := 200,
        _.valueText <-- used.signal.map(n => s"${n.toInt} of 200"),
        _.dangerFrom := 1,
        _.warnFrom   := 0.8
      )
    ) { root =>
      def tone = root.el[dom.Element](".mp-bar").classList.toString.split(' ').filter(_.startsWith("mp-tone")).toList
      assert(root.has("meter[max='1'][value='0.05']") && root.textOf(".mp-bar-value") == "10 of 200")
      assert(tone == List("mp-tone-info") && !root.has(".mp-bar-value svg"))
      used.unsafeSet(160)
      assert(tone == List("mp-tone-warning") && root.has(".mp-bar-value svg"))
      used.unsafeSet(250)
      assert(tone == List("mp-tone-danger") && root.has("meter[value='1']"))
    }
  }

  "Spinner and Skeleton say what is loading" in {
    HtmlSnapshot.mounted(
      div(Spinner("Loading")(_.large, idAttr := "spin"), Skeleton("Orders")(Skeleton.text(3), Skeleton.circle(32)))
    ) { root =>
      assert(root.textOf("#spin[role=status]") == "Loading" && root.has("#spin > .mp-visually-hidden"))
      assert(root.textOf(".mp-skel-region[aria-busy=true]") == "Orders")
      assert(root.querySelectorAll("[aria-hidden=true] > .mp-skel").length == 4)
    }
  }
end FeedbackSpec
