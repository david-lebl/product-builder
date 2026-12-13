package mpbuilder.ui.kit.dsl

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.testkit.CESpec

class RenderSpec extends CESpec:

  "render" - {
    "a view mounted again shows every region, unchanged or not" in {
      val lang    = Ref.make("en")
      val count   = Ref.make(1)
      val ui      = div(lang.render(l => span(s"lang=$l")), count.render(c => span(s"count=$c")))
      val renders = (1 to 3).map { i =>
        if i == 3 then lang.setNow("cs")
        HtmlSnapshot(ui)
      }
      assert(renders.take(2).forall(h => h.contains("lang=en") && h.contains("count=1")))
      assert(renders(2).contains("lang=cs") && renders(2).contains("count=1"))
    }

    "a shared region keeps its content when its parent region re-renders it on mount" in {
      val route   = Ref.make("account")
      val page    = Ref.make("x").combineLatest(Ref.make("y")).render((x, y) => span(s"page=$x$y"))
      val ui      = div(route.combineLatest(Ref.make(0)).render(_ => page))
      val renders = (1 to 3).map(_ => HtmlSnapshot(ui))
      assert(renders.forall(_.contains("page=xy")))
    }

    "a cached view re-wrapped by its parent region keeps its content" in {
      val route = Ref.make("a")
      val page  = div(Ref.make("x").render(x => span(s"page=$x")))
      val ui    = route.render(_ => page)
      HtmlSnapshot.mounted(ui) { root =>
        route.setNow("b")
        route.setNow("c")
        assert(root.innerHTML.contains("page=x"))
      }
    }

    "nested regions show state changed while the view was unmounted" in {
      val route = Ref.make("account")
      val lang  = Ref.make("en")
      val inner = lang.combineLatest(Ref.make(1)).render { case (l, _) => span(s"lang=$l") }
      val ui    = route.render(_ => inner)
      val first = HtmlSnapshot(ui)
      lang.setNow("cs")
      val second = HtmlSnapshot(ui)
      route.setNow("other")
      val third = HtmlSnapshot(ui)
      assert(first.contains("lang=en"))
      assert(second.contains("lang=cs"))
      assert(third.contains("lang=cs"))
    }

    "a region shared by consecutive parent renders keeps its content" in {
      val route = Ref.make(0)
      val lang  = Ref.make("en")
      val inner = lang.render(l => span(s"lang=$l"))
      val ui    = route.render(_ => inner)
      HtmlSnapshot.mounted(ui) { root =>
        route.setNow(1)
        lang.setNow("cs")
        route.setNow(2)
        assert(root.innerHTML.contains("lang=cs"))
      }
    }
  }
