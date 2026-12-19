package mpbuilder.testkit

import scala.quoted.*

private[testkit] object AssertMacro:

  /** `assert(cond)` failing with `cond`'s source text (as written); for `a == b` / `a != b` also both values. */
  def impl(cond: Expr[Boolean], clue: Expr[Any])(using Quotes): Expr[Unit] =
    import quotes.reflect.*
    val text = Expr(cond.asTerm.pos.sourceCode.getOrElse(cond.show))
    cond.asTerm match
      case Inlined(_, Nil, Apply(Select(lhs, op @ ("==" | "!=")), List(rhs))) if lhs.isExpr && rhs.isExpr =>
        val l = lhs.asExprOf[Any]
        val r = rhs.asExprOf[Any]
        '{
          val lv = $l
          val rv = $r
          val ok = ${ if op == "==" then '{ lv == rv } else '{ lv != rv } }
          if !ok then OxSpec.failed(s"${$text}\n  left:  $lv\n  right: $rv", $clue)
        }
      case Apply(Select(lhs, op @ ("==" | "!=")), List(rhs)) if lhs.isExpr && rhs.isExpr =>
        val l = lhs.asExprOf[Any]
        val r = rhs.asExprOf[Any]
        '{
          val lv = $l
          val rv = $r
          val ok = ${ if op == "==" then '{ lv == rv } else '{ lv != rv } }
          if !ok then OxSpec.failed(s"${$text}\n  left:  $lv\n  right: $rv", $clue)
        }
      case _ => '{ if ! $cond then OxSpec.failed($text, $clue) }
