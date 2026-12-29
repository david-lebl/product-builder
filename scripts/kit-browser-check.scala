#!/usr/bin/env -S scala-cli shebang
//> using scala 3.9.0
//> using jvm temurin:25.0.1
//> using dep com.lihaoyi::os-lib:0.11.10
//> using dep com.lihaoyi::ujson:4.4.3
//> using javaOpt --sun-misc-unsafe-memory-access=allow

import com.sun.net.httpserver.{HttpExchange, HttpServer}
import java.net.{InetSocketAddress, URI}
import java.net.http.{HttpClient, HttpRequest, HttpResponse, WebSocket}
import java.util.concurrent.{CompletableFuture, CompletionStage, ConcurrentHashMap, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger

// -----------------------------------------------------------------------------
// Checks the kit's fields and forms in a real browser: what JVM tests cannot see (focus, caret, undo, false `blur`,
// default button, text composition, computed styles). See docs/architecture/ui-component-catalog.md, section 3.
//
//   ./mill apps.web.kit-catalog.fastLinkJS && ./scripts/kit-browser-check.scala [chrome|firefox]
//
// The browser is found in the usual places, or through CHROME_BIN / FIREFOX_BIN.
// -----------------------------------------------------------------------------

/** One browser tab, driven with real key and mouse input. */
trait Tab:
  def open(url: String): Unit
  /** The value of a JavaScript expression (awaited when it is a promise). */
  def eval(js: String): ujson.Value
  def typeText(text: String): Unit
  def press(key: String): Unit
  def clickAt(x: Double, y: Double): Unit
  /** Presses at one place, moves in a few steps and lets go at another. */
  def drag(from: (Double, Double), to: (Double, Double)): Unit
  /** Composes `steps` and commits `result`, as a dead key or an input method does. False when not supported. */
  def compose(steps: Seq[String], result: String): Boolean
  def sendsFocusEvents: Boolean
  /** Runs the page `times` slower, as a busy machine does. Does nothing where that is not supported. */
  def slowDown(times: Int): Unit
  def pressShiftTab(): Unit

/** JSON messages with ids over a WebSocket (Chrome DevTools Protocol and WebDriver BiDi share this shape). */
final class JsonSocket(url: String):
  private val ids     = AtomicInteger(0)
  private val waiting = ConcurrentHashMap[Int, CompletableFuture[ujson.Value]]()
  private val socket  = HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(URI.create(url), new WebSocket.Listener:
    private val buffer = StringBuilder()
    override def onText(ws: WebSocket, data: CharSequence, last: Boolean): CompletionStage[?] =
      buffer.append(data)
      if last then
        val msg = ujson.read(buffer.toString)
        buffer.clear()
        msg.obj.get("id").filterNot(_.isNull).foreach { id =>
          Option(waiting.remove(id.num.toInt)).foreach(_.complete(msg))
        }
      ws.request(1)
      null
  ).get(10, TimeUnit.SECONDS)

  def call(method: String, params: ujson.Obj = ujson.Obj()): ujson.Value =
    val id     = ids.incrementAndGet()
    val answer = CompletableFuture[ujson.Value]()
    waiting.put(id, answer)
    socket.sendText(ujson.write(ujson.Obj("id" -> id, "method" -> method, "params" -> params)), true).get()
    val msg = answer.get(30, TimeUnit.SECONDS)
    msg.obj.get("error").foreach(e => sys.error(s"$method: ${ujson.write(msg)}"))
    msg("result")

final class ChromeTab(ws: JsonSocket) extends Tab:
  ws.call("Page.enable")
  def open(url: String): Unit = { val _ = ws.call("Page.navigate", ujson.Obj("url" -> url)) }
  def eval(js: String): ujson.Value =
    val r = ws.call("Runtime.evaluate", ujson.Obj("expression" -> js, "awaitPromise" -> true, "returnByValue" -> true))
    r.obj.get("exceptionDetails").foreach(e => sys.error(ujson.write(e)))
    r("result").obj.getOrElse("value", ujson.Null)
  def slowDown(times: Int): Unit =
    val _ = ws.call("Emulation.setCPUThrottlingRate", ujson.Obj("rate" -> times))
  private def key(kind: String, key: String, code: Int, text: String): Unit =
    val _ = ws.call(
      "Input.dispatchKeyEvent",
      ujson.Obj("type" -> kind, "key" -> key, "windowsVirtualKeyCode" -> code, "text" -> text)
    )
  def typeText(text: String): Unit = text.foreach { c =>
    key("keyDown", c.toString, 0, c.toString)
    key("keyUp", c.toString, 0, "")
  }
  def press(name: String): Unit =
    val (code, text) = name match
      case "Enter"     => (13, "\r")
      case "Tab"       => (9, "")
      case "Escape"    => (27, "")
      case "ArrowUp"   => (38, "")
      case "ArrowDown" => (40, "")
      case "ArrowLeft"  => (37, "")
      case "ArrowRight" => (39, "")
      case "Home"       => (36, "")
      case "End"        => (35, "")
      case "PageUp"     => (33, "")
      case "PageDown"   => (34, "")
      case " "         => (32, " ")
    key(if text.isEmpty then "rawKeyDown" else "keyDown", name, code, text)
    key("keyUp", name, code, "")
  def clickAt(x: Double, y: Double): Unit = List("mousePressed", "mouseReleased").foreach { kind =>
    ws.call(
      "Input.dispatchMouseEvent",
      ujson.Obj("type" -> kind, "x" -> x, "y" -> y, "button" -> "left", "clickCount" -> 1)
    )
  }
  def pressShiftTab(): Unit = List("rawKeyDown", "keyUp").foreach { kind =>
    ws.call(
      "Input.dispatchKeyEvent",
      ujson.Obj("type" -> kind, "key" -> "Tab", "windowsVirtualKeyCode" -> 9, "modifiers" -> 8)
    )
  }
  def drag(from: (Double, Double), to: (Double, Double)): Unit =
    def mouse(kind: String, x: Double, y: Double, held: Int): Unit =
      val _ = ws.call(
        "Input.dispatchMouseEvent",
        ujson.Obj("type" -> kind, "x" -> x, "y" -> y, "button" -> "left", "buttons" -> held, "clickCount" -> 1)
      )
    mouse("mousePressed", from._1, from._2, 1)
    (1 to 5).foreach(i =>
      mouse("mouseMoved", from._1 + (to._1 - from._1) * i / 5, from._2 + (to._2 - from._2) * i / 5, 1)
    )
    mouse("mouseReleased", to._1, to._2, 0)
  def sendsFocusEvents: Boolean = true
  def compose(steps: Seq[String], result: String): Boolean =
    steps.foreach(s =>
      ws.call(
        "Input.imeSetComposition",
        ujson.Obj("text" -> s, "selectionStart" -> s.length, "selectionEnd" -> s.length)
      )
    )
    ws.call("Input.insertText", ujson.Obj("text" -> result))
    true

final class FirefoxTab(ws: JsonSocket) extends Tab:
  ws.call("session.new", ujson.Obj("capabilities" -> ujson.Obj()))
  private val context = ws.call("browsingContext.getTree")("contexts")(0)("context").str
  def open(url: String): Unit =
    ws.call("browsingContext.navigate", ujson.Obj("context" -> context, "url" -> url, "wait" -> "complete"))
    val _ = ws.call("browsingContext.activate", ujson.Obj("context" -> context))
  def eval(js: String): ujson.Value =
    // BiDi has its own value format; a JSON string is the shortest way around it.
    val r = ws.call(
      "script.evaluate",
      ujson.Obj(
        "expression"   -> s"Promise.resolve($js).then(v => JSON.stringify(v === undefined ? null : v))",
        "target"       -> ujson.Obj("context" -> context),
        "awaitPromise" -> true
      )
    )
    if r("type").str == "exception" then sys.error(ujson.write(r("exceptionDetails")))
    ujson.read(r("result")("value").str)
  private def perform(source: ujson.Obj): Unit =
    val _ = ws.call("input.performActions", ujson.Obj("context" -> context, "actions" -> ujson.Arr(source)))
  def slowDown(times: Int): Unit = ()
  private def keys(values: Seq[String]): Unit = perform(
    ujson.Obj(
      "type"    -> "key",
      "id"      -> "keyboard",
      "actions" -> values.flatMap(v =>
        List(ujson.Obj("type" -> "keyDown", "value" -> v), ujson.Obj("type" -> "keyUp", "value" -> v))
      )
    )
  )
  def typeText(text: String): Unit = keys(text.map(_.toString))
  def press(name: String): Unit    = keys(Seq(name match
    case "Enter"     => "\uE007"
    case "Tab"       => "\uE004"
    case "Escape"    => "\uE00C"
    case "ArrowUp"   => "\uE013"
    case "ArrowDown" => "\uE015"
    case "ArrowLeft"  => "\uE012"
    case "ArrowRight" => "\uE014"
    case "Home"       => "\uE011"
    case "End"        => "\uE010"
    case "PageUp"     => "\uE00E"
    case "PageDown"   => "\uE00F"
    case other       => other
  ))
  def clickAt(x: Double, y: Double): Unit = perform(
    ujson.Obj(
      "type"    -> "pointer",
      "id"      -> "mouse",
      "actions" -> ujson.Arr(
        ujson.Obj("type" -> "pointerMove", "x" -> x.toInt, "y" -> y.toInt),
        ujson.Obj("type" -> "pointerDown", "button" -> 0),
        ujson.Obj("type" -> "pointerUp", "button"   -> 0)
      )
    )
  )
  def pressShiftTab(): Unit =
    val (shift, tab) = ("\uE008", "\uE004")
    def act(kind: String, key: String) = ujson.Obj("type" -> kind, "value" -> key)
    perform(
      ujson.Obj(
        "type"    -> "key",
        "id"      -> "keyboard",
        "actions" -> ujson.Arr(act("keyDown", shift), act("keyDown", tab), act("keyUp", tab), act("keyUp", shift))
      )
    )
  def drag(from: (Double, Double), to: (Double, Double)): Unit = perform(
    ujson.Obj(
      "type"    -> "pointer",
      "id"      -> "mouse",
      "actions" -> ujson.Arr(
        ujson.Obj("type" -> "pointerMove", "x" -> from._1.toInt, "y" -> from._2.toInt),
        ujson.Obj("type" -> "pointerDown", "button" -> 0),
        ujson.Obj("type" -> "pointerMove", "x" -> to._1.toInt, "y" -> to._2.toInt, "duration" -> 100),
        ujson.Obj("type" -> "pointerUp", "button" -> 0)
      )
    )
  )
  def compose(steps: Seq[String], result: String): Boolean = false
  def sendsFocusEvents: Boolean = eval("document.hasFocus()").bool

/** The checks. Each works on ids of the catalog pages. */
final class Checks(tab: Tab, base: String):
  private var failures = List.empty[String]
  private var passed   = 0

  def result: List[String] = failures.reverse
  def count: Int           = passed

  private def quote(s: String) = ujson.write(ujson.Str(s))

  private def page(id: String): Unit =
    // A query string makes every visit a full load, so each group starts from fresh state in English.
    tab.open(s"$base/?${System.nanoTime}#/$id")
    waitFor(s"""document.querySelector('[data-page="$id"]') !== null""", s"page $id")
    tab.eval("""(() => {
      window.el = id => document.getElementById(id);
      window.blurs = []; document.addEventListener('focusout', e => window.blurs.push(e.target.id));
      return 1 })()""")

  private def waitFor(js: String, what: String): Unit =
    val deadline = System.nanoTime + 15_000_000_000L
    var ok       = false
    while !ok && System.nanoTime < deadline do
      ok = try tab.eval(js) == ujson.True
      catch case _: RuntimeException => false // the page is still loading
      if !ok then Thread.sleep(50)
    if !ok then sys.error(s"timed out waiting for $what")

  /** Passes as soon as `js` is true; fails with `actual` when that does not happen within 2 seconds. */
  private def check(name: String, js: String, actual: String = "null"): Unit =
    val deadline = System.nanoTime + 2_000_000_000L
    var ok       = tab.eval(js) == ujson.True
    while !ok && System.nanoTime < deadline do
      Thread.sleep(40)
      ok = tab.eval(js) == ujson.True
    if ok then { passed += 1; println(s"  ok    $name") }
    else
      val seen = ujson.write(tab.eval(actual))
      failures ::= name
      println(s"  FAIL  $name\n        $js\n        got $seen")

  /** For what needs a page in front: headless Firefox on macOS never is, so it sends no focus and blur events, and keys
    * do not click buttons.
    */
  private def checkFocus(name: String, js: String): Unit =
    if tab.sendsFocusEvents then stays(name, js)
    else println(s"  skip  $name (this browser window is never in front)")

  /** Passes when `js` is still true after a pause: for things that must NOT happen. */
  private def stays(name: String, js: String, actual: String = "null"): Unit =
    Thread.sleep(300)
    check(name, js, actual)

  private def click(selector: String): Unit =
    tab.eval(s"document.querySelector(${quote(selector)}).scrollIntoView({block: 'center', behavior: 'instant'})")
    // A render or a scroll may still move it: click only where it stays put.
    waitFor(
      s"""(async () => { const at = () => { const e = document.querySelector(${quote(selector)});
        if (!e) return null; const r = e.getBoundingClientRect(); const p = [r.x + r.width / 2, r.y + r.height / 2];
        const hit = document.elementFromPoint(...p); return hit && e.contains(hit) ? p : null };
        const first = at(); await new Promise(r => setTimeout(r, 60)); const then = at();
        window.spot = then; return !!first && !!then && String(first) === String(then) })()""",
      s"$selector to be clickable"
    )
    val spot = tab.eval("window.spot")
    tab.clickAt(spot(0).num, spot(1).num)

  private def value(id: String): String         = s"el('$id').value"
  private def invalid(id: String): String       = s"el('$id').getAttribute('aria-invalid')"
  private def focused: String                   = "document.activeElement.id"
  private def boxBorder(id: String): String     = s"getComputedStyle(el('$id').closest('.mp-input-box')).borderTopColor"
  private def token(name: String): String       =
    s"""(() => { const s = document.createElement('i'); s.style.color = 'var(--mp-$name)'; document.body.append(s);
       const c = getComputedStyle(s).color; s.remove(); return c })()"""

  def all(): Unit =
    typing()
    forms()
    composition()
    fields()
    controls()
    buttons()
    choices()
    comboBoxes()
    layout()
    data()
    dates()
    looks()
    overlays()

  private def typing(): Unit =
    println("Typing")
    page("text-field")
    click("#tf-email")
    tab.eval("window.node = el('tf-email')")
    tab.typeText("jana")
    stays("no error while typing", s"${invalid("tf-email")} === 'false' && blurs.length === 0", "blurs")
    tab.press("Tab")
    checkFocus("an error after leaving the field", s"${invalid("tf-email")} === 'true'")
    click("#tf-email")
    tab.eval("(() => { window.blurs = []; return 1 })()")
    tab.typeText("@example.com")
    check("fast typing loses nothing", s"${value("tf-email")} === 'jana@example.com'", value("tf-email"))
    check("the error disappears while typing", s"${invalid("tf-email")} === 'false'")
    stays("the input is never replaced and never blurs", "window.node === el('tf-email') && blurs.length === 0", "blurs")

    click("#tf-value")
    tab.eval("(() => { window.node = el('tf-value'); window.node.setSelectionRange(1, 1); return 1 })()")
    tab.typeText("Z")
    check(
      "the caret stays in the middle of the text",
      "el('tf-value').value === 'JZana Nováková' && el('tf-value').selectionStart === 2",
      "[el('tf-value').value, el('tf-value').selectionStart]"
    )
    tab.eval("document.execCommand('undo')")
    check("undo works", "window.node === el('tf-value') && el('tf-value').value === 'Jana Nováková'", value("tf-value"))
    click("label[for='tf-email']")
    check("clicking a label focuses its input", s"$focused === 'tf-email'", focused)

    click("#tf-value ~ button")
    check("the clear button empties the field", s"${value("tf-value")} === ''", value("tf-value"))
    check("and keeps the focus in it", s"$focused === 'tf-value'", focused)
    check("then it disappears", "document.querySelector('#tf-value ~ button') === null")

  private def forms(): Unit =
    println("Forms")
    page("form")
    click("#form-name")
    tab.typeText("Jana")
    tab.press("Enter")
    check("Enter submits instead of clearing", s"${value("form-name")} === 'Jana'", value("form-name"))
    check("submitting shows errors of untouched fields", s"${invalid("form-email")} === 'true'")
    check("and focuses the first invalid one", s"$focused === 'form-email'", focused)
    check("an optional empty field is fine", s"${invalid("form-phone")} === 'false'")

    click("#form-name ~ button")
    check("the clear button empties the field", s"${value("form-name")} === ''", value("form-name"))
    check("and keeps the focus in it", s"$focused === 'form-name'", focused)
    check("then it disappears", "document.querySelector('#form-name ~ button') === null")

    tab.eval("(() => { window.bubbles = 0; el('form-email').addEventListener('invalid', e => { setTimeout(() => { if (!e.defaultPrevented) bubbles++ }) }); return 1 })()")
    click("#form-email")
    tab.typeText("eva")
    click("#form-save")
    check("the kit reports an invalid e-mail", s"${invalid("form-email")} === 'true'")
    stays("and the browser adds no message of its own", "bubbles === 0")
    click("#form-email ~ button")
    click("#form-reset")
    check("a reset button does not submit", s"${invalid("form-name")} === 'false'", invalid("form-name"))
    click("#form-name")
    tab.typeText("Eva")
    click("#form-email")
    tab.typeText("eva@example.com")
    tab.press("Enter")
    check("the button is busy while saving", "el('form-save').ariaBusy === 'true'")
    check("a server error lands on its field", "el('form-email-msg').textContent.includes('already has an account')")
    tab.typeText("x")
    check("and disappears on the next edit", s"${invalid("form-email")} === 'false'")
    tab.eval("[...document.querySelectorAll('.kit-top label')].find(l => l.textContent === 'CS').click()")
    click("#form-name ~ button")
    tab.press("Tab")
    check("errors follow the language", "el('form-name-msg').textContent === 'Toto pole je povinné'", "el('form-name-msg').textContent")
    tab.eval("[...document.querySelectorAll('.kit-top label')].find(l => l.textContent === 'EN').click()")

  private def composition(): Unit =
    println("Text composition")
    page("text-field")
    click("#tf-empty")
    tab.typeText("Ren")
    tab.eval("window.node = el('tf-empty')")
    if tab.compose(Seq("´", "é"), "é") then
      tab.typeText("e")
      check("a dead key composes a letter", s"${value("tf-empty")} === 'Renée'", value("tf-empty"))
      stays("in the same input", "window.node === el('tf-empty') && blurs.length === 0", "blurs")
    else println("  skip  this browser cannot be driven to compose text")

    click("#tf-mask")
    tab.typeText("12000")
    check("a mask formats while typing", s"${value("tf-mask")} === '120 00'", value("tf-mask"))
    tab.eval("(() => { el('tf-mask').setSelectionRange(1, 1); return 1 })()")
    tab.typeText("x3")
    check(
      "and keeps the caret",
      "el('tf-mask').value === '132 00' && el('tf-mask').selectionStart === 2",
      "[el('tf-mask').value, el('tf-mask').selectionStart]"
    )

  /** What each of the other fields adds. */
  private def fields(): Unit =
    println("Other fields")
    page("password-field")
    click("#pw-new")
    tab.typeText("abc")
    tab.eval("window.node = el('pw-new')")
    click("#pw-new ~ button")
    check("the password shows", "el('pw-new').type === 'text' && el('pw-new').value === 'abc'", "el('pw-new').type")
    stays(
      "in the same input, which never lost the focus",
      s"window.node === el('pw-new') && blurs.length === 0 && $focused === 'pw-new' && ${invalid("pw-new")} === 'false'",
      "blurs"
    )
    tab.typeText("d")
    check("typing goes on", s"${value("pw-new")} === 'abcd'", value("pw-new"))
    check("for a new password", "el('pw-new').autocomplete === 'new-password'", "el('pw-new').autocomplete")

    click("#pw-region")
    tab.typeText("abc")
    click("#pw-region ~ button")
    check("showing the password works inside a region", "el('pw-region').type === 'text'", "el('pw-region').type")
    click("#pw-region ~ button")
    check("and hiding it", "el('pw-region').type === 'password'", "el('pw-region').type")

    page("search-field")
    click("#search-md")
    tab.typeText("letak")
    check("the page sees the query", "el('search-result').textContent.includes('letak')")
    tab.press("Escape")
    check("Escape clears the search", s"${value("search-md")} === '' && $focused === 'search-md'", value("search-md"))

    // Escape and the clear button must also clear what was typed but not rendered yet.
    tab.slowDown(12)
    (1 to 5).foreach { n =>
      tab.typeText("rychle")
      tab.press("Escape")
      tab.typeText("x")
      stays(s"Escape right after fast typing clears it ($n)", s"${value("search-md")} === 'x'", value("search-md"))
      check(s"and the page agrees ($n)", "el('search-result').textContent.includes('x') && !el('search-result').textContent.includes('rychle')", "el('search-result').textContent")
      tab.press("Escape")
      stays(s"and it can be cleared again ($n)", s"${value("search-md")} === ''", value("search-md"))
      tab.typeText("a")
      waitFor("document.querySelector('#search-md ~ button') !== null", "the clear button")
      tab.eval("""(() => { const e = el('search-md'); e.setRangeText('bc', 1, 1, 'end');
        e.dispatchEvent(new Event('input', {bubbles: true})); document.querySelector('#search-md ~ button').click(); return 1 })()""")
      stays(s"the clear button clears unrendered text ($n)", s"${value("search-md")} === ''", value("search-md"))
    }
    tab.slowDown(1)

    page("text-area")
    click("#area-note")
    tab.typeText("prvni")
    tab.press("Enter")
    tab.typeText("druhy")
    check("a text area takes lines", s"${value("area-note")} === 'prvni\\ndruhy'", value("area-note"))
    tab.eval("(() => { window.node = el('area-note'); window.node.setSelectionRange(2, 2); return 1 })()")
    tab.typeText("XY")
    check(
      "and keeps the caret",
      "window.node === el('area-note') && window.node.value.startsWith('prXYvni') && window.node.selectionStart === 4",
      "[el('area-note').value, el('area-note').selectionStart]"
    )

    page("number-field")
    click("#num-width")
    tab.press("ArrowUp")
    check("an arrow key steps", s"/^210[.,]5$$/.test(${value("num-width")})", value("num-width"))
    tab.typeText("x")
    stays("letters are ignored", s"/^210[.,]5$$/.test(${value("num-width")})", value("num-width"))
    click("#num-qty ~ .mp-input-steps button:last-child")
    check("a button steps", s"${value("num-qty")} === '150'", value("num-qty"))
    click("#num-qty ~ .mp-input-steps button:first-child")
    click("#num-qty ~ .mp-input-steps button:first-child")
    click("#num-qty ~ .mp-input-steps button:first-child")
    check("and stops at the limit", s"${value("num-qty")} === '50'", value("num-qty"))

    click("#num-bound")
    tab.press("ArrowUp")
    check("a bound number reaches its owner", "el('num-owned').textContent === 'Width: 101'", "el('num-owned').textContent")
    tab.typeText("999")
    stays("a refused one does not", s"${value("num-bound")} === '101999' && el('num-owned').textContent === 'Width: 101'", value("num-bound"))
    click("#num-preset")
    check("and the owner's change replaces it", s"${value("num-bound")} === '210'", value("num-bound"))

    page("select-field")
    choose("sel-optional", 2)
    check("a select keeps the choice", s"${value("sel-optional")} === '2'", value("sel-optional"))
    check("two controls of one value agree", s"${value("sel-small")} === ${value("sel-always")}")
    choose("sel-small", 0)
    check("also after a change", s"${value("sel-always")} === '0'", value("sel-always"))
    click("#sel-reset")
    check("a reset shows in the select", s"${value("sel-optional")} === '0'", value("sel-optional"))

    page("form")
    click("#long-save")
    check("the summary lists all fields", "document.querySelectorAll('.mp-error-summary li').length === 5")
    click(".mp-error-summary li:nth-child(5) button")
    check("a click moves to the field", s"$focused === 'long-city'", focused)
    for (id, text) <- List("name" -> "Jana", "email" -> "a@b.cz", "street" -> "Dlouha 1", "code" -> "11000", "city" -> "Praha")
    do
      click(s"#long-$id")
      tab.typeText(text)
    check("the summary goes away", "document.querySelector('.mp-error-summary') === null")
    tab.press("Enter")
    check("Enter submits", "el('long-result').textContent === 'Submitted 1×'", "el('long-result').textContent")
    stays("once", "el('long-result').textContent === 'Submitted 1×'", "el('long-result').textContent")

  private def buttons(): Unit =
    println("Buttons")
    page("button")
    click("#btn-save")
    check("a click makes the button busy", "el('btn-save').ariaBusy === 'true'")
    checkFocus("which keeps the focus", s"$focused === 'btn-save'")
    click("#btn-save")
    stays("and ignores clicks", "el('btn-clicks').textContent === '1 clicks'", "el('btn-clicks').textContent")
    check("then it is ready again", "el('btn-save').ariaBusy !== 'true'", "el('btn-save').ariaBusy")
    checkFocus("still with the focus", s"$focused === 'btn-save'")
    if tab.sendsFocusEvents then
      tab.press("Enter")
      check("Enter clicks it once", "el('btn-clicks').textContent === '2 clicks'", "el('btn-clicks').textContent")
    check("a disabled link leads nowhere", "!el('btn-link-off').hasAttribute('href') && el('btn-link').hash === '#/button'")

  private def choices(): Unit =
    println("Choices")
    page("checkbox")
    val ticked = (id: String) => s"el('$id').checked"
    tab.eval("el('chk-terms').focus()")
    click("#chk-terms-label")
    check("a click on the label ticks the box", ticked("chk-terms"))
    stays("which never lost the focus", s"$focused === 'chk-terms' && blurs.length === 0", "blurs")
    if tab.sendsFocusEvents then tab.press(" ") else click("#chk-terms-label")
    check("the space bar unticks it", s"!${ticked("chk-terms")}")
    click("#chk-link")
    stays("a link in the label does not tick it", s"!${ticked("chk-terms")}")
    click("#chk-help-msg")
    check("the help text ticks it too", s"!${ticked("chk-help")}")
    check("a partly ticked box shows a dash", "el('chk-all').indeterminate")
    click("#chk-all")
    check("and ticks all of them", "document.querySelectorAll('#chk-parts input:checked').length === 2")
    click("#switch-on")
    check("a switch turns on", ticked("switch-on"))

    page("radio-group")
    def chosen(id: String) = s"[...document.querySelectorAll('#$id input')].findIndex(i => i.checked)"
    click("#radio-cards .mp-choice:nth-child(2)")
    check("a card is chosen", s"${chosen("radio-cards")} === 1", chosen("radio-cards"))
    check("also in the other looks", s"${chosen("radio-seg")} === 1", chosen("radio-seg"))
    if tab.sendsFocusEvents then
      tab.press("ArrowUp")
      check("an arrow key moves the choice", s"${chosen("radio-cards")} === 0", chosen("radio-cards"))
      check("and the focus", "document.activeElement === document.querySelector('#radio-cards input')")
      tab.press("ArrowUp")
      check("past one that is disabled", s"${chosen("radio-cards")} === 1", chosen("radio-cards"))
      tab.press("Tab")
      check("Tab leaves the whole group", "document.activeElement.closest('#radio-seg') !== null")
    val columns = "getComputedStyle(document.querySelector('#radio-cards > .mp-choices-cards')).gridTemplateColumns.split(' ').length"
    check("cards share the row", s"$columns === 3", columns)

  private def comboBoxes(): Unit =
    println("Combo boxes")
    page("combo-box")
    val open = "document.querySelector('.mp-options') !== null"
    val active = "document.querySelector('.mp-option-active .mp-option-name')?.textContent"
    click("#combo-rich")
    check("a click opens the list", open)
    check("with the text selected", "el('combo-rich').selectionEnd - el('combo-rich').selectionStart === 7", "el('combo-rich').selectionEnd")
    tab.typeText("sto")
    check("typing searches", s"${value("combo-rich")} === 'sto' && $active === 'Sweden'", active)
    tab.press("Escape")
    check("Escape closes it", s"!($open) && ${value("combo-rich")} === 'Czechia'", value("combo-rich"))
    checkFocus("and keeps the focus", s"$focused === 'combo-rich'")
    (1 to 9).foreach(_ => tab.press("ArrowDown"))
    check("arrow keys move", s"$active === 'Germany'", active)
    val inView = "(() => { const o = document.querySelector('.mp-option-active').getBoundingClientRect(), l = document.querySelector('.mp-options-list').getBoundingClientRect(); return o.top >= l.top && o.bottom <= l.bottom })()"
    check("and the list follows", inView)
    tab.press("Enter")
    check("Enter takes it", s"${value("combo-rich")} === 'Germany' && !($open)", value("combo-rich"))
    click("#combo-optional")
    click(".mp-option:nth-child(2)")
    check("a click takes an option", s"${value("combo-optional")} !== '' && !($open)", value("combo-optional"))
    checkFocus("and keeps the focus in the field", s"$focused === 'combo-optional'")
    tab.press("ArrowDown")
    if tab.sendsFocusEvents then
      tab.press("Tab")
      check("Tab closes the list", s"!($open)")
    click("#multi")
    tab.typeText("ice")
    tab.press("Enter")
    check("several can be chosen", "document.querySelectorAll('.mp-chip').length === 5", "document.querySelectorAll('.mp-chip').length")
    check("while the list stays open", open)
    if tab.sendsFocusEvents then
      click("h1")
      check("a click elsewhere closes it", s"!($open) && ${value("multi")} === ''", value("multi"))

  /** Tabs, folds and steps. */
  private def layout(): Unit =
    println("Layout")
    page("tabs")
    click("#parts-tab-0")
    tab.press("ArrowRight")
    check("an arrow key shows the next tab", s"$focused === 'parts-tab-1' && el('parts-panel').textContent === 'Address'", focused)
    tab.press("End")
    check("End the last one", s"$focused === 'parts-tab-2' && el('parts-tab-2').ariaSelected === 'true'", focused)
    check("the tabs are one tab stop", "document.querySelectorAll('[id^=parts-tab][tabindex=\"0\"]').length === 1")
    click("#acc details:nth-child(2) summary")
    check(
      "opening a fold closes the other one",
      "[...document.querySelectorAll('#acc details')].map(d => d.open).join() === 'false,true,false'",
      "[...document.querySelectorAll('#acc details')].map(d => d.open)"
    )

    page("stepper")
    check(
      "steps are side by side",
      "(() => { const [a, b] = document.querySelectorAll('#steps li'); return b.getBoundingClientRect().left >= a.getBoundingClientRect().right })()"
    )

  /** Enter on the focused button; a window that is never in front gets a click instead (see [[checkFocus]]). */
  private def pressButton(): Unit =
    if tab.sendsFocusEvents then tab.press("Enter")
    else { val _ = tab.eval("(() => { document.activeElement.click(); return 1 })()") }

  private def data(): Unit =
    println("Data table")
    page("table")
    val rows = "[...document.querySelectorAll('#orders tbody tr')]"
    val note = "document.querySelector('#orders section input')"
    click("#orders tbody tr:nth-child(2) td:nth-child(2)")
    click("#orders section input")
    tab.typeText("Fragile")
    tab.eval(s"(() => { window.note = $note; window.rowThree = $rows[2]; return 1 })()")
    click("#catalog-orders-search")
    tab.typeText("ord-2026-00")
    check("a search narrows the rows", s"$rows.length === 9 && $rows[2] === window.rowThree", s"$rows.length")
    check("the detail keeps its form", s"$note === window.note && $note.value === 'Fragile'", s"$note.value")
    check("the search keeps the focus", s"$focused === 'catalog-orders-search'", focused)
    click("#orders th:nth-child(4) button")
    check("the header tells the order", "document.querySelector('#orders th:nth-child(4)').ariaSort === 'ascending'")
    check("sorting does not disturb the detail either", s"$note === window.note && $note.value === 'Fragile'")

    val handle = "document.querySelector('#orders [role=separator]')"
    val list   = "document.querySelector('#orders .mp-dt-list-pane').getBoundingClientRect().width"
    tab.eval(s"$handle.scrollIntoView({block: 'center', behavior: 'instant'})")
    val spot = tab.eval(
      s"(() => { const r = $handle.getBoundingClientRect(); window.before = $list; return [r.x + r.width / 2, r.y + r.height / 2] })()"
    )
    val (x, y) = (spot(0).num, spot(1).num)
    tab.drag((x, y), (x - 80, y))
    check("dragging the handle moves it", s"Math.abs(window.before - $list - 80) < 14", s"window.before - $list")
    val ratio = s"$handle.getAttribute('aria-valuenow')"
    tab.eval(s"(() => { $handle.focus(); window.ratio = +$ratio; return 1 })()")
    tab.press("ArrowRight")
    check("an arrow key moves it by 5 %", s"+$ratio === window.ratio + 5", ratio)
    tab.press("Home")
    check("Home puts it back", s"$ratio === '52'", ratio)

    page("table")
    tab.eval("document.querySelector('#orders tbody tr:nth-child(3) .mp-dt-open').focus()")
    pressButton()
    check("Enter on a row opens its detail", "document.querySelector('#orders section') !== null")
    click("#orders .mp-dt-detail-actions .mp-icon-btn")
    check("closing it gives the focus back", s"$focused === 'catalog-orders-row-ORD-2026-003'", focused)

    pressButton()
    check("it opens again", "document.querySelector('#orders section') !== null")
    tab.press("Escape")
    check("Escape closes it too", "document.querySelector('#orders section') === null")
    check("and gives the focus back", s"$focused === 'catalog-orders-row-ORD-2026-003'", focused)

  private def controls(): Unit =
    println("Slider, color picker, inline edit, copy button")
    page("slider")
    val thumb = tab.eval(
      "(() => { const r = el('slider-opacity').getBoundingClientRect(); window.moves = []; el('slider-opacity').addEventListener('input', e => window.moves.push(+e.target.value)); return [r.x + 9 + (r.width - 18) * 0.6, r.y + r.height / 2, r.width - 18] })()"
    )
    val (x, y, length) = (thumb(0).num, thumb(1).num, thumb(2).num)
    tab.drag((x, y), (x - length * 0.4, y))
    check("dragging moves the slider", s"Math.abs(+${value("slider-opacity")} - 20) <= 1", value("slider-opacity"))
    check("on the way too, not only at the end", "window.moves.length > 1 && window.moves[0] > window.moves.at(-1)", "window.moves")
    check("letting go counts once", "el('slider-saves').textContent === 'Let go 1×'", "el('slider-saves').textContent")
    check("the value is written", s"el('slider-opacity').nextSibling.textContent === ${value("slider-opacity")} + '\\u00a0%'")
    tab.press("Home")
    tab.press("ArrowRight")
    check("keys move it", s"${value("slider-opacity")} === '1'", value("slider-opacity"))
    tab.eval("(() => { el('slider-readonly').focus(); return 1 })()")
    tab.press("ArrowRight")
    stays("a read-only slider stays", s"${value("slider-readonly")} === '1'", value("slider-readonly"))

    page("color-picker")
    val result = "getComputedStyle(el('color-result')).backgroundColor"
    click("#color [aria-label='#dc2626']")
    check("a swatch is chosen", s"$result === 'rgb(220, 38, 38)' && ${value("color-code")} === '#dc2626'", result)
    tab.press("ArrowRight")
    check("an arrow key takes the next one", s"$result === 'rgb(249, 115, 22)'", result)
    tab.eval("(() => { const c = el('color-code'); c.focus(); c.setSelectionRange(1, 3); return 1 })()")
    tab.typeText("AB")
    check("a typed code counts", s"$result === 'rgb(171, 115, 22)'", result)
    check("the caret stays, and the text as typed", s"el('color-code').selectionStart === 3 && ${value("color-code")} === '#AB7316'", value("color-code"))

    page("inline-edit")
    val title = "el('inline-title-view')?.textContent"
    click("#inline-title-view")
    check("it keeps the font of its place", "getComputedStyle(el('inline-title')).fontSize === '24px'", "getComputedStyle(el('inline-title')).fontSize")
    tab.typeText("Flyers")
    tab.press("Enter")
    check("typing replaces the text, Enter saves", s"$title === 'Flyers'", title)
    check("the focus is back on the value", s"$focused === 'inline-title-view'", focused)
    click("#inline-title-view")
    tab.typeText("Posters")
    tab.press("Escape")
    check("Escape takes it back", s"$title === 'Flyers'", title)
    if tab.sendsFocusEvents then
      click("#inline-title-view")
      tab.typeText("Labels")
      click(".kit-h1")
      check("a click elsewhere saves", s"$title === 'Labels'", title)

    page("copy-button")
    click("#copy-icon")
    check("copying says so", "el('copy-icon').parentElement.textContent === 'Copied'", "el('copy-icon').parentElement.textContent")
    Thread.sleep(2000)
    check("and only for a moment", "el('copy-icon').parentElement.textContent === ''")

  private def dates(): Unit =
    println("Dates")
    page("date")
    val day = "document.activeElement.textContent + ' ' + document.querySelector('.mp-cal-month').textContent"
    click("#date-plain")
    tab.press("ArrowDown")
    check("Arrow Down opens the calendar on the day", s"$day === '24 December 2026'", day)
    tab.press("ArrowDown")
    check("the next week", s"$day === '31 December 2026'", day)
    tab.press("ArrowRight")
    check("over the end of the month", s"$day === '1 January 2027'", day)
    tab.press("PageUp")
    check("a month back", s"$day === '1 December 2026'", day)
    pressButton()
    check("Enter chooses it", s"${value("date-plain")} === '01/12/2026' && el('date-raw').textContent === '2026-12-01'")
    check("the focus is back in the field", s"$focused === 'date-plain'", focused)
    tab.press("ArrowDown")
    tab.press("Escape")
    check("Escape closes it", s"document.querySelector('.mp-cal') === null && $focused === 'date-plain'", focused)
    tab.eval("(() => { el('date-plain').select(); return 1 })()")
    tab.typeText("5.3.2027")
    check("typed text stays as typed", s"${value("date-plain")} === '5.3.2027' && el('date-raw').textContent === '2027-03-05'")

    click("#date-deadline ~ [aria-haspopup]")
    tab.press("Escape")
    checkFocus("a look into the calendar shows no error", s"${invalid("date-deadline")} !== 'true'")

    click("#date-range-from ~ [aria-haspopup]")
    click(".mp-cal-day[aria-label*='14 December']")
    check("after the start comes the end", "document.querySelector('.mp-cal-caption').textContent === 'To'")
    click(".mp-cal-day[aria-label*='16 December']")
    check(
      "both ends are chosen",
      s"${value("date-range-from")} === '14/12/2026' && ${value("date-range-to")} === '16/12/2026'",
      value("date-range-to")
    )
    check("and the calendar is closed", "document.querySelector('.mp-cal') === null")

  /** Picks an option. The list of a native select opens outside the page, where no key or click can reach it. */
  private def choose(id: String, index: Int): Unit =
    tab.eval(
      s"(() => { const e = el('$id'); e.focus(); e.selectedIndex = $index; e.dispatchEvent(new Event('change', {bubbles: true})); return 1 })()"
    )

  private def looks(): Unit =
    println("Looks")
    page("text-field")
    List("error" -> "rose", "warning" -> "amber", "success" -> "emerald").foreach { (id, colour) =>
      check(s"$id border", s"${boxBorder(s"tf-$id")} === ${token(colour)}", boxBorder(s"tf-$id"))
    }
    check(
      "read-only is dashed",
      "getComputedStyle(el('tf-readonly').closest('.mp-input-box')).borderTopStyle === 'dashed'"
    )
    val bubble = "getComputedStyle(el('tf-email-tip')).display"
    check("the tooltip is hidden", s"$bubble === 'none'")
    click("#tf-email-tip-btn")
    check("a tap opens it", s"$bubble === 'block'")
    page("text-field")
    tab.eval("el('tf-email-tip-btn').focus()")
    checkFocus("keyboard focus opens it", s"$bubble === 'block'")
    tab.press("Escape")
    check("Escape closes it", s"$bubble === 'none'")
    checkFocus("and leaves the focus where it was", s"$focused === 'tf-email-tip-btn'")
    check("autofill is set", "el('tf-email').autocomplete === 'email'", "el('tf-email').autocomplete")
    check("text inputs have no second outline", "getComputedStyle(el('tf-email')).outlineStyle === 'none'")

  private def overlays(): Unit =
    println("Overlays")
    page("dialog")
    val width = "document.querySelector('.kit-main').getBoundingClientRect().width"
    tab.eval(s"window.before = $width")
    click("#dlg-open")
    check("a dialog focuses its first field", s"$focused === 'dlg-name'", focused)
    check("the page behind does not scroll", "getComputedStyle(document.body).overflowY === 'hidden'")
    check("and does not jump", s"$width === window.before", s"[$width, window.before]")
    val order = List("dlg-email", "dlg-cancel", "dlg-save", "", "dlg-name")
    order.foreach { next =>
      tab.press("Tab")
      check(s"Tab stays inside (${if next.isEmpty then "close" else next})", s"$focused === '$next' && el('dlg-form').contains(document.activeElement)", focused)
    }
    tab.pressShiftTab()
    tab.pressShiftTab()
    check("and Shift+Tab too", s"$focused === 'dlg-save'", focused)
    tab.press("Escape")
    check("Escape closes it", "el('dlg-form') === null")
    check("and gives the focus back", s"$focused === 'dlg-open'", focused)
    check("the page scrolls again", "getComputedStyle(document.body).overflowY !== 'hidden'")

    click("#dlg-open")
    tab.typeText("Jana")
    click("#dlg-email")
    tab.typeText("a@b.cz")
    tab.press("Enter")
    check("Enter submits", "el('dlg-save').ariaBusy === 'true'")
    tab.press("Escape")
    stays("a dialog that is saving stays open", "el('dlg-form') !== null")
    check("then it closes by itself", "el('dlg-form') === null && el('dlg-saved').textContent === 'Saved 1×'", "el('dlg-saved').textContent")

    val shown = "(() => { const i = [...document.querySelectorAll('[role=menuitem]')].at(-1); if (!i) return false; const r = i.getBoundingClientRect(); return i.contains(document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2)) })()"
    click("#nest-open")
    click("#nest-menu")
    check("a menu is not cut off by a dialog", shown)
    click("#nest-open-2")
    check("a click outside closes the menu and still works", "document.querySelector('[role=menu]') === null && el('nest-2') !== null")
    tab.press("Escape")
    check("Escape closes the upper dialog", s"el('nest-2') === null && el('nest-1') !== null && $focused === 'nest-open-2'", focused)
    tab.press("Escape")
    check("then the lower one", s"el('nest-1') === null && $focused === 'nest-open'", focused)
    click("#confirm-danger")
    check("a destructive action starts on Cancel", "document.activeElement.textContent === 'Cancel'")

    page("menu")
    click("#menu-btn")
    check("a menu focuses its first item", s"$focused === 'menu-edit'", focused)
    tab.press("Tab")
    check("Tab closes it and moves on", s"document.querySelector('[role=menu]') === null && $focused === 'menu-next'", focused)
    click("#menu-btn")
    if tab.sendsFocusEvents then tab.press("Enter") else click("#menu-edit")
    check("Enter chooses", s"el('menu-chosen').textContent === 'Edit' && $focused === 'menu-btn'", focused)
    click("#pop-btn")
    check("a popover focuses its field", s"$focused === 'pop-email'", focused)
    click(".kit-h1")
    check("a click on the page closes it", "el('pop') === null")
    val inWindow = "(() => { const r = document.querySelector('[role=menu]').getBoundingClientRect(); return r.left >= 0 && r.top >= 0 && r.right <= innerWidth && r.bottom <= innerHeight })()"
    for side <- List("left", "middle", "right") do
      tab.eval(s"(() => { const b = el('edge-$side'); b.scrollIntoView({block: 'end', behavior: 'instant'}); b.click(); return 1 })()")
      check(s"a menu near an edge is seen whole ($side)", inWindow, "JSON.stringify(document.querySelector('[role=menu]').getBoundingClientRect())")
      tab.press("Escape")

    println("Feedback")
    page("toast")
    val toasts = "document.querySelectorAll('.mp-toast').length"
    click("#toast-Success")
    check(
      "a toast shows at the top centre",
      "(() => { const t = document.querySelector('.mp-toast'); if (!t) return false; const r = t.getBoundingClientRect(); return r.top < 120 && Math.abs(r.x + r.width / 2 - document.documentElement.clientWidth / 2) < 2 })()",
      "JSON.stringify(document.querySelector('.mp-toast')?.getBoundingClientRect())"
    )
    // The real click leaves the pointer on the toast; it must not count as one outside the dialog.
    click("#toast-dialog")
    click("#toast-above")
    click(".mp-toast:last-child .mp-toast-text")
    stays("a toast above a dialog takes clicks and the dialog stays", "document.querySelector('[role=dialog]') !== null")
    Thread.sleep(5000)
    check("the pointer on it keeps it", s"$toasts > 0", toasts)
    click(".mp-toast:last-child .mp-toast-close")
    tab.press("Escape")
    check("Escape still closes the dialog", "document.querySelector('[role=dialog]') === null")
    click("#toast-undo")
    click(".mp-toast-action")
    check("the action runs and dismisses", "el('toast-undone').textContent === 'Undone 1×' && document.querySelector('.mp-toast-action') === null", "el('toast-undone').textContent")
end Checks

object Browsers:
  private def firstOf(env: String, candidates: String*): String =
    sys.env.get(env).orElse(candidates.find { c =>
      if c.startsWith("/") then os.exists(os.Path(c))
      else os.proc("which", c).call(check = false, stdout = os.Pipe, stderr = os.Pipe).exitCode == 0
    }).getOrElse(sys.error(s"Browser not found; set $env"))

  /** Starts a browser and waits for the line that names its WebSocket. */
  private def start(marker: String, env: Map[String, String], command: os.Shellable*): (os.SubProcess, String) =
    val process = os.proc(command*).spawn(env = env, stderr = os.Pipe, stdout = os.Pipe)
    val address = Iterator
      .continually(process.stderr.readLine())
      .takeWhile(_ != null)
      .find(_.contains(marker))
      .map(l => l.substring(l.indexOf("ws://")).trim)
      .getOrElse(sys.error("the browser did not start"))
    // Keep reading, or the browser blocks once the pipe is full.
    Thread.ofVirtual().start(() => while process.stderr.readLine() != null do ())
    (process, address)

  def chrome(profile: os.Path): (os.SubProcess, Tab) =
    val bin = firstOf(
      "CHROME_BIN",
      "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
      "google-chrome",
      "chromium",
      "chromium-browser"
    )
    val (process, address) = start(
      "DevTools listening on", Map.empty,
      bin, "--headless=new", "--remote-debugging-port=0", s"--user-data-dir=$profile", "--no-first-run",
      "--no-default-browser-check", "--window-size=1280,900", if sys.env.contains("CI") then Seq("--no-sandbox") else Seq(),
      "about:blank"
    )
    val list = HttpClient.newHttpClient().send(
      HttpRequest.newBuilder(URI.create(s"http://${URI.create(address).getAuthority}/json/list")).build(),
      HttpResponse.BodyHandlers.ofString()
    )
    val tab = ujson.read(list.body()).arr.find(_("type").str == "page").get
    (process, ChromeTab(JsonSocket(tab("webSocketDebuggerUrl").str)))

  def firefox(profile: os.Path): (os.SubProcess, Tab) =
    val bin = firstOf("FIREFOX_BIN", "/Applications/Firefox.app/Contents/MacOS/firefox", "firefox")
    // A home of its own: Firefox on macOS does not start without its folder in the user's Library, and leaves one there.
    List("Library/Application Support", "Library/Caches", "p").foreach(d => os.makeDir.all(profile / os.RelPath(d)))
    // Focus events also in a window that is not in front, and Tab stops at buttons as on other systems.
    os.write(
      profile / "p" / "user.js",
      """user_pref("focusmanager.testmode", true);
        |user_pref("accessibility.tabfocus", 7);
        |""".stripMargin
    )
    val (process, address) = start(
      "WebDriver BiDi listening on", Map("HOME" -> profile.toString, "CFFIXED_USER_HOME" -> profile.toString),
      bin, "--headless", "--no-remote", "--remote-debugging-port=0", "--profile", (profile / "p").toString, "about:blank"
    )
    (process, FirefoxTab(JsonSocket(s"$address/session")))

/** Serves the catalog page and its linked script. */
def serve(roots: os.Path*): HttpServer =
  val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
  server.createContext("/", (x: HttpExchange) =>
    val name = x.getRequestURI.getPath.stripPrefix("/") match
      case ""   => "index.html"
      case path => path
    val file = roots.map(_ / os.RelPath(name)).find(f => os.isFile(f) && roots.exists(f.startsWith))
    val body = file.fold(Array.emptyByteArray)(os.read.bytes)
    if name.endsWith(".html") then x.getResponseHeaders.add("Content-Type", "text/html; charset=utf-8")
    if name.endsWith(".js") then x.getResponseHeaders.add("Content-Type", "text/javascript; charset=utf-8")
    x.sendResponseHeaders(if file.isDefined then 200 else 404, if body.isEmpty then -1 else body.length)
    if body.nonEmpty then x.getResponseBody.write(body)
    x.close()
  )
  server.start()
  server

@main def kitBrowserCheck(args: String*): Unit =
  // The server's threads would keep a failed run alive.
  try run(args)
  catch case e: Throwable => { println(e); sys.exit(1) }

def run(args: Seq[String]): Unit =
  val root   = Iterator.iterate(os.pwd)(_ / os.up).find(p => os.exists(p / "build.mill")).get
  val linked = root / "out" / "apps" / "web" / "kit-catalog" / "fastLinkJS.dest"
  if !os.exists(linked / "main.js") then sys.error("Run ./mill apps.web.kit-catalog.fastLinkJS first")
  val server  = serve(root / "apps" / "web" / "kit-catalog" / "src" / "main" / "resources", linked)
  val profile = os.temp.dir(prefix = "kit-check")
  val name    = args.headOption.getOrElse("chrome")
  val (process, tab) = name match
    case "chrome"  => Browsers.chrome(profile)
    case "firefox" => Browsers.firefox(profile)
    case other     => sys.error(s"Unknown browser '$other'. Expected: chrome | firefox")
  val checks = Checks(tab, s"http://127.0.0.1:${server.getAddress.getPort}")
  val done =
    try { checks.all(); true }
    catch case e: Exception => { println(s"  FAIL  $e"); false }
    finally
      process.destroy(shutdownGracePeriod = 2000)
      server.stop(0)
  println(s"$name: ${checks.count} passed, ${checks.result.size} failed")
  sys.exit(if done && checks.result.isEmpty then 0 else 1)
