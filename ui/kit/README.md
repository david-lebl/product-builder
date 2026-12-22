# @mpb/ui-kit

Domain-free SolidJS state primitives, components, theme and i18n runtime. All props are reactive: pass
`current={state.tab()}`, not the ref. Handlers may be async (they go through `run`). Markup and `mp-*` classes equal the Scala kit's.

## State

```ts
ref<T>(initial, equals = structurallyEqual): Ref<T>   // r() tracked · r.set(v) · r.update(f) · r.peek(); equal writes notify nobody
derived<T>(f): () => T                                // memo, also outside components
run(() => void | Promise)                             // start async work from a handler: tracked, failures logged
idle(): Promise<void>                                 // every run() finished
sleep(ms, signal?): Promise<void>                     // rejects on abort (debounce)

class Loaders {                                       // one per state class: readonly loaders = new Loaders()
  latest(key: () => A, load: (value: A, ctx) => …): Stop        // one load at a time, newest key wins
  latestEach(entries: () => Record<K, A>, load: (key, value, ctx) => …): Stop   // the same per record entry
  observe(key, setup: (value) => void): Stop                    // setup only starts loads; they stop with the value
  fork(load: ctx => …): Stop;  spawn(load: ctx => …): void      // in the current scope / to completion
  settled(): Promise<void>;  close(): void                      // never await settled() inside a load or run()
}
// ctx: { signal: AbortSignal; wait(promise); publish(() => writes) }
loaders.latest(() => ({ id: id(), lang: i18n.language() }), async (key, ctx) => {
  status.set({ _tag: 'Loading' })
  const res = await ctx.wait(facade.load(key.id))     // throws (silently) once superseded: use it for EVERY await
  ctx.publish(() => status.set({ _tag: 'Ready', res }))   // no-op once superseded; batches several writes
})
```

The first key loads at once. A change aborts the old load synchronously and starts the new one in a microtask, so
several writes in one handler cause one load. Files, functions, class instances compare by identity.

## i18n

```ts
new AppI18n<L>(bundles, initial, localeOf)            // apps: Languages.init(lang, ...bundles) of @mpb/ui-shared, or
                                                      // storefrontI18n / calculatorI18n / adminI18n / editorI18n(lang)
i18n.t('key', { name })   // tracked      i18n.now(…) // untracked      i18n.lookup('cs', 'key', args)
i18n.language: Ref<L> · i18n.setLanguage(l) · i18n.locale(): 'en' | 'cs' · I18nBundles.compose(...bundles) · KitLabels.of(locale)
```

Misses render `‹key›`, a missing argument `{$name}`. Format numbers, dates and money before passing them.

## Components

```tsx
<Icon name="Cart" size={18} strokeWidth={2} />  <IconLabel icon="Cart" size={16}>text</IconLabel>
<Badge tone="Brand|Emerald|Amber|Rose|Neutral">…</Badge>  <AlertBanner tone title lines={string[]} />
<Segmented options={[{ value, label: JSX }]} current onSelect fullWidth? ariaLabel? />
<TabBar items={[{ value, label, count? }]} active onSelect compact? />
<LanguageSwitch i18n options={Languages.switchOptions} onSelect />  <ThemeToggle theme i18n outlined? />  <ThemeSegmented theme i18n />
<IconButton icon ariaLabel onClick count? outlined? small? />  <Avatar name size="sm|md|lg" />  <CountPill count />
<EmptyState icon title description action? />  initials(name)
<ActionMenu handle={new ActionMenuHandle()} key label items={[{ label, onClick, tone?, dividerBefore? }]} buttonClass? />
<ConfirmDialog handle />      // ConfirmDialogHandle: open({ title, message, confirmLabel, cancelLabel, tone?, reasonLabel?, reasonPlaceholder?, reasonRequired?, reasonErrorText?, onConfirm(reason?) }), close()
<Toasts state={new ToastState(4000)} dismissLabel? />   // show(msg, ms?), dismiss(), message()  · <Toast message onDismiss dismissLabel? />
<ComboBox handle selected? search totalCount onSelect labels highlightTerms? ariaLabel? idKey? />
  // ComboBoxHandle: open, query, active refs; openAt(i), close(), search(q). Item: { key, label, group?, leading?(), meta?(), trailing?() }
  // labels: { searchPlaceholder, emptyTrigger, noResults, clearSearch, keyboardHint, resultCount(shown, total) }; foldText, highlightSegments
<DataTable tableId rows rowKey columns state={makeTableState<K>({ defaultSort?, pageSize? })} searchPlaceholder matchesSearch
  title? subtitle? filterGroups? renderDetail?={row => <Detail order={row()} />} detailTitle? onRowSelect? onOpenFullScreen?
  createConfig?={{ buttonLabel, title, renderForm: close => … }} headerExtra? emptyMessage? multiSelectThreshold? locale? />
  // column: { id, header, cell(row), sortKey?, numericSortKey?, alignRight? } · group: { id, label, options: [{ id, label, predicate }] }
<NetworkBar inFlight={activity.inFlight()} label />   // NetworkActivity: inFlight(), started(), finished(), track(() => promise)
<SkeletonBlock width="55%" height={12} class? />  <SkeletonRegion label class?>…</SkeletonRegion>
<PriceSkeleton label compact? />  <InlinePriceSkeleton label width? height? />  <QrCodeVisual payload size? />
<input {...InputFilter.Digits.props} />               // also .Decimal, .Allowed(chars); .accepts(next)
DropZoneRegistry<F>: register/unregister/lookup/dispatch · SplitRatio: current/set/adjust/reset/restore/persistWith
```

## Theme

`KitTheme.{css, documentCss, bodyCss, …, themeStorageKey}`, `Palette.brand` …, `new ThemeController(initial, onApply)`
(`mode`, `set`), `ThemeMode.fromCode`. Style objects for `style={{ ...rowSm, gap: '4px' }}`: `stackXs/Sm/Md/Lg`,
`rowXs/Sm/Md/Wrap/Between`, `labelStyle`, `mutedText`, `smallText`, `sectionTitle`, `dividerStyle`; `visuallyHidden` is a class.

## Tests (`@mpb/ui-testkit`)

`mount(() => <App />)` → `page.{html, text, all, find, get, click, clickText, fill, press, unmount}` (drivers are async and await
`idle()`; pages unmount after each test) · `renderHtml(() => …)` · iframes keep their URL in `data-test-src`.
