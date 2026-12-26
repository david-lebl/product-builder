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
  /** Moves the pressed mouse from one point to another. */
  def drag(x1: Double, y1: Double, x2: Double, y2: Double): Unit
  /** Composes `steps` and commits `result`, as a dead key or an input method does. False when not supported. */
  def compose(steps: Seq[String], result: String): Boolean
  def sendsFocusEvents: Boolean
  /** Runs the page `times` slower, as a busy machine does. Does nothing where that is not supported. */
  def slowDown(times: Int): Unit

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
  private def key(kind: String, key: String, code: Int, text: String, modifiers: Int = 0): Unit =
    val _ = ws.call(
      "Input.dispatchKeyEvent",
      ujson.Obj(
        "type"                  -> kind,
        "key"                   -> key,
        "windowsVirtualKeyCode" -> code,
        "text"                  -> text,
        "modifiers"             -> modifiers
      )
    )
  def typeText(text: String): Unit = text.foreach { c =>
    key("keyDown", c.toString, 0, c.toString)
    key("keyUp", c.toString, 0, "")
  }
  def press(name: String): Unit =
    val (code, text) = name match
      case "Enter"     => (13, "\r")
      case "Tab" | "Shift+Tab" => (9, "")
      case "Escape"    => (27, "")
      case "End"       => (35, "")
      case "Home"      => (36, "")
      case "ArrowUp"   => (38, "")
      case "ArrowDown" => (40, "")
      case "ArrowRight" => (39, "")
      case "ArrowLeft"  => (37, "")
      case "Space"      => (32, " ")
    val shift = if name.startsWith("Shift+") then 8 else 0
    val real  = if name == "Space" then " " else name.stripPrefix("Shift+")
    key(if text.isEmpty then "rawKeyDown" else "keyDown", real, code, text, shift)
    key("keyUp", real, code, "", shift)
  def clickAt(x: Double, y: Double): Unit = List("mousePressed", "mouseReleased").foreach { kind =>
    ws.call(
      "Input.dispatchMouseEvent",
      ujson.Obj("type" -> kind, "x" -> x, "y" -> y, "button" -> "left", "clickCount" -> 1)
    )
  }
  def drag(x1: Double, y1: Double, x2: Double, y2: Double): Unit =
    List(("mousePressed", x1, y1), ("mouseMoved", (x1 + x2) / 2, (y1 + y2) / 2), ("mouseMoved", x2, y2),
      ("mouseReleased", x2, y2)).foreach { (kind, x, y) =>
      ws.call(
        "Input.dispatchMouseEvent",
        ujson.Obj("type" -> kind, "x" -> x, "y" -> y, "button" -> "left", "buttons" -> 1, "clickCount" -> 1)
      )
    }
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
  private def keys(values: Seq[String], shift: Boolean = false): Unit = perform(
    ujson.Obj(
      "type"    -> "key",
      "id"      -> "keyboard",
      "actions" -> {
        val pressed = values.flatMap(v =>
          List(ujson.Obj("type" -> "keyDown", "value" -> v), ujson.Obj("type" -> "keyUp", "value" -> v))
        )
        def held(kind: String) = Option.when(shift)(ujson.Obj("type" -> kind, "value" -> "\uE008")).toList
        held("keyDown") ++ pressed ++ held("keyUp")
      }
    )
  )
  def typeText(text: String): Unit = keys(text.map(_.toString))
  def press(name: String): Unit    = keys(Seq(name match
    case "Enter"     => "\uE007"
    case "Tab"       => "\uE004"
    case "Escape"    => "\uE00C"
    case "ArrowUp"   => "\uE013"
    case "ArrowDown" => "\uE015"
    case "ArrowRight" => "\uE014"
    case "ArrowLeft"  => "\uE012"
    case "End"       => "\uE010"
    case "Home"      => "\uE011"
    case "Shift+Tab" => "\uE004"
    case other       => other
  ), shift = name.startsWith("Shift+"))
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
  def drag(x1: Double, y1: Double, x2: Double, y2: Double): Unit =
    def move(x: Double, y: Double) = ujson.Obj("type" -> "pointerMove", "x" -> x.toInt, "y" -> y.toInt)
    perform(
      ujson.Obj(
        "type"    -> "pointer",
        "id"      -> "mouse",
        "actions" -> ujson.Arr(
          move(x1, y1),
          ujson.Obj("type" -> "pointerDown", "button" -> 0),
          move((x1 + x2) / 2, (y1 + y2) / 2),
          move(x2, y2),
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
    Thread.sleep(200) // kyo-ui paints first and listens to events a few milliseconds later; nothing tells when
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
    waitFor(s"document.querySelector(${quote(selector)}) !== null", selector)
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
    dates()
    choices()
    buttons()
    layout()
    dialogs()
    menus()
    toasts()
    looks()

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
    tab.eval("(() => { const e = el('tf-email'); window.node = e; window.blurs = []; e.type = e.type; e.selectionStart; return 1 })()")
    tab.typeText("@example.com")
    check("fast typing loses nothing", s"${value("tf-email")} === 'jana@example.com'", value("tf-email"))
    check("the error disappears while typing", s"${invalid("tf-email")} === 'false'")
    stays("the input is never replaced and never blurs", "window.node === el('tf-email') && blurs.length === 0", "blurs")

    page("form")
    click("#form-name")
    tab.typeText("ab")
    tab.eval("(() => { window.node = el('form-name'); window.node.setSelectionRange(1, 1); return 1 })()")
    tab.typeText("Z")
    check(
      "the caret stays in the middle of the text",
      "el('form-name').value === 'aZb' && el('form-name').selectionStart === 2",
      "[el('form-name').value, el('form-name').selectionStart]"
    )
    tab.eval("document.execCommand('undo')")
    check("undo works", "window.node === el('form-name') && el('form-name').value !== 'aZb'", value("form-name"))
    click("label[for='form-email']")
    check("clicking a label focuses its input", s"$focused === 'form-email'", focused)

  private def dialogs(): Unit =
    println("Dialogs")
    val inside = (id: String) => s"el('$id') !== null && el('$id').contains(document.activeElement)"
    page("dialog")
    click("#open-plain")
    check("a dialog takes the focus", s"$focused === 'dialog-plain'", focused)
    check("and stops the page from scrolling", "getComputedStyle(document.documentElement).overflowY === 'hidden'")
    tab.press("Tab")
    checkFocus("Tab goes to its first control", s"${inside("dialog-plain")} && document.activeElement.ariaLabel === 'Close'")
    tab.press("Shift+Tab")
    checkFocus("Shift and Tab from there to its last one", s"$focused === 'dialog-agree'")
    tab.press("Tab")
    checkFocus("and Tab back to the first", "document.activeElement.ariaLabel === 'Close'")
    tab.press("Escape")
    check("Escape closes it", "el('dialog-plain') === null")
    check("the focus returns to the button", s"$focused === 'open-plain'", focused)
    check("and the page scrolls again", "getComputedStyle(document.documentElement).overflowY !== 'hidden'")
    tab.clickAt(0, 0)
    click("#open-plain")
    waitFor("el('dialog-plain') !== null", "the dialog")
    Thread.sleep(300)
    tab.clickAt(8, 300)
    check("a click next to it closes it", "el('dialog-plain') === null")

    tab.eval("document.querySelector('[data-page]').style.animation = 'mp-fade-in 1ms both'")
    click("#open-plain")
    check(
      "it covers the header also from an animated container",
      "document.elementFromPoint(innerWidth - 40, 25)?.className.includes('mp-overlay')"
    )
    tab.press("Escape")

    click("#open-form")
    check("a field can get the focus instead", s"$focused === 'dialog-name'", focused)
    Thread.sleep(300)
    tab.clickAt(8, 300)
    stays("a form stays open on a click next to it", "el('dialog-form') !== null")
    click("#dialog-search")
    tab.typeText("abc")
    tab.press("Escape")
    check("Escape empties a search field first", s"${value("dialog-search")} === ''", value("dialog-search"))
    stays("and does not close the dialog", "el('dialog-form') !== null")
    click("#dialog-nested")
    check("a second dialog opens above", s"$focused === 'confirm-dialog'", focused)
    tab.press("Escape")
    check("Escape closes only the upper one", "el('confirm-dialog') === null && el('dialog-form') !== null")
    check("the focus returns into the lower one", s"$focused === 'dialog-nested'", focused)
    tab.press("Escape")
    check("then the lower one", "el('dialog-form') === null")
    check("and to the page", s"$focused === 'open-form'", focused)

    click("#open-confirm")
    click("#confirm-dialog .mp-btn-danger")
    check("a missing reason keeps the question open", s"$focused === 'confirm-reason'", focused)
    tab.typeText("old")
    click("#confirm-dialog .mp-btn-danger")
    check("the reason reaches the action", "el('dialog-result').textContent === 'deleted: old'", "el('dialog-result').textContent")

    click("#open-long")
    check(
      "a long dialog scrolls between its header and footer",
      """(() => { const d = el('dialog-long'); if (!d) return false; const b = d.querySelector('.mp-dialog-body'); const f = d.querySelector('.mp-dialog-foot');
         return b.scrollHeight > b.clientHeight && f.getBoundingClientRect().bottom <= innerHeight })()"""
    )
    tab.press("Escape")

    page("drawer")
    click("#open-drawer")
    check("a drawer is as high as the page", "el('drawer-main')?.getBoundingClientRect().height === innerHeight")
    tab.press("Escape")
    check("and closes like a dialog", s"el('drawer-main') === null && $focused === 'open-drawer'", focused)

    page("popover")
    click("#open-popover")
    check("a popover opens", "el('popover-size') !== null")
    click("#popover-width")
    tab.press("Escape")
    check("and closes on Escape", s"el('popover-size') === null && $focused === 'open-popover'", focused)

  private def menus(): Unit =
    println("Menus")
    page("action-menu")
    val item = "document.activeElement.textContent"
    click("#menu-demo-button")
    check("the first item has the focus", s"$item === 'Edit'", item)
    tab.press("ArrowDown")
    check("the arrows move", s"$item === 'Duplicate'", item)
    tab.press("End")
    check("End goes to the last", s"$item === 'Delete…'", item)
    tab.press("ArrowDown")
    check("and from there around", s"$item === 'Edit'", item)
    tab.press("Escape")
    check("Escape closes it", s"el('menu-demo') === null && $focused === 'menu-demo-button'", focused)
    tab.press("ArrowDown")
    check("an arrow opens it", s"el('menu-demo') !== null && $item === 'Edit'", item)
    if tab.sendsFocusEvents then
      tab.press("Enter")
      check("Enter runs the item", "el('menu-result').textContent.startsWith('edited')", "el('menu-result').textContent")
      stays("only once", "el('menu-result').textContent === 'edited 1×'", "el('menu-result').textContent")
      check("and closes the menu", s"el('menu-demo') === null && $focused === 'menu-demo-button'", focused)
      tab.press("ArrowDown")
      check("the menu opens again", s"$item === 'Edit'", item)
    click("#menu-demo .mp-action-menu-item-danger")
    check("an item can open a dialog", s"$focused === 'confirm-dialog'", focused)
    tab.press("Escape")
    check("which gives the focus back to the menu's button", s"el('confirm-dialog') === null && $focused === 'menu-demo-button'", focused)

    page("multi-select")
    click("#multi-main")
    tab.typeText("k")
    check("typing opens the list", "el('multi-main-popup') !== null")
    tab.press("Escape")
    check("the first Escape empties the search", s"${value("multi-main")} === ''", value("multi-main"))
    tab.typeText("k")
    tab.press("Escape")
    tab.press("Escape")
    check("the next one closes the list", "el('multi-main-popup') === null")

  private def toasts(): Unit =
    println("Toasts")
    page("toasts")
    val texts = "[...document.querySelectorAll('.mp-toast-text')].map(e => e.textContent)"
    click("#toast-error")
    click("#toast-warning")
    check("messages stack, the newest last", s"$texts.join() === 'The order could not be sent,The price has changed'", texts)
    click("#toast-same")
    click("#toast-same")
    check("the same message is not repeated", s"$texts.length === 3", texts)
    click("#toast-undo")
    check("the oldest makes room", s"$texts.length === 3 && $texts[2] === 'Line removed'", texts)
    click(".mp-toast-action")
    check("an action runs", "el('toast-result').textContent === 'undone'")
    check("and closes its message", s"!$texts.includes('Line removed')", texts)
    click(".mp-toast-close")
    check("the close button works", s"$texts.length === 1", texts)
    waitFor(s"$texts.length === 0", "messages to go away on their own")
    check("messages go away on their own", s"$texts.length === 0", texts)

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
    language("CS")
    click("#form-name ~ button")
    tab.press("Tab")
    check("errors follow the language", "el('form-name-msg').textContent === 'Toto pole je povinné'", "el('form-name-msg').textContent")
    language("EN")

  private def composition(): Unit =
    println("Text composition")
    page("form")
    click("#form-name")
    tab.typeText("Ren")
    tab.eval("window.node = el('form-name')")
    if tab.compose(Seq("´", "é"), "é") then
      tab.typeText("e")
      check("a dead key composes a letter", s"${value("form-name")} === 'Renée'", value("form-name"))
      stays("in the same input", "window.node === el('form-name') && blurs.length === 0", "blurs")
    else println("  skip  this browser cannot be driven to compose text")

    page("text-field")
    click("#tf-mask")
    tab.typeText("12000")
    check("a mask formats while typing", s"${value("tf-mask")} === '120 00'", value("tf-mask"))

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

  /** The space bar. Firefox does not click a box for keys that come from a script, so there it is a click. */
  private def space(): Unit =
    if tab.sendsFocusEvents then tab.press("Space")
    else tab.eval("(() => { document.activeElement.click(); return 1 })()")

  private def language(code: String): Unit =
    tab.eval(s"[...document.querySelectorAll('.kit-top label')].find(b => b.textContent === '$code').click()")

  /** The label of the chosen option of a group. */
  private def chosen(id: String): String =
    s"[...el('$id').querySelectorAll('input:checked')].map(i => i.closest('label').textContent).join()"

  private def choices(): Unit =
    println("Choices")
    page("choice-group")
    check("a group in a form shows its value", s"${chosen("ch-form")} === 'Matte'", chosen("ch-form"))
    click("#ch-refused .mp-choice:nth-child(2)")
    check("a refused choice goes back", s"${chosen("ch-refused")} === 'Matte'", chosen("ch-refused"))
    List("ch-list", "ch-pills", "ch-segmented", "ch-small").foreach { id =>
      click(s"#$id .mp-choice:nth-child(1)")
      check(s"$id: a click chooses", s"${chosen(id)} === 'Matte'", chosen(id))
      tab.press("ArrowRight")
      check("an arrow key moves the choice", s"${chosen(id)} === 'Gloss'", chosen(id))
      check("and the focus stays in the group", s"el('$id').contains(document.activeElement) && document.activeElement.checked")
    }
    check("groups of one value agree", s"${chosen("ch-list")} === 'Gloss'", chosen("ch-list"))
    click("#ch-cards .mp-choice:nth-child(3)")
    stays("a disabled card cannot be chosen", s"!${chosen("ch-cards")}.includes('Recycled')", chosen("ch-cards"))
    click("#ch-many .mp-choice:nth-child(2)")
    check("a checkbox group takes several", s"${chosen("ch-many")} === 'Matte,Gloss'", chosen("ch-many"))
    space()
    check("Space unticks", s"${chosen("ch-many")} === 'Matte'", chosen("ch-many"))
    click("#ch-many-pills .mp-choice:nth-child(2)")
    click("#ch-many-pills .mp-choice:nth-child(3)")
    check("two quick clicks both count", "el('ch-many').querySelectorAll('input:checked').length === 3", chosen("ch-many"))
    check("an unmade required choice is invalid", s"${invalid("ch-required")} === 'true'")
    click("#ch-required .mp-choice:nth-child(1)")
    check("until it is made", s"${invalid("ch-required")} === 'false'")

    page("checkbox")
    click("label[for='cb-plain']")
    check("a label ticks its box", "el('cb-plain').checked && el('cb-switch').checked")
    click("#cb-switch")
    check("the switch changes the same value", "!el('cb-plain').checked && !el('cb-switch').checked")
    space()
    check("also with the keyboard", "el('cb-plain').checked && el('cb-switch').checked && document.activeElement.id === 'cb-switch'", focused)
    click("#cb-terms")
    check("ticking corrects the error", s"${invalid("cb-terms")} === 'false'")
    click("#cb-card")
    check("a card closes", "el('cb-folds') === null")

    page("combo-box")
    click("#combo-main")
    check("the search has the focus", "document.activeElement.matches('.mp-combo-input')", "document.activeElement.className")
    tab.typeText("300 kridovy")
    check("words match in any order without accents", "document.querySelectorAll('[role=option]').length === 2", "document.querySelectorAll('[role=option]').length")
    tab.press("ArrowDown")
    tab.press("Enter")
    check("Enter chooses", "el('combo-result').textContent.startsWith('Křídový mat 300')", "el('combo-result').textContent")
    stays("and does not submit the form", "el('combo-result').textContent.endsWith('submitted 0×')", "el('combo-result').textContent")
    checkFocus("the focus is back on the field", "document.activeElement.id === 'combo-main'")
    tab.press("Enter")
    check("Enter opens it again at the chosen option", "document.querySelector('.mp-combo-option-active')?.textContent.includes('Křídový mat 300')")
    tab.press("Escape")
    check("Escape closes it", "document.querySelector('[role=listbox]') === null")
    checkFocus("and returns the focus", "document.activeElement.id === 'combo-main'")

    page("multi-select")
    click("#multi-main")
    tab.typeText("krida")
    check("typing opens the matching options", "document.querySelectorAll('.mp-ms-options input').length === 2", "document.querySelectorAll('.mp-ms-options input').length")
    click(".mp-ms-options .mp-choice:nth-child(1)")
    check("a click adds a value", "el('multi-result').textContent === 'Kraft, Křída lesk'", "el('multi-result').textContent")
    check("and the list stays open", "document.querySelectorAll('.mp-ms-options input').length === 2")
    click(".mp-ms-foot button:last-child")
    checkFocus("the button closes it and returns the focus", "document.querySelector('.mp-ms-options') === null && document.activeElement.id === 'multi-main'")
    click(".mp-tag-remove")
    check("a tag removes its value", "el('multi-result').textContent === 'Křída lesk'", "el('multi-result').textContent")

  private def dates(): Unit =
    println("Dates")
    page("date-field")
    val raw = "el('date-raw').textContent"
    check("a date input with its limits", "el('date-december').min === '2026-12-01' && el('date-december').max === '2026-12-31'")
    check("read-only shows the date without a calendar", "el('date-readonly').type === 'text' && el('date-readonly').readOnly")
    tab.eval("(() => { window.node = el('date-plain'); window.node.focus(); return 1 })()")
    tab.typeText("03032026") // the same with the month or the day first
    checkFocus("a typed date", s"$raw === '2026-03-03'")
    stays("the input is never replaced", "window.node === el('date-plain') && blurs.length === 0", "blurs")
    set("date-december", "2027-01-05")
    tab.eval("(() => { el('date-december').focus(); el('date-december').blur(); return 1 })()")
    checkFocus("a date after the last one is refused", s"${invalid("date-december")} === 'true'")
    set("date-period-from", "2026-12-10")
    check("the end's calendar starts at the start", "el('date-period-to').min === '2026-12-10'", "el('date-period-to').min")
    set("date-period-to", "2026-12-09")
    click("#period-submit")
    check("an end before the start stops the submit", s"${invalid("date-period-to")} === 'true' && el('period-result').textContent === '–'")
    set("date-period-to", "2026-12-12")
    click("#period-submit")
    check("a period is submitted", "el('period-result').textContent === '2026-12-10 – 2026-12-12'", "el('period-result').textContent")

  /** Sets a date as the browser's calendar does, which is outside the page. */
  private def set(id: String, date: String): Unit =
    tab.eval(
      s"(() => { const e = el('$id'); e.value = '$date'; e.dispatchEvent(new Event('input', {bubbles: true})); e.dispatchEvent(new Event('change', {bubbles: true})); return 1 })()"
    )

  private def layout(): Unit =
    println("Layout")
    val content = "el('tabs-content').textContent"
    page("tabs")
    click("#demo-tabs-tab-1")
    check("a click opens a tab", s"$content === 'Content of finishes'", content)
    check("only the open tab is in the Tab order", "document.querySelectorAll('#demo-tabs-tab-0,#demo-tabs-tab-1,#demo-tabs-tab-2').length === 3 && el('demo-tabs-tab-1').tabIndex === 0 && el('demo-tabs-tab-0').tabIndex === -1")
    tab.eval("el('demo-tabs-tab-1').focus()")
    tab.press("ArrowRight")
    check("an arrow key opens the next one", s"$content === 'Content of rules'", content)
    checkFocus("and moves the focus", s"$focused === 'demo-tabs-tab-2'")
    tab.press("ArrowRight")
    check("after the last comes the first", s"$content === 'Content of materials'", content)
    tab.press("End")
    check("End opens the last", s"$content === 'Content of rules'", content)
    tab.press("Home")
    check("Home the first", s"$content === 'Content of materials'", content)
    checkFocus("which has the focus", s"$focused === 'demo-tabs-tab-0'")

    page("disclosure")
    check("closed at first", "el('price-parts').ariaExpanded === 'false' && el('price-parts-content') === null")
    click("#price-parts")
    check("a click opens it", "el('price-parts').ariaExpanded === 'true' && el('price-parts-content') !== null")
    checkFocus("and keeps the focus", s"$focused === 'price-parts'")
    click("#faq-time")
    check("parts of an accordion open on their own", "el('faq-time-content') !== null && el('faq-files-content') !== null")

    page("data-table")
    tab.eval("localStorage.removeItem('mpbuilder.split.kit.papers')")
    val rows = "document.querySelectorAll('.mp-dt-row')"
    check("one page of rows", s"$rows.length > 0 && $rows.length < 27", s"$rows.length")
    tab.eval(s"$rows[1].focus()")
    val top = tab.eval("scrollY").num
    space()
    check("Space opens the focused row", "el('table-detail')?.textContent.includes('g/m²')")
    stays("without scrolling the page", s"Math.abs(scrollY - $top) < 2", "scrollY")
    checkFocus("the focus stays on the row", "document.activeElement.classList.contains('mp-dt-row')")
    tab.press("Enter")
    check("Enter closes it", "el('table-detail') === null")
    tab.press("Enter")
    check("and opens it again", "el('table-detail') !== null")
    val width  = "Number(document.querySelector('.mp-split-handle').getAttribute('aria-valuenow'))"
    val before = tab.eval(width).num
    tab.eval("document.querySelector('.mp-split-handle').focus()")
    tab.press("ArrowLeft")
    check("an arrow key moves the border", s"$width < $before", width)
    checkFocus("which keeps the focus", "document.activeElement.className === 'mp-split-handle'")
    Thread.sleep(200) // the list gets its new width a moment after the border
    val spot = tab.eval(
      "(() => { const h = document.querySelector('.mp-split-handle'); h.scrollIntoView({block: 'center', behavior: 'instant'}); const r = h.getBoundingClientRect(); const p = h.closest('.mp-split').getBoundingClientRect(); return [r.x + r.width / 2, r.y + r.height / 2, p.x + p.width * 0.65] })()"
    )
    tab.drag(spot(0).num, spot(1).num, spot(2).num, spot(1).num)
    check("the mouse drags it", s"$width >= 63 && $width <= 67", width)
    check("the width is stored", "Number(localStorage.getItem('mpbuilder.split.kit.papers')) >= 63", "localStorage.getItem('mpbuilder.split.kit.papers')")
    page("data-table")
    tab.eval(s"$rows[0].click()")
    check("and used the next time", s"document.querySelector('.mp-split-handle') && $width >= 63", width)
    tab.eval("document.querySelector('.mp-split-handle').dispatchEvent(new MouseEvent('dblclick', {bubbles: true}))")
    check("a double click resets it", s"$width === 52", width)
    tab.eval("[...document.querySelectorAll('.mp-dt-th')][1].querySelector('button')?.click()")
    check("sorting is told to screen readers", "document.querySelector('[aria-sort=ascending], [aria-sort=descending]') !== null")
    val pager = "document.querySelector('#pager .mp-pager-text').textContent"
    tab.eval("[...document.querySelectorAll('#pager button')].at(-1).click()")
    check("the next page", s"$pager.includes('11') && $pager.includes('20')", pager)

    page("facts")
    click("#stat-new button")
    check("a number can lead to its details", "el('stat-result').textContent === 'new'")
    page("stepper")
    click(".mp-crumb-btn")
    check("a level of the path is a button", "el('crumb-result').textContent === 'catalog'")

    page("drop-zone")
    tab.eval("""(() => { window.zone = document.querySelector('[data-mp-dropzone=zone-main]'); window.opened = 0;
      zone.addEventListener('click', () => window.opened++); zone.focus(); return 1 })()""")
    tab.press("Enter")
    space()
    check("Enter and Space click a drop zone", "window.opened === 2", "window.opened")

  private def buttons(): Unit =
    println("Buttons")
    page("button")
    click("#btn-save")
    check("a click makes the button busy", "el('btn-save').ariaBusy === 'true'")
    check("which keeps the focus", s"$focused === 'btn-save'", focused)
    click("#btn-save")
    stays("and ignores clicks", "el('btn-clicks').textContent === '1 clicks'", "el('btn-clicks').textContent")
    check("then it is ready again", s"el('btn-save').ariaBusy === null && $focused === 'btn-save'", focused)
    tab.press("Enter")
    checkFocus("Enter clicks it once", "el('btn-clicks').textContent === '2 clicks'")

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
    check("autofill is set", "el('tf-email').autocomplete === 'email'", "el('tf-email').autocomplete")
    check("text inputs have no second outline", "getComputedStyle(el('tf-email')).outlineStyle === 'none'")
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
