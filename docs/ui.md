# UI rules

The one rulebook of the interface: a new screen can be built from this page
alone. Identity says what Lookout looks like, Layout and components what a
page is made of, Content what goes on it and in which words. Each rule
comes with its reason and, where there is one, the component that
implements it. Paths are under `app/src/main/kotlin/casa/nerds/lookout/`
unless they start with `res/`.

Lookout looks like a tool: flat, dense, quiet until something needs a
person. Nothing on a screen is there to decorate it.

## Identity

### The mark

Two square brackets around a square: a machine in view. The brackets are
the frame of what is being watched, and the sign of a list in YAML and in a
shell; the square is one machine of the cluster. The brackets take the
Kubernetes blue, the square the machine violet, on the dark page color
(`#0E1012`).

- One geometry, on the 24 dp icon grid, serves every size, so the mark is
  the same shape wherever it shows: the launcher layers
  (`res/drawable/ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml`
  for themed icons), the splash screen (`ic_splash.xml`, in the colors of
  the system theme), the small icon of every notification (`ic_mark.xml`),
  the mark inside the app (`Mark`, `ui/components/Mark.kt`, in the colors
  of the app theme) and `docs/assets/logo.svg`.
- The shapes tell it apart without color: in one color the brackets stay
  strokes and the square stays filled.
- It is never drawn with a gradient, a shadow, an outline around it or a
  tilt, and nothing in the app borrows its shape as an ornament: a mark
  that is also a decoration stops naming the app.

### Color

A screen is gray until something needs a person. A color is a meaning, so
it never shows where its meaning does not hold, and a screen that is as
expected shows one hue at most: the blue of what is selected. A screen
takes colors from the theme tokens only (`MaterialTheme.colorScheme`,
`LookoutTheme.colors`; values in `ui/theme/Color.kt`), and `ContrastTest`
holds every pair, light and dark.

| Role | Token | Light | Dark | Says |
|---|---|---|---|---|
| Text | `onSurface`, `onSurfaceVariant`, `textTertiary` | `#16191C`, `#454C54`, `#59616A` | `#ECEEF0`, `#A3ABB3`, `#8A939C` | What is read first, second, last |
| Disabled | `textDisabled` | `#A1A3A5` | `#626466` | What cannot be used now: a disabled tab, as Material draws a dimmed button (the first text color at 38 % on the page) |
| Surfaces | `background`, `surfaceContainer*`, `outlineVariant` | | | The page, a container on it, the hairline |
| Accent | `primary`, `primaryContainer` | `#1F52C0` | `#8AB4FF` | What can be tapped, and what is selected |
| Needs a look | `glyphWarn`, text `healthWarn` | `#B36F00`, `#7A4D00` | `#F2B544` | A warning: "!" in a circle |
| Broken | `glyphFail`, text `healthFail` (`error`), fill `errorContainer` | `#D92D20`, `#B42318` | `#FF6B5E` | Needs a person now: "×" in a circle |
| As expected | `glyphOk` | `#2E7D32` | `#7BC67E` | A check in a green circle |
| Not known yet | `healthPending` (the accent) | `#1F52C0` | `#8AB4FF` | A blue ring |
| Used | `usage`, `usageSoft` | `#4F5760`, `#7A838C` | `#AEB6BE`, `#6B747D` | The fill of a usage bar, the lines of a chart |
| It worked | `healthOk` | `#0A6577` | `#5EC2D8` | What a write answered, just after it |

The grammar, in the order a screen is checked against it:

1. **Gray by default.** Names, values, titles, icons, cards, keys of YAML:
   the three text colors and the surfaces. What a thing is (a machine, a
   kind, a namespace, a role) is never a color: Mono says "this is data",
   the weight of a slot and the place on the row say the rest.
2. **One accent.** Blue is for what can be tapped when nothing else says
   so (a text button, a link in a sentence) and for what is selected (a
   tab, a chip, the pin, the navigation bar). A row or a card that opens
   something stays gray: its shape says it. A section title, a label or an
   icon that cannot be tapped is not blue. The ring of what is under way
   (rule 4) is the one blue that is neither: a ring, never filled, so it
   does not read as a button.
3. **Two status colors, ranked.** Amber says "needs a look", red says
   "broken, needs a person". They are far apart in hue so the eye ranks
   them, and each comes with its mark in a circle (`HealthGlyph`,
   `ui/components/HealthGlyph.kt`), so a state reads without color vision.
   The glyph colors are brighter than the text colors in light: a shape
   needs 3:1, text 4.5:1.
4. **Every state has its color and its mark.** Every state is a circle the
   size of the text beside it, growing with the font: a healthy row has a
   check in a green circle, one that needs a look "!" in amber, a broken one
   "×" in red, and a pending one a blue ring, on every list that tells health (the resources of an Argo CD
   app, the Helm releases and their history, the OSDs of Ceph), so the
   names stay in one column; a healthy pill is gray, and a pill for a
   setting (auto-sync) has no glyph. Every pill is gray and its glyph
   alone tells its state, so an amber pill beside a red one never reads
   louder: a broken pill's words take the first text color, any other
   pill's the second.
   The green of a check is not the teal of what a write answered (the notice
   above the action bar, the result in a sheet): a state, not a result.
5. **A row shows its state once, in its glyph.** Red is for what does
   not answer, amber for what answers and needs a look, whatever the
   count: a machine is red when its Node is not ready or its Talos API is
   silent, red too while a critical alert is about it, as on its page, and amber when it is overloaded, cordoned, under pressure, or
   something else about the machine itself is off (`MachineRank`,
   `kube/Fleet.kt`). Its pods make it amber only when they run because of
   it: a DaemonSet's pod or a static pod that fails or is degraded there
   ("cilium failing here"). Any other pod that fails on a sound machine is
   the pod's trouble, counted on the machine without a status. A group
   of machines takes the glyph of its worst machine. A load over
   twice the CPUs is a look, on the list and on the machine's page. The
   lines under the glyph say why in words: the line that explains it takes
   the first text color, the rest the second. A count or a usage does not
   take a status color. Among counts, what fails takes the weight of a
   label and the first text color ("2 failing"); what is degraded or
   pending stays in the second.
6. **Status text is for a sentence that stands alone**: a read or a
   write that failed, and the words that say a red row is down ("NotReady
   5 d", "failed" on a Helm release, or "Talos API not answering" on a
   machine still ready, "Keeps crashing · next try within 4 min" on the first
   failing workload of Now), once a row, in the failing color. Nothing amber
   is written in amber on a row. A failure the cluster tells at length in
   its own words (why a Helm revision failed, the conditions of a rollout
   past its deadline, an error of an Argo CD app) is no red paragraph: it
   is a notice, its title in Lookout's words, the start of what the
   cluster said under it, the whole of it as the technical details
   (`saidFailure`, `data/Notice.kt`). Only a short sentence that stands
   alone stays red. A failure in the words of a machine or a network (a
   dial error, a stack) is told in one place, the page of the thing that
   failed: a row of a list says it in one plain sentence ("Talos API not
   answering") and the machine's page has the error line of the read. No
   line of a row of Now ends with a full stop. A
   failed read is put in its kind once, in the data layer (`ReadFailure`,
   `data/ReadFailure.kt`: offline, name not resolved, refused, no answer,
   a certificate, credentials, 403, 5xx), and every screen says the
   sentence of that kind, with its next step (`ReadFailure.line()`); a
   failure of no known kind keeps its own words. The page of what failed
   (the cluster page for the way to the API server, a machine's page for
   its Talos API) shows the sentence with the failure in its own words
   folded under Details (`ReadFailed`); a page on `LoadContent`, an
   object's or a machine's page, Events and Machines tell it as a notice
   (see "Notices"). A cause is told once a page: when the cluster cannot
   be read for the way or the credentials, only that place says it, and
   the other sections keep what they had or say "Not read" in gray.
7. **A fill is the loudest thing on a screen.** A status fill is for a
   banner and for a notice; never for an item of a list, a chip or a
   pill. A notice that stands apart (a card, a strip) is filled with the
   container of its tone (`NoticeColors`): `errorContainer` for what is
   blocked, the warn container for a caution (calmer in dark, where the
   palette's reads as olive brown: 14 % of the warn glyph over the raised
   gray), the OK container for a result, the raised container gray for a
   fact; its title, reason, parts and icon take the container's own color. A
   failure is the loudest thing on its page on purpose: the person has to
   read it before the content. A notice inside a part of a page (inline)
   takes no fill, so a failure never draws a box in a card. What is wrong
   with the object of a page is such a card, with its state as the title
   (see "A page"); each of its conditions stays a row of the Conditions
   card.
8. **What is used is gray until it runs out.** A usage bar (`ProgressBar`,
   `ui/components/ProgressBar.kt`) and the line of a chart are gray. A bar
   of a room that can run out passes `warnFrom` (`USAGE_WARN`, 85 %) and
   turns amber from there, and red (`failing`) only where the page says
   with a red glyph next to it that the room is about to refuse more (a
   claim's volume from 95 %); a chart line turns amber past its level. A
   second line of a chart is the softer gray, never a second hue. A bar of
   progress (a download, a rollout) is gray too. A chart reads against a
   value axis on its left (`ValueAxis.kt`): two or three gridlines at nice
   steps of the chart's unit, hairlines of `outlineVariant`, labelled in
   `labelSmall` and `textTertiary`. A ceiling of a chart (a machine's
   capacity, a pod's request and limit) is a level across it: dashed for
   what is asked for, thin and solid for a ceiling. It is drawn, and the
   axis reaches it, only while it stands within twice the peak of the
   window; higher, it would press the line to the floor, so the axis keeps
   to the data and the legend names it "off scale" (`chartScale`,
   `ui/components/MetricChart.kt`). A volume's 100 % is always reached. The
   line over the chart tells the peak against one of them, the reference:
   "peak 1.9 cores, 24 % of capacity 8 cores · 6 h" (a machine's capacity,
   a pod's limit, else its request); without one, "max 195 m · 1 h". An
   instant told apart (`ChartMark`: when an alert started) is a finely
   dashed line up the chart, which the legend names.
   A chart places its points by their time in the window, so charts over
   one window line up. A span of time is chosen in one place, the range
   bar (`RangeBar`, `ui/components/TimeRange.kt`), the same above the
   charts of a panel: the windows of
   `MetricWindow.chips` as filter chips, as many as the width holds, then a
   chip that opens the rest and "Pick a window…" (a day, from and to). That
   chip is selected and names the window when the window is not on a chip
   of its own. A finger on a chart does one of two things, told apart by
   how it starts. Sliding sideways scrubs: every chart of the panel draws
   a thin usage-gray line at the instant under the finger, its card's
   value (beside the title) and its legend give the value there ("–"
   where the series has no point within one and a half steps), and the
   line over the chart says "at 14:12", with its day in the words of
   `clockOf` once the window spans more than one day ("at yesterday
   14:12", "at Tue 14:12"); letting go, or picking another
   window, brings the latest values back. A refresh under the finger
   keeps the scrub going. Holding still for a long press selects: a drag from there
   washes the span in the usage gray ("Zoom to 14:05–14:20") and, let go,
   shows every chart of the panel over it, with "Back to last 6 h" under
   the chips. A finger that moves up or down first is the page's scroll.
   A swipe between tabs that starts on a chart scrubs instead: tabs swipe
   from anywhere else on the page.
   A screen reader scrubs too: a chart is adjustable, its points those of
   its first line within the window, the newest by default. Adjusting it
   (the volume keys, or the reader's adjust gesture) moves every chart of
   the panel one point before or after, and the chart says the instant and
   each line's value there ("at 14:12: CPU 0.42, Memory no value"); its
   action "Back to the latest values" lets go.

Not colors of the interface:

- A cluster's color is the person's, not a meaning: one of six fills
  (`ClusterColor`, `store/ClusterColor.kt`; `LookoutTheme.colors.clusterFills`),
  picked on the cluster's page, so a cluster is told apart without reading
  its name. While the cluster is in use it fills the room of the status bar
  (white icons on it) and draws a 3 dp line inside the edge of the tabs: the
  top of the navigation bar, the inner side of the rail. Neither takes room
  from a page, and neither moves while a page scrolls; where the window has
  no status bar (the lower window of a split screen) the line still shows.
  Where the cluster is named it is a dot or a fill beside the name: the
  circle of Now's pill and of the rail, the rows that pick a cluster, the
  line "On ● name" of a change sheet, and the handle of that sheet. The
  YAML editor, which covers the tabs and the status bar, fills the status
  bar and draws the line along its foot. A cluster with no color picked
  shows none of it, as before. One fill serves both themes, so a cluster
  looks the same in either: each holds white text at 4.5:1 and stands 3:1
  from the light and the dark page, a line included (`ContrastTest`). Red
  is one of them and means nothing broken there.
- The mark keeps its blue and its violet (`machine`). Violet is not a
  color of a screen: where every row is a machine, the hue says nothing.
  It shows only as the magenta a log line or the shell asks for.
- `series` colors tell the pods of a merged log apart, or the containers
  of a pod's log, and mean nothing else: blue, olive, magenta, teal-green,
  violet, plum, in an order that keeps the first two, three and four
  furthest apart, each away from the fail, warn, OK and usage colors and
  4.5:1 on the log and on an error line's wash. A colored log's blue
  repeats the first, and they repeat past six sources: the name
  at the start of a run of lines tells its pod or container, the bar only
  keeps it in sight ("A log's lines"). A log picks them in one place
  (`podColor`, `ui/logs/LogSelector.kt`).
- A log line and the terminal show the sixteen colors a program asks for,
  from `ansi`: the fail, warn, OK and green hues, the two layer hues, and
  the grays of text (black and bright black the faint text, white the
  second, bright white the strongest), each readable on the log, on the
  tint of a line that just came and on an error line (`ContrastTest`).
  The bright half repeats the hues of the normal one. The terminal draws
  black as the hairline gray, since a shell paints it as a background. In
  a log, 256 and 24-bit colors take the nearest of the sixteen (`Ansi`,
  `ui/logs/Ansi.kt`); a background is a faint wash (`ansiWash`, 12 % over
  the log), never a fill, and an error line drops it for its own wash.
  Bold is the semibold cut, italic and underline are drawn, and dim is the
  faint text on a run with no color of its own. "Colors from the log", in
  the log's menu, turns them off for every log.
- A level word at the start of a log line (`INFO`, `[WARN]`, `level=error`,
  a klog letter) carries weight, the word alone: debug and info in the
  faint gray, as they recede, a warning amber, an error red in the semibold
  cut.
- `healthOkContainer` and `errorContainer` mark the added and the removed
  lines in the diff of a change.
- Dynamic Color is not used: it would replace hues that carry a meaning.
- The home-screen widget draws with views, not Compose: its colors are the
  `widget_*` resources of `res/values/colors.xml` and `values-night`, which
  `WidgetColorsTest` holds to the palette, and its text styles
  (`res/values/widget.xml`) repeat the sizes of the slots below in the
  system's sans-serif and monospace: the launcher that draws a widget
  cannot load the app's fonts.

To check a screen: count its hues with nothing wrong (one, the accent, or
none), then with something wrong (the accent, amber, red, each on a glyph
or a standing sentence).

### Type

Two families, each with one job (`ui/theme/Type.kt`).

- **Inter** for every word Lookout says: titles, labels, sentences,
  numbers. The titles use its display cut (the optical size axis at 28),
  the rest its text cut.
- Neither face joins signs (`NO_LIGATURES`): `->` and `|-` show as typed.
- **JetBrains Mono** for what the cluster or a machine said: names,
  images, addresses, versions, YAML, logs, shell output, requests, paths
  and file names. Mono means "this is data and it can be copied". A path
  or a file name is never set inside a sentence of Inter: it takes a line
  of its own in Mono, and the sentence about it goes under it. A text takes it with
  `fontFamily = Mono` on the slot that gives its size.

| Role | Style | Slot of `MaterialTheme.typography` |
|---|---|---|
| The welcome's one line, on no other screen | Inter 600, 40/46 | `welcome` |
| Page title: the name of a tab screen, the headline of Now, a page of the first run | Inter 600, 28/34 | `headlineMedium` |
| Title: a pushed screen, a sheet, the headline of an object | Inter 600, 22/28 | `headlineSmall`, `titleLarge` |
| Number: the value of a tile | Inter 600, 22/28, figures of one width | `number` |
| Row title | Inter 500, 16/22 | `titleMedium` |
| Section title | Inter 600, 14/20 | `titleSmall`, through `SectionTitle` |
| Body: a sentence, a value | Inter 400, 14/20 (16/22 for `bodyLarge`) | `bodyMedium` |
| Label: a button, a chip, a tab | Inter 500, 14/20 | `labelLarge` |
| Caption: the second line of a row, a hint, a time | Inter 400 or 500, 12/16 | `bodySmall`, `labelMedium`, `labelSmall` |

Five sizes: 28, 22, 16, 14, 12, and 40 on the welcome alone. A screen names a slot and never a size, a
weight or a family other than `Mono`: a one-off size is how a scale
drifts. The terminal sets its own size because the person changes it, a
tile shrinks a value that does not fit (never under what it is at its
smallest at the normal font scale), a tab of the navigation bar
shrinks its label to stay on one line, and a key of the terminal's row
shows its second meaning at three quarters of its label's slot, small
in its corner as on a keyboard. A tile's
label takes a second line where one does not hold it (a phone 360 dp wide, a
larger font), and the tiles of a row keep the height of the tallest. The
value of a tile is amber when it asks for a look and red when it counts what
failed (`failedStat`), with the glyph of that state after it. The label of a
count follows it, "1 route", "2 routes" (`countStat`). Where a page lists a
few rows under its tiles (the routes of an Ingress, the pods of a claim), no
tile counts them: the rows do, and "See all 12" past the cap. Nor does one say
"1/1" of the only thing the headline is about. The
tiles of an object's page are four a row while the words of their labels fit
(`statsARow`), two by two at a large font.

### Spacing

One scale, in dp: 2, 4, 8, 12, 16, 24. A value outside it is a mistake.

- 16: the gutter of every page and every sheet, and the padding inside a
  card. Text starts on it.
- 24: under the last row of a list.
- 16: above a section title (`SectionTitle` brings it).
- 12: above and below the text of a row, between two cards, between an
  icon or a glyph and its text.
- 8: between two rows of a list that has no hairline, two buttons, two
  chips.
- 4 and 2: between two lines of the same row or the same card.
- One exception: the room around the labels of a row of tabs, 8 to
  24 dp, its gutter included when six tabs need it to fit ("Tabs").

A row is at least 48 dp high with one line and 56 dp with two, and so is
anything that takes a tap. One line in a row its minimum height or a
button beside it makes taller sits in the middle of that height, never at
its top; a row whose lines can wrap or unfold keeps its glyph on the first
line. A button is 48 dp high in the action bar, at any font scale (a
larger label makes it wider, never taller), and 56 dp at the bottom of a
sheet.

### Corners

A rectangle is a thing or a control; a pill is a state. `Corners`
(`ui/theme/Shape.kt`) has one radius per role, and a screen names the
role and never a radius.

| Role | `Corners` | Radius |
|---|---|---|
| A container that stands apart: a card, a banner, a sheet | `card`, `tile` for a stat tile | 12 dp |
| A control (a button, a chip, a field, a segmented choice), a block inside a container (a log excerpt, a value) | `inset` | 8 dp |
| The pressed or selected state of a row of a flat list | none, full width | 0 |
| A state: a status pill, a count, the cluster pill, the Demo tag, the dot of a log's source; a placeholder line of a log on its first read | `pill` | half its height |

Buttons come from `ui/components/Buttons.kt` (`Button`,
`FilledTonalButton`, `OutlinedButton`, `TextButton`), which give Material's
buttons the corners of a control; a screen never imports Material's own.
Chips, fields, menus, cards, dialogs and sheets take their corners from
`MaterialShapes` in the theme. Switches, radio buttons and the indicator
of the navigation bar stay as Material draws them.

### Icons

- Drawn on a 24 dp grid with a 2 dp stroke, round caps and round joins, no
  fill except a dot or the mark's square: one weight, so no icon weighs
  more than its neighbour.
- Shown at 24 dp in a header, the navigation bar and an icon button, at
  20 dp inside a row, a chip or a button with words. A notice's icon is 20 dp in a card, a strip
  or inline, on the title's first line, and 16 dp on a row, a note (its chevron too), a part of a
  partial result or a gray `ReadFailed`.
- Tinted with a text color, or with blue when it can be tapped. Health is
  a `HealthGlyph`, never an icon. A notice's icon is the one exception: it
  names the cause of the problem, one icon per cause (`ic_notice_*`, Material
  Icons Rounded, filled with rounded corners: a clock for stale content, a cloud crossed out for a way
  that fails, a lock for credentials or a role refused, a no-entry sign for
  a change turned down, an exclamation in a circle for a failure, a
  triangle for a partial result and for a fact that asks for a look (an Argo
  CD warning), a tree for what another tool manages, an
  "i" for a fact, a tick for a result). The tone is the fill's, so the icon
  says the cause, which the color cannot. It is filled where the rest of
  the app is drawn with a stroke: on a fill a solid shape reads at 20 dp, a
  2 dp line does not. In a card or a strip it takes the container's color;
  inline, the glyph color of its tone; on a row it stays gray, the row's
  glyph carrying its health. A list keeps its `HealthGlyph`: a shape for
  the state of a thing, beside its name; a notice's icon tells why a read
  or a change did not go as it should. The two never meet on one row:
  a notice's exclamation in a circle (a failure, on its wash, 20 dp) is
  not the amber "!" circle of a state (12 dp, beside a name), and a
  notice's tick is a result, not the green check of a state.
- Every icon is a vector of `res/drawable`. No icon font, no icon pack: an
  icon is added when a screen needs it.

### Never

- Gradients, shadows, blur, glow. One shadow stands: the page under the
  finger ("Back shows where it goes").
- Emoji, illustrations, mascots.
- Motion that carries no information: nothing pulses, shimmers or bounces.
  One light moves, and one gradient stands with it: the sheen of a skeleton behind what is being read again
  ("What is still being checked").
  What moves is what changed (a page turning, a sheet opening, a bar
  filling). A tab's icon in the bar or the rail sinks a little under the
  finger, and the icon of the tab just opened, by a tap or a swipe, plays
  its own motion once in 560 ms and ends on its drawing: Now's trace draws
  itself, the machines rise in turn, the events' lines fill in, the
  squares of Browse rise in turn. Only the tab that changed moves (`TabIcon`,
  `TabMotion`, `navigation/`). Lines arriving in a followed log are what changed: each batch
  gets a tint of `surfaceContainerHighest` that fades in 800 ms, the batch
  together, so the log's pace reads as pulses (`Arrivals`,
  `ui/logs/Arrivals.kt`). At most its newest 40 lines, none past 200 lines a
  second (a flood would only flicker), none for a paused log, a history, a
  previous run, older lines or the recent lines a Talos log reads when its
  stream opens or opens again (its first batch), and none with the system's
  animations off.
- A card inside a card, a card around one row.
- A pill, a badge or a color for what is as expected.
- Uppercase labels, letter-spaced eyebrows, a number in front of a title.
- A font, a radius, a size or a color written in a screen.

`UiGuardTest` reads the sources for what of Identity a scan can check: a
color, a text size, a weight, a family, a gap, a radius or an icon size
written in a screen, a chevron left at Material's size, `errorContainer` outside the banners and the diff of a change, a
gradient, a shadow, a letter-spaced style, Material's own buttons and a
`Switch` outside a `SwitchRow` or a menu item. Each rule it checks quotes
this page, and a break kept on purpose is listed there with its reason.

## Layout and components

### A page

From top to bottom, each part only when the page has it:

1. **Header** (`ScreenHeader`, `ui/components/Common.kt`): Back, the title
   and one line under it. It holds markers of the page's state (the pin)
   and Copy, never an action. A state that is not as expected has its glyph
   right after the name (`TitleWithHealth`), so every tab says it, YAML and
   Events included (`PageModel.health`, `page/PageHealth.kt`): the amber "!"
   circle for what needs a look (a pod stuck terminating), the red "×"
   circle for what is broken (an object in trouble, a Node not
   ready, an Argo CD app Degraded or with an error condition) or has a
   critical alert about it, the blue ring for what is under way (a pod
   starting, a rollout, an app Progressing, a claim Pending, an object being
   deleted until finalizers hold it past 10 min, then amber). A healthy
   object has none, and a long name is cut before the glyph. A tab screen
   (Machines, Events) has a page title and no Back; Now has the cluster pill
   and Settings. A magnifier ends the header of Now, Machines and Events
   (`SearchAction`): it opens Browse ready to type. A rail takes over all
   three ("Large screens").
2. **Owner banner** (`OwnerBanner`, `ui/objects/OwnerBanner.kt`), a note
   with the managed icon, when something else owns the object: who (an Argo CD app, a Flux
   Kustomization or HelmRelease, a Helm release, a Crossplane composite of
   any kind, the Deployment of a ReplicaSet) and what becomes of a live edit. The whole banner opens the
   owner, a chevron at its end, one target of at least 48 dp that a screen
   reader names "Open" and the owner. An owner Lookout has no screen for
   (its integration is off) is named without the chevron.
3. **Links row** (`LinksRow`): chips that open the objects around this one,
   by name. It stands above the tabs, as the banner does: the way to the
   owner is wanted from the YAML and the events too, and it keeps its place
   when the tab changes. The namespace of the object comes last, on every
   page of an object in one (`withNamespace`): the objects around it tell
   more. An object outside every namespace (a machine, a volume, a
   StorageClass, a ClusterRole, a ClusterIssuer) that the credentials may not
   read keeps its place as a name to copy, without the border of a chip
   (`rememberOpens`); a machine still opens when Talos is paired. A row of the
   page's lists follows the same rule, without its chevron (`LocalOpens`).
   The Argo CD app or the Flux object that keeps the object is not among
   them: its banner is the link. The object that controls it is (a claim's
   database, a Job's CronJob), and has no Owner row then.
4. **Tabs**, when the page has more than one view (Overview, Metrics,
   Events, YAML). With no banner and no link they follow the name.
5. **State**, the first thing of the Overview: it is read once, so it takes
   no room from the other tabs.
   - The **headline**: the state of the thing in a few words ("3 of 3
     containers ready", "Ready", "13 things need you"), in the Title slot
     and the first text color. Its glyph is beside the name, not here. What
     an object under way waits for is a gray line under it.
   - The **part in trouble** (`PageModel.part`), when that state is fine but
     something the page lists is not: one line under the headline with the
     glyph of the worst ("pg-main-1: 96 % full · 2 more need a look"), the
     same glyph beside the name, and a tap that opens the Resources tab on
     what needs a look. A namespace says it of its failing pods and of the
     quotas it nearly fills. An object with a card has no such line.
   - The **card** of an object in trouble, in place of the headline
     (`PageProblem.card`, `page/PageProblem.kt`; `ObjectDetail.card` for an
     object and a machine): a notice filled red when it is broken and amber
     when it asks for a look, titled by the state, with since when it is so
     when a condition tells, and what is wrong under it in the ordinary
     size. A pod that fails says what happens to it ("Keeps crashing") and
     that it was killed for memory ("Killed for memory · limit 512Mi": the
     kernel kills without a word, so no line of its log tells), or the line of the log of what crashed that says why (its last words when they
     tell a failure, else its last error, never a stack: `ui/logs/CrashLine.kt`), or what the kubelet said of a
     container that cannot start; a workload keeps how many are ready as its
     title, unless its rollout failed or is paused, which is the title then. Past 80 characters of the cluster's words or on a second line,
     the card starts them at the cause and holds the whole under Technical details.
     What Lookout found out of it (the machine that holds the volume a pod waits
     for, and what frees it; "Memory at its limit: 511Mi of 512Mi" for a container
     that is not ready and was killed for memory before, from 95 % of its limit, by the read of Resources) is then
     what the card says, never cut, and the
     cluster's words are under the details alone. It
     never repeats its title nor the age beside it, names what is wrong and never the data the
     page shows elsewhere (a monitor that selects nothing says "Selects no
     Service" and its selector stays in its row), and offers the way to the
     resources that need a look when the page has a Resources tab. The log
     is one tap away in the action bar, so the card has no button for it. An
     Argo CD app keeps its headline: its causes are rows under it.
   - The **alerts** about the object (`AlertsAbout`): the critical ones a
     row each in the color of a critical notice
     (`ui/integrations/CriticalAlerts.kt`), the others counted on a chip
     that opens Alerts. Red is for the critical ones alone: a warning keeps
     its amber on Alerts, as most repeat what Now lists.
6. **Content**: sections, each a `SectionTitle` and flat rows or a card.
   A figure is said once: no tile words the headline again, the row of a
   moment a tile counts to holds its date alone, and a row that names what
   a chip names, under the same label, is left out (`KindPage.withoutLinked`);
   when the row said the kind too, the chip takes it as its label
   ("clusterissuer letsencrypt").
7. **Action bar** (`ActionBar`), above the navigation bar, at the foot of
   its own pane when there are two.

The order never changes, so the eye finds the same thing at the same
place on every page. The parts above the tabs scroll away with a tab's
content, and the action bar always keeps its height: in a short window (a
phone on its side) they show only what leaves the tab row and a row of
content above the action bar, and the rest of them as the content
scrolls them away (`CollapsingHeader`, `ui/components/Collapsing.kt`). The page of an object is one component,
`PageHeader` and `PageBody` (`ui/objects/ObjectPage.kt`), for a Kubernetes
object (`ui/objects/ObjectScreen.kt`) and for a resource of a Talos machine
(`ui/machines/TalosResourceScreen.kt`) alike. It draws a `PageModel`
(`page/PageModel.kt`) that each source builds from what it read: the header
and its copies, the state, the headline and the problem, the sections of the Overview
(facts, keys and values, conditions), the events and the YAML. A source
with no events (a Talos resource) has no Events tab, and one with no
metrics no Metrics tab. In a window larger than a phone that tab stands
from the first frame on the source of metrics last found for the cluster
until its integrations and catalog are read again (`offeredMetricsSource`);
a phone shows it once the source is read. What only one kind has (a rollout, tiles, pods)
goes between the state and the sections. In columns the state heads the
first one. The page of a machine,
`ui/machines/MachineScreen.kt`, follows it.

### Large screens

On a phone every page fills the screen, under the navigation bar. A larger
window lays the same pages out by its size, its height and the fold it
lies on, never by the device: the rules hold for a tablet either way up,
any foldable, a split screen and a window resized by hand, and the layout
follows while the window changes. The rules are one function,
`LargeScreen.of` (`navigation/LargeScreen.kt`); the devices named here are
examples.

**A phone stays a phone.** Under 600 dp of width or 480 dp of height (a
phone either way up, the cover of a foldable) nothing here applies.

**Bar or rail.** Under 880 dp of width the tabs are a bar under the pages.
From 880 dp, the width of a rail and two panes of 400 dp, they are a rail:
the cluster in use at its top, its circle in the cluster's color, on one line (smaller down to 11 sp, then
cut in its middle; a tap opens the clusters to pick from in a menu beside
it, which names them whole), the magnifier under it, the four tabs at mid-height, Settings at its foot. Under a
bar, Now's pill opens the same menu by the pill while a page shows beside
the list (`ClusterMenu`): a sheet in the middle of the window would cross a
fold. With a rail no page names the cluster or
holds the gear or the magnifier: Now loses its pill.

**Two panes** take two phone widths (720 dp) beside the rail. Under that,
one pane.

- **Left**: the list a page was opened from: a tab (Now, Machines, Events,
  Search), a page of Search, Alerts, Silences, the Argo CD apps, the Helm
  releases, Settings, the Talos types, resources and files.
- **Right**: what it opened, an object, a machine, an alert, a cluster's
  page, and what that page opens in turn.

A list opened on the right (Alerts from Now) moves to the left once it
opens something. A hairline (`outlineVariant`) parts the panes. Each pane
is a page with its own header, its own line while it updates (`PageFrame`;
the dock and the page at rest have theirs) and its own action bar; a page
reads the pane it is in from `LocalPane` (`navigation/PaneInfo.kt`) and
nothing else.

**The list has four widths**, its anchors:

- *folded*: out of sight, the right pane has the room;
- *compact*, 152 dp: a glyph, the name cut in its middle and one line of
  state a row; where rows are of several kinds (Search) the kind column
  leaves for that line, as its label on one line, so the name keeps about
  12 letters; the glyph comes first, as on Now, a problem's failure glyph
  read out by a screen reader, else its room; two names that would read
  alike, of any kind, drop the start they share for "…" and are cut at
  their end, so where they part shows, the match still marked and the
  whole name read out (`ui/search/ToldApart.kt`); Search's field loses its
  mark and wraps the query on up to three lines, its clear button only
  while it is typed in;
  ranks and groups as a glyph and a count; a notice as its icon and its
  headline (a sheet or a dialog opened from the list keeps it whole); the tiles, chips (the query's
  helpers over the keyboard too), filters and second lines leave. A list draws its compact rows under 280 dp;
- *full*, 400 dp, at most half the room;
- *half* the room, where that is 48 dp more than full.

The list goes by itself to *compact* beside a page that wants the width (a
log, a shell, a Talos log) and to *full* beside any other. In a book
posture (a vertical fold at an angle) the fold is the one anchor: a page
that wants the width takes the half past the hinge, the list keeps the
other, there is no handle, and nothing lies across the hinge; opened flat
again, the list narrows to *compact* as before. The divider
slides to a new anchor, it never jumps; a resize or a fold that changes
puts it in place at once. Two panes are not composed or drawn before the
system says where the window's fold is (at most 2 s, under the launch
screen), so a foldable opens split on its fold, never at 400 dp first, its
handle in place from the first frame. A handle centred on the divider, a
48 by 96 dp target, overrides it, and the divider drags along its whole
length through a 16 dp band: a drag settles on the nearest anchor, a tap
swaps compact and full or brings a folded list back, and a screen reader
reads the list, the handle ("Wider list", "Narrower list", only those the
list can still make), then the page. What the person chose holds beside
that page, and beside whatever page the list shows at rest; another page,
Back or a tab brings the list back to where it goes by itself. A tap on the
tab of a folded list brings it back and leaves the page beside it, so a
bar window never hides the cluster and Settings behind a folded list. A
row tapped in a narrowed list opens its page and keeps the list as narrow.
The width is applied where the panes are laid out: a drag moves them
without composing them again.

**Where a log goes** depends on the height:

- one pane: the whole window, as on a phone;
- two panes under 1000 dp of height under the tabs (the window less a bar
  of 80 dp; a rail takes none of the height): the right pane, the list
  compact beside it (in a book, at the fold). That is a landscape tablet, a 4:3 foldable unfolded,
  and a near-square foldable over a bar;
- two panes from 1000 dp of height under the tabs (a portrait tablet, a
  large tablet): the **dock**, under both panes, which stay. That height
  is what the panes need for an object page (560 dp) with a dock of its
  header and about a dozen lines, and the system bars.

A shell never docks: the keyboard takes the dock's place. It takes the
right pane, the list compact, in both. While the keyboard is up for a page
of the panes, the dock is its strip; a filter typed in the dock itself
keeps it open.

**The dock** holds one log. Another log replaces it. Its page has no header
of its own: one row holds what it reads and three controls: the whole window,
one line, Close; under 1000 dp of width the pods and containers and the
tools of the log's bar (the filter, the errors chip, Pause, the menu) are two rows under it, from 1000 dp the same row ("The log's bar"). That header row is the
handle: a drag on it sets the dock's height; a grip marks it, and a screen
reader gets "Taller dock" and "Shorter dock" on the grip. No blank is left
under the last line: Pause is with the dock's controls, not over the lines. Over an
open dock Now's list leaves its tiles out, so its items keep the height;
they come back with the strip or once the dock closes. The
panes above a dock leave the navigation bar to it, which keeps its last
line above the bar. It opens at 40 % of the height, less where that would
leave the panes under 560 dp, never under 200 dp (its header and three
lines) and never past what leaves the panes 480 dp; a drag stops at that
most, so a drag back moves it at once. Dragged under its least height it
folds to a strip of 48 dp that names the log, still read behind it. A row, a link or a tab
changes the panes and leaves the dock. The log is the top of the back
stack in every layout: Back gives the window back to the panes if the dock
took it, then closes the dock, then acts on the panes; the arrow of a page
closes that page and leaves the dock. A resize across the docking height, a turn or a
fold only moves where the log is drawn: its lines, its place, its filters
and Follow are kept, and so are the strip and the whole window.

**On a fold.** A vertical fold with a phone's width on each side is where
the panes part: *full* and *half* are that one anchor, and the handle
sits just past the fold, in a gutter of its width the right pane leaves
it, so it covers no tab or card of the page (`handleGutter`); beside a
folded list the page leaves it the same gutter at the window's edge. A hinge that hides a band of
the screen (a `FoldingFeature` that occludes) parts them at its two edges:
the list ends where it starts, the page starts where it ends. The fold is
measured from the start of the panes, on the right in a right-to-left
language. A flat fold lets the dock
cross it: its header row drags it across the crease, and its grip, with
"Taller dock" and "Shorter dock", stands in the right half; in a book
posture the dock keeps to the right half, under the page. A horizontal fold of a tall window
with two panes carries the top of the dock.

**No empty pane.** A pane never shows a blank or a sentence about itself,
at a cold start or on the first view of a list: until Now has a cluster's
state, the list is its skeleton (`ListSkeleton`) beside the page's
(`PageSkeleton`). Before the person opens
anything, the list names the page that shows beside it (`OfferRest`) and
marks its row:

- Now: the first item that needs a look;
- Machines: the machine that most needs a look, whatever group it is in,
  named once the pods answered or failed and, with a talosconfig, once
  the Talos API of every machine answered or failed (12 s at most after
  the nodes), as the first named would keep its place; from the Talos API
  alone (the nodes not read or refused), the one silent or in trouble
  first, once its roster and the Talos API of every machine answered or
  failed;
- Events: what the newest warning is about, else the newest event;
- Search: the first pinned object, else the last one opened, else the
  busiest namespace, its chip marked; with a query, the first found.

A list with no row to name once it has read (a quiet Now, no event, a
cluster that does not answer, only rows whose page waits for a tap) shows the page of the cluster in use, which
says why and where its access is fixed; Now then says "Cluster not read"
and leaves the why to that page. A page that reads a Secret is never
shown at rest, a Secret's, an Ingress's or a Gateway's (which reads those of
its certificates) or a Helm release's (which reads the Secret
that stores it): it would be read without a tap.

The page shown keeps its place while it is still a row of the list, and
gives way to another only 1.5 s after the list stopped naming it, so a
list that changes as a query is typed or as events come does not turn
the pane over. It reads with the lists on screen, not ahead of them as a
page the person opened does. What a list offers is the cluster's, kept
per cluster: a switch to another cluster closes the pages still open, a
docked log above all, and leaves Settings and the clusters' pages. Until
the list holds the new cluster's rows it is its skeleton (`ListSkeleton`),
never the cluster before under the new name, and the pane beside it shows
what that list offered when the cluster was last in use, else the page's
skeleton; the cluster's page comes only once the list has read and has no
row (a snapshot of an earlier run is no read). A shell open beside the list
is asked about first: the switch would cut it. So is anything else that
would close it in two panes: a row of the list beside it, a tab (from the
rail, the bar, or a tile or line of Now), Settings (`shellClosedBy`,
`ClosingShell`), and a link in any window (`shellToLeave`), while its session can still run: its shell window is
open (`asksBeforeClosing`). A node shell always asks, what becomes of its
pod, as its own Back does: Delete pod (through the confirmation of any
removal), Keep it, or Cancel.

Only a tab can stand alone on the left: any other list opens on the right
of the list it came from, and moves left once it opens something.

That page is not on the back stack and has no arrow: Back behaves as if
nothing were open, and it is no recent object. While the list still reads,
the pane shows the shape of a page (header, headline, rows), and a saved
snapshot fills both panes as it does a phone.

**The row whose page shows** is marked: the selection color
(`primaryContainer`) on the box a press lights, the row's whole line (see
"Lists are flat" below), in a full list and a compact one, its text in
`onPrimaryContainer` where it was; a 2 dp `primary` outline for a card. Beside a log or a shell the row of the page under it is
marked, else the row of what it reads, and in Events one event of that
object only: the one last pressed while that object shows (at rest
after Back, or after a link to that same object, too), else the newest;
another cluster starts afresh. An event seen again goes back to the top
of Events without taking the list with it: the rows on screen stay where
they are (`holdPlace`). A log a list opens sits over its owner ("Back goes
back"), so the owner's row is the one marked: on Now the failing
workload's card, in Search after a link the workload's row (the pod's
until the pod is read). Beside the page of a machine its card would say the
same twice: Machines is flat rows there, as for a large cluster.

**A wide page** does not stretch a phone's, in any window larger than a
phone, one pane from 600 dp included. Tabs keep their own width from
the start of the pane. The action bar gathers its buttons at the end, by
the menu, and says why some are dimmed in the room they leave at its
start. A page of flat rows (Settings, a cluster's page), an Overview
of one column (a Helm release) and a form with its buttons keep 640 dp of content from the start of
the pane; a cluster's page keeps the row of a version still read ("…"),
Talos's too while a paired talosconfig waits for the nodes to name its
control plane, so the sections under it do not move when it comes. While a page reads, a pane shows the shape of a page, not a
spinner. In a window under 800 dp of height Now's tiles take their
narrowest, four to a list as wide as a phone, with less padding and a
smaller label, which most labels hold on one line. A row of tiles never
ends on a tile alone where one more a row fits at their narrowest: seven
tiles in a list of 400 dp are two rows of four. Now's tiles stand from the
first frame: until the integrations are found again, a snapshot's readings
keep their tiles, so the list does not move down as they come; so does a
failing workload its owner line ("Argo CD app media"), which the
snapshot keeps until Argo CD's apps are read again, and a row of pods no
node keeps the scheduler's message of the same pod, or the scheduler that wrote none, until it is read whole
(their table lines carry none; a replacement pod starts with none). The line under the
headline that says a snapshot's time ("As of 14:02 · checking…") keeps
its room once the cluster answers and fades out, so the list does not move
up either. An Overview, a machine's too, has two columns from 600 dp of pane and
three from 1100 dp: what the page has above its sections (a rollout, tiles, pods)
keeps the first, the sections share the others in order, and each column
scrolls by itself; the columns start level. A log in a pane ends its
title row with its pods and containers and keeps its tools at its foot
("The log's bar"), and a log shorter than its pane starts at its top.

**Sheets** are 560 dp wide at most and open over the pane that asked
(`Sheet`, `ui/components/Sheet.kt`); in a window without room for two
sheets side by side, a pane narrower than the sheet has it in the middle
of the window. The sheets of a config being imported, drawn over the
whole app, open over the pane that asked for the import (`LocalImportSpan`),
and in the middle of the window for a config that came from another app.
A sheet never crosses a fold: with a vertical fold the panes part on, flat
or in a book, it opens in the half that holds the pane that asked, at most
as wide as that half (`foldHalf`), the import sheets too; a config from
another app opens in the right half.
No screen calls `ModalBottomSheet` itself. Every window over a page is made
in `UnderLock`, so none opens over the app lock. The first run
keeps a sheet's width, in the middle of the window. Every dialog is a
`PaneDialog` (`ui/components/Dialog.kt`; a unit test refuses Material's
`AlertDialog` anywhere else): in the middle of the window, and on a
vertical fold the panes part on, flat or in a book, in the half that holds
the pane that asked, above the keyboard, so it never crosses the hinge. A
question about a shell (its own Back, or a way out that would close it)
opens in the shell's half, and a link's switch to another cluster in the
right half.

Back pops the right pane first, then shows the page at rest; then it
behaves as on a phone (another tab returns to Now, Now leaves the app). A
row of the list replaces what the right pane shows, whatever was opened
over it. The arrow of a list on the left closes that list with what it
opened.

### Back goes back

Back, the arrow of a header and the system gesture alike, returns to the
page the person came from: the back stack, never a page Lookout picks for
them. A docked log is the top of that stack ("Large screens"). A page
that belongs to another gives the way there as a link forward instead: the
owner banner of an object. Predictable Back matters more than a shorter path.
Browse is a page and its lists in one: Back clears the search first, then
leaves the tab; beside another page it is that page's. A query put in the
field by the arrow of a found machine or namespace is one step:
Back gives the query it replaced again, before it clears the search or
leaves the page. So is a pasted kubectl line rewritten as filters. Typing and the chips are no steps, and an emptied field
forgets them.

Logs are the one exception: Back from a log lands on what it belongs to.
A log opened from a list rather than a page (Logs on an item of Now, a
link from a notification or a chat) gets that page put under it on the back stack
(`push`, `navigation/LogOwner.kt`): the Deployment, StatefulSet,
DaemonSet or Job of a pod (a Deployment through its ReplicaSet), the pod
itself when it has none or until a link's read of it answers. Every live pod log opener names its owner
(`OwnedLog`), only a list puts it under the log, so both open together, and that is decided once: what the
stack does later (a tab, the owner's arrow) never brings the owner back.
A link opens the log over its pod's page at once; the page of the pod's
workload takes that place once the pod is read (`ownerUnder`), only while
the pod's page is still right under the log. A log opened from a
page (its pod, its workload, a ReplicaSet, a machine) goes back to that
page, and is never put over a second copy of its owner; a merged log and
a Talos log open from a page only. In two panes the
owner is the page beside the list: under a docked log, it shows beside
the list at once; beside a compact list, Back gives it the right pane.

### Back shows where it goes

The system's back gesture shows what Back is about to do
(`navigation/BackPreview.kt`, values in `ui/theme/Motion.kt`, `BackMotion`;
the pages themselves in `navigation/PageTurn.kt`):

- **A page** stays under the finger: full size, it moves exactly as far as
  the finger does and uncovers the page Back goes to, which comes from a
  fifth of the width to the left under a light scrim (10 % in light, 40 %
  in dark) that clears on the way. The moving page has the screen's own
  corners (28 dp where the screen reports none) and a thin shadow, the one
  shadow of the app: without it two pages of the same background run into
  each other. The page always leaves to the right, the way a button's Back
  takes it: a swipe from the right edge moves it by 30 % of the finger's
  travel, the other way, since a page going left reads as going forward.
  Let go, the page goes on out to the right; the finger going back puts
  both where they were. Logs, a shell and Search opened over a
  tab are pages like any other.
- **One turn at a time**: a page is moved by `PageTurn.kt` alone, never by
  an animation of NavDisplay's, and each turn starts where the last one left
  the page. A swipe that starts while the pages still turn is shown once
  they are at rest, the page joining the finger in 120 ms; let go before
  that, it goes back as a button does.
- **Two panes**: Back that leaves the list where it is plays in the right
  pane alone: its page follows the finger the same way within the pane,
  over what Back shows there (the page under, or the list's page at rest),
  and the back stack changes once the pane settled (280 ms). Back that
  changes the list turns the whole window, as on a phone.
- **The dock and sheets** narrow by at most 48 dp and lower by at most 24 dp
  toward the window's foot, as Material's sheets do; let go, the dock
  lowers out of the window and the panes take its place.
- What asks before leaving keeps asking and previews nothing: a shell, a
  YAML text typed in, a sheet that is sending. A button, a key, the
  three-button bar and Android 11 to 13 go back at once, with a page's
  slide ("Never": what moves is what changed).

### The keys of a keyboard

A tablet or a phone on a desk may have a hardware keyboard, and a mouse has
nothing to pull a page with. The keys are those of a browser, one list
(`Shortcut`, `navigation/Shortcuts.kt`) that Android shows on Meta and `/`:

| Keys | What they do |
|---|---|
| Ctrl+1 to Ctrl+4 | Now, Machines, Events, Browse |
| Ctrl+K | Search, ready to type |
| Ctrl+F | Goes to the field that filters or finds in the page; a page with none opens Search |
| Ctrl+R, F5 | Reads the pages that show again, as a pull does |
| Ctrl+, | Settings |
| Escape | Back, but never out of the app |

- **What has the focus comes first**: a field keeps its own keys (Ctrl+A,
  Ctrl+C), and a shell takes them all, Escape and Ctrl+R included.
- **A page answers for itself** (`OnShortcut`): `PullToRead` answers the
  refresh, `rememberFindFocus` gives its field to Ctrl+F. In two panes the
  page opened last is the one Ctrl+F is for. A new page with a list or a
  filter gets its keys from the shared components, with nothing to add.
- A sheet, a dialog and the YAML editor are windows of their own: Escape
  closes them, and the keys of the app wait. The editor has Ctrl+F for its
  own Find.
- Nothing is only on a key: each has its place on the screen.

### Section titles

Every section title is a `SectionTitle` (`ui/components/SectionTitle.kt`):
the section title slot in the secondary text color, 16 dp above it, and
what acts on the whole section (Copy, See all) at the end of its line. A
screen does not style a title itself: five screens had five titles.
A title that is data (a namespace, a zone) passes `mono = Mono`.

### Lists are flat, containers are few

A list of rows is one surface: each row lies on the page, a hairline
(`Hairline`, `FlatRows` in `ui/components/Rows.kt`) between two of them, and
no card around a row. That holds for the sections of Settings, a cluster's
page (sign-in, Talos, versions, integrations, safety), the Argo CD apps,
the items of Now and, in a window larger than a phone, the events of
Events (a phone keeps their cards).

A row's tap target and its state layer (pressed, or selected beside its
page) are one box, as a Material list item's: the row's whole line, from
one edge of the list to the other and from the hairline above to the one
below, with square corners (`rowLine` in `ui/components/Rows.kt`). Its
content and its hairlines keep their insets: text on the gutter, hairlines
from the text to as far from the other edge. On Now a flat row that
follows another takes the gap of the list, so two lines meet at their
hairline and the text sits midway between two. A card (a tile) keeps its
own corners.

A row that opens what it names is a `ListRow` (`ui/components/Rows.kt`):
the rows of Search and the lists of Talos resources, of one machine or of
every machine (grouped under each machine's name), are the same row, with a
health glyph in front where the object says something of its health. A row
that opens nothing is read as text, not as a button that is off (`tapWhen`),
and the row whose page shows beside the list is marked for a screen reader
as for the eye (`shownBeside`).

What was typed in Search is marked in each row found, in its name and in its
namespace, every word, as the filter of a log marks its matches
(`primaryContainer` behind the text; underlined on the marked row beside its
page). When nothing holds it, the closest names are listed under a line that
says so, never as if they had matched.

A list whose rows are of several kinds (Search's results, pinned and recent
objects, the objects of a Helm release) starts every row with its kind, in
the kind column (`KindColumn` in `ui/components/Rows.kt`), whatever the
kind: built in, of an integration or of any CRD. The line under the name
then says the namespace and nothing for a cluster-scoped object, so the
kind is never said twice. In a compact list, where that line leaves, the
label takes its place under the name, its lines joined on one line in
`labelSmall`, and the name gets the column's width. The label
(`kube/KindLabel.kt`) is at most two lines of 8 letters, in `labelMedium`
and the second text color:

1. The short name Lookout types the kind as: `deploy`, `svc`, `pvc`, `hpa`.
2. Else the kind in lowercase when it fits a line: `pod`, `restore`,
   `nodepool`.
3. Else, for a kind of three words or more, their initials, as kubectl
   short names go: VerticalPodAutoscaler is `vpa`,
   CustomResourceDefinition `crd`.
4. Else its words, one a line; a word longer than a line keeps its first
   letters up to a consonant before a vowel, six at most, and a period:
   Application is `applic.`, ClusterRepository `cluster` over `repos.`.

The column is 5 times the size of its text wide, so it holds a line of 8
letters at any font scale (on a phone 360 dp wide at 1.3, the name keeps
about 20 letters), and the names of a list start in one column. Its width
follows the size of its text, not a width in sp: Android scales a large
size less than a small one. A screen reader reads the whole kind.
A list of one kind (a `kind:` search, the jobs of a CronJob) leaves the
column out: its title or its query names the kind. In Search its rows then
say the namespace at the end of the name's line, so a row is one line, and
under the name where the two do not fit or the row has a machine or a
problem to tell. No header parts the namespaces or the kinds: most hold two
or three rows. With `ns:` the namespace is said by the query alone. A type found
beside objects takes the column too, with the API it is from in it (`kube`,
`talos`), then its name with what was typed marked, its group under it, and
at its end how many it holds: the objects of a Kubernetes one, the
resources of a Talos one on every machine, once all have answered. Types stand over the
objects, each group under its header ("Types", "Objects"): a type opens a
list, an object its page. A list of one API (`is:talos`) leaves the column
out. That a type holds credentials is said where its resources are listed.

A machine or a namespace found by Search ends its row with an arrow to the
upper left, as a browser's suggestions do: it replaces the query with
`on:<machine>` or `ns:<namespace>`, the cursor after it, and the rest of the
row still opens the page. It replaces rather than adds, as `pool:` finds
machines and `on:` the pods on them: both together find nothing. No other
kind has it, since nothing is searched in them, and a compact list has no
room for it. While `ns:`, `on:` or `pool:` is typed the page lists its
values with the same arrow, and there the whole row fills the field: picking
is all the list is for, and the bar above the keyboard, which would say the
same, steps aside. A tap in a filter already written opens that list too, led
by the row that takes the filter out; Back closes it over the same query. The arrow's 48 dp target reaches over the padding of the row, which
stays as tall as the others.

The resources an owner manages (the Resources tab of an Argo CD app, of a
Helm release, of a Flux Kustomization, of a Crossplane composite and of an
object of a custom kind that owns objects, `ui/objects/ResourcesTab.kt`, from
`kube/Managed.kt`) are such rows too,
with the kind column: one row per resource, whatever told of it (an app's
resources and the result of its last sync are merged on one row), worst
first: failing, then asking for a look, under way, the rest. Under the name,
the namespace when it is not the page's, then only what is not as expected
(`OutOfSync`, `Degraded`, "To prune", "Failed last sync") and the one
message that says why, in the failing color when the row fails; a row as
expected says nothing more. Only what the owner manages is a row of All and
counted: a result the last sync pruned is gone, and the hooks its syncs run
(one row per hook, its phases joined: "PreSync, PostSync hook") are under
Hooks alone, as Argo CD keeps them out of its count; a failed hook is under
Failed last sync too. Above the rows, chips filter them (All, Need a look,
Out of sync, Failed last sync, Hooks, Orphaned), each with the count it keeps within
the kind picked and shown only when it keeps a row of that kind (of any
kind when none is picked; All and the selected chip always show), then a Kind
chip whose menu narrows to one kind (by group too: a kind two groups name
says its group); a line says how many are shown and where their states come
from, with Copy for those rows. The Overview does not list them, and
leaves their count to the tab: one row under "Resources" counts those that need a
look, when some do, and opens the tab on them; under "Last sync" a row counts those the sync
failed on (its hooks too) and opens the tab on them. Orphans (objects of the app's namespace
no app manages, `ArgoManaged.orphans`) are Lookout's own finding, read only
where Argo CD warns of them: they stay out of All and of the tab's count,
keep their own chip, their summary line names Lookout as their source, and
a line over them says what they are, and Argo CD's count when it differs
with the likely cause, picked by which way it differs. Argo CD's warning on the Overview,
"8 orphaned resources", opens them.

What Argo CD says is wrong with an app (`integrations/ArgoConditions.kt`,
`ui/integrations/ArgoProblems.kt`) is no Conditions card: its conditions have
no status, one is there while something is wrong. They come first on the
Overview, under the state line and without a title, a row each: what is wrong,
for how long, and the cause alone. Argo CD writes the steps it went through
and Helm its whole command before the cause, so `ArgoConditions.cause` cuts
them here, under "Last sync" and on Now. A tap unfolds the type and the whole
message, with Copy.

The objects of one kind (the Instances tab of a CustomResourceDefinition,
the page of a kind, `ui/objects/Instances.kt`) are such rows too, without
the kind column: worst first, a line over them that says where they are
and how many fail, the namespace under a name only when they are in several
namespaces.

The lists of an object's page are such rows too (`ui/objects/ObjectRows.kt`):
its containers, its pods, the jobs of a CronJob, the routes of an Ingress or
an HTTPRoute, the endpoints of a Service, the entries of an integration's
kind and its events. One row per item, at least 48 dp, the name in Mono, the line under it,
a hairline between two rows. A list that tells health gives every row a
glyph, the blue ring to an item that does not say yet (a Job that runs), so
the names stay in one column; a list that tells none (the containers of a
workload, the routes) has no glyph. A row reaches 8 dp into the gutter, so its
glyph and text line up with the section titles. A row
that names an object opens it on a tap (a pod, a Job, the Service of a
route), and its name line ends with a chevron pointing right. A row that
names nothing to open but has more to tell (a container) unfolds it in place,
its chevron pointing down, up once open; the long values of `ValueRows` fold
the same way. A row with neither (a taint, an address without a pod) takes no
tap and shows no chevron. A row with a control of its own (the browser button
of a published host) ends with its chevron after the control, in the column
of the other rows' chevrons.

Keys and their values have one style wherever they show: the labels and
annotations of an object or a machine, the data of a ConfigMap or a Secret,
the fields of a Talos spec. They are `ValueRows` (`ui/objects/ObjectPage.kt`):
flat rows, the key over its value, both data and selected as one block,
copy in a menu at the end of the row (value, key, `key=value`, and
`key: value` as YAML reads it back: quoted where it must be, a block for
several lines). A value of
more than 3 lines or 200 characters folds to what it says of itself (its
size and lines, how many fields it holds) until the row is tapped. A row
lays out at most 8,000 characters of a value (`KeyValue.SHOW_CHARS`) and
says so under it ("The first 8,000 of 469,116 characters"); the YAML tab
cuts a longer line the same way, ending it with " …"; a copy takes all of
it. A compressed value (gzip, zstd, bzip2, xz, zip, raw or as base64:
`Packing`) says what it is and its size in place of its text. A gzip one has
Unpack at the end of its row (once shown, for a Secret's), which unfolds the
text it holds under it, 1 MB of it at most, with a copy of its own; the copy
menu of the row takes the value as it is written. Such values are not put in an edit field: the edit sheet shows their start (or a mask
for a credential) and size, and clearing it opens an empty field whose
value replaces the old one whole; the YAML editor is not offered. A hidden
value (a Secret's) shows Show on its row, and its copy is marked sensitive.
The spec of a Talos type `TalosGate` masks shows nothing of itself, keys
included: one line says it is hidden, and Show sits on its section title.

The machines of a large cluster (more than 12, `FleetLayout`) are such rows
too, in place of the cards (`ui/orbit/CompactFleet.kt`), as are the machines
beside a page, those read from the Talos API alone included: the glyph, the name
in Mono, cut in its middle, and at the end of the row the one thing to know of the machine,
only when there is one, under the name when the two do not fit on the line. The words of a machine that is down take the
failing color, a critical alert's name and what makes it need a look the first text color, a usage that
nears its room the second. The header of a group is a row as well: the glyph
of its worst machine, its name (Mono when it is data: a pool, a zone, a
role), its count of ready machines and a chevron, down while folded and up
once open; under the name, how many need a look, in the first text color.
What a large cluster is grouped by, how the machines are drawn (by their
number, cards, rows or grid) and the label that names the pools are chosen
in one menu behind the three dots at the end of the summary line, never in
a row of chips above the list: the list is what the tab is for. The
cluster's page offers the layout and the label too, and both write the
same value. A button whose choice is made above it keeps one name (Save),
so it does not shift under the thumb. The grid draws a
machine as a square of 32 dp on `surfaceContainer` with its
glyph alone: the shape and the color of the glyph tell the state, the
square is the target, and a screen reader hears the name and the state.

A container is for what must stand apart from its page:

- On Now, the stat tiles. Every item, every group and the items of an open
  group are flat rows. The first failing workload the list shows on its own
  is an open row (`OpenFailingRow`, `ui/now/NowScreen.kt`): on the columns
  of the rows under it, what is wrong and when it is tried again, the error,
  how the last run ended, its owner and Logs. The other failing workloads,
  and those of a group, are told on a line and keep Logs on their row.
- Elsewhere, a block that is one thing with its own content (an alert's
  labels, a request about to be sent, a machine, the state of the Talos
  pairing at the top of the Talos page).

The corners of a container come from `Corners`: see Identity, "Corners".

### Switch rows

A setting turned on and off is a `SwitchRow` (`ui/components/Rows.kt`):
its title, an optional line under it, the switch at the end. The whole row
is the switch, so a tap on its title or its line turns it, and a screen
reader reads one switch named by the row's text. A row that also opens a
page (an integration with its view) opens it on a tap, behind a chevron,
and its switch keeps its own tap target. A screen never puts a `Switch`
next to a label itself: a switch that alone takes the tap misses the
person who taps its words. A setting inside a menu is a
`DropdownMenuItem` with the `Switch` at its end, and the whole item turns
it (the log's "Colors from the log" and "Wrap long lines").

### Sheets

- A sheet has the 16 dp gutter of a page, its title in the Title slot, and
  the corners of a card at its top. Its state comes from `rememberSheetState`
  (`ui/components/SheetState.kt`): it opens expanded, with no half-open stop.
- Its title is a heading for a screen reader (`SheetTitle`), and what its
  button answers in red is read out (`AnswerError`): the focus is still on
  the button. What has to be heard as it comes takes `Modifier.readOut`
  (`ui/components/ReadOut.kt`), never a live region set on what just came,
  which a screen reader is not told of.
- It says what its action does in one line, with what a person has to know
  before confirming (what changes, what it reaches, whether it can be
  undone). The rest goes under a `Details` fold, so the button is in
  reach without scrolling.
- Its action is one 56 dp full-width button at the bottom, Cancel under
  it. "Where actions go" says which sheets keep their buttons in view.
- A sheet that changes a cluster (a write, a delete, a creation, a
  silence, a drain, a Talos operation, a node or debug shell it creates)
  names it under its title: "On ● homelab", the cluster's color first
  (`OnCluster`, `ui/components/ClusterMark.kt`), and its handle takes the
  color. It names the cluster its change goes to: the one it was given
  (an object's or a machine's page gives the cluster it was read from, a
  creation the one in use when it opened), else the one in use when it
  opened. It keeps that cluster and its write while it is open, so a
  switch meanwhile changes neither what it names nor where it sends
  (`rememberSheetCluster`). The title says what is done and to what, "Scale
  web", "Delete Deployment web" (`titleOf`, `ui/objects/WriteWords.kt`), so
  no card names the object again; its namespace comes before the cluster,
  "shop on ● homelab". The device unlock that follows names the same cluster
  in its title, "On homelab", and the title of the sheet with the namespace
  under it (`requireUnlock`). The button says the unlock and its verb,
  "Unlock and scale" (`unlockTo`).
- Once a change is accepted its page says what changed, "Scaled 1 → 3", or
  what was asked when a controller has still to do it, "Restart asked"
  (`doneOf`; `ModuleWrite.done` for an integration), never "Done", nor the
  name the page has in its title.
- A change sheet tells its dry run and its send as notices
  (`operationNotice`, `ui/components/OperationNotice.kt`): a dry run that
  passed is a green note, or a gray one that asks for another count while a
  scale or a range is still where it was; a change the API server turned down (a 4xx but
  401, 403, 408 and 429) or a guard of Lookout refused is "Change
  rejected" or "Not sent" in red: the admission's own sentence (what
  follows "denied request:") and "Nothing was changed.", the server's
  words whole under Technical details, nothing to retry as is; an object
  gone since the page read it (a 404) is a gray note, "Not found" (another
  object the change needs is named in the server's words); a role that may
  not make it (a 403 that names a verb and a resource) is "Access denied"
  in gray, naming what it may not do ("These credentials may not patch
  deployments/scale in shop"), while another 403 (a policy, a quota) is a
  turn-down; a send with no answer, or a link that broke with the request
  on its way, is "Change not confirmed", red, because it may or may not
  have been applied; a change of several objects that stopped midway is
  "Partly done", red, with the one it stopped at, why, and those that took
  it, and "Check again" goes on with the others; a check with no answer is
  "Not checked", amber; a cluster whose sign-in ended is "Signed out", and the
  sheet's button signs in, over the sheet, before the check is made again; a
  request that never left (no such name, nothing at the address) says
  nothing was sent. The notice stands over the sheet's button, which stays in
  view under the part that scrolls; from font scale 1.5, where its words would
  leave that part no room, it is the last thing in it, and the sheet scrolls
  to it. In `ConfirmWrite` and `ConfirmDelete`, when reading
  the live state again is the way on, the sheet's own button says "Check
  again" and runs a new dry run, so a blip never locks Confirm until the
  sheet is reopened, and the change is sent only from a check that passed;
  a delete with no answer whose check then finds the object gone is told
  as done. After a send with no answer, a check that finds the object
  changed or the name it creates taken says it may be that send's doing,
  in amber, and sends nothing. The silence sheet has no dry run: a silence
  with no answer is not sent again from it, and its words say to look
  before sending again. A gate that stopped the change before the cluster
  (the screen lock cancelled or not set, a read-only cluster, the demo) is
  a gray note: nothing was sent, nothing is wrong. `ConfirmCreate` tells
  its gates so; the documents it creates keep their own lines.
- The sheet of a change Git holds (a count, a range, an edit, a pause, a
  suspend, a rollback, a delete) on an object Argo CD or Flux keeps as Git
  has it carries the owner banner's fact as an inline caution, worded for
  what the owner does with it: self-heal undoes it within moments, an
  automated sync at its next sync, a manual sync shows it as drift until
  someone syncs, Flux at its next reconcile or upgrade, a suspended owner
  not until it resumes; each says to make the change in Git to keep it
  (`managedCaution`). An object an operator made from one of its own (the
  autoscaler of a KEDA ScaledObject, the StatefulSet of a Prometheus) carries
  the same caution, except on a delete: its maker, named, may undo the change
  (`makerCaution`). A restart, a run, a backup or a refresh change
  nothing Git holds and carry none. The page itself never shows it as a
  warning.

### Details folds

`Details` (`ui/components/Details.kt`) is a "Details" row that unfolds
what is under it, folded until tapped, its chevron pointing down, up once
open (`FoldChevron`, the chevron of everything that unfolds in place, 20 dp in
the second text color of what it sits on: on a notice's fill, the fill's). It holds what is true but seldom
needed: the long explanation of a sheet, or under a name of its own the
changes of a build ("What's new · 12"). A row with more to tell (the
full image and ports of a container) unfolds in place instead. A page stays short and nothing is lost.

### YAML

The YAML tab of a page (`YamlTab`, `ui/objects/YamlTab.kt`) is the whole
object, to read. Its text is the one `YamlWrite` (`kube/YamlWrite.kt`)
writes for a page and for the YAML editor alike: a string of several lines
is a literal block (`key: |`), as `kubectl` writes it, any other string is
plain or in double quotes, and the editor reads every value back as it was
written. `managedFields` is left out, as `kubectl get -o yaml` leaves it
out, and a Secret's values are replaced by `<hidden>`. The credentials other
kinds hold in clear (`kube/InlineCredentials.kt`: a VMUser's password and
token, the license key of the VictoriaMetrics servers, the values of a Secret
a Crossplane Object writes, in a kind without designed code any field named as one
(`NamedCredentials.isUnknown`), and their copy in the last-applied annotation) are `<hidden>` too until Show, next to the copy,
shows the whole YAML, whose copy is then marked sensitive. The YAML editor
writes them as `<hidden>` and sends them back as they were unless one is
typed over (the last-applied annotation of any object too: the word is
never sent, and one pasted from another object is dropped), and the Edit sheet shows such a field as dots until its Show, as
it does a Secret's value. A copy of such an object leaves them out, and the
editor names them for the person to set. The login of an address in an object
of any kind is one too (`kube/LoginWords.kt`): only the login is replaced, so
the host stays to be read and changed.

- **A row per line, its number in a gutter**, in the secondary text color,
  as in the YAML editor. The numbers are those of the whole text.
- **A long line wraps, and what wraps hangs** one level under where the
  line starts, next to a hairline: the indent carries the structure of
  YAML, so nothing but a line's own start stands in its column. The text
  does not scroll sideways: a sideways drag on a tab is the next tab, and a
  line that scrolls shows a phone's width of itself. The indent never takes
  a row alone: a value too long for the rest of the row (the one-line JSON
  of `last-applied-configuration`) breaks within itself next to its line
  number. Every row, a fold's key included, is as tall as its text.
- **What the API server set on the object is quiet**: `uid`,
  `resourceVersion`, `generation`, `creationTimestamp` and `selfLink` stay
  where they are, in the secondary text color, their key too. They are
  neither folded nor moved: this tab is the one place that shows the
  object as it is, in the order `kubectl` gives it.
- **The manifest `kubectl apply` keeps folds**: the
  `last-applied-configuration` annotation repeats the object on one line.
  Over 3 lines or 200 characters, the size at which a value folds on an
  Overview, it folds under its key, a row with the chevron of such a value,
  until that row is tapped. The chevron takes taps over a 48 dp square
  that reaches over the lines around it, so the row stays one line tall. Folded, it is not searched: nearly every search
  would land in it before it reaches the object.
- **A selection runs across the lines** and copies them as they are
  written; the numbers and a folded key are not part of it. Copy takes the
  whole YAML, what is folded included.
- **A tap on a line describes its field** on an object's page: a sheet
  (`FieldSheet`, `ui/objects/FieldSheet.kt`) with what the kind's schema
  says of it, as its row unfolded on the kind's page shows it, and "Schema
  of this kind", which opens that page at the field. Nothing marks the
  lines: the text stays the text, and the sheet opens only when asked. The
  YAML editor opens the same sheet from `?` in its row of keys and from
  Describe in the text menu, without the way to the kind's page: that
  page would open under the editor, which covers the screen.

Rules this breaks, and why: a line of YAML takes a tap at the height of its
text, not 48 dp, so the lines stay as dense as the text they show; a tap
that lands on the line above or below describes that line's field, which
the sheet names.

### Loading, empty and failed

- **Entries that do not read**: one odd entry of a list from an integration
  (`KeptItems`) costs that entry alone. A line above the list counts them
  (`UnreadLine`, from what a module's read left out,
  `IntegrationModule.unread`), "1 entry could not be read"; when none reads,
  the read fails as a whole.
- **Loading**: a spinner where the content will be (`LoadContent`,
  `ui/components/Load.kt`), and nothing else when it is the whole page. A
  part of a page that reads on its own (a chart, a section, a field of a
  sheet) shows `Reading`: a small gray spinner and, after it, what it reads
  and from where ("Reading metrics from VictoriaMetrics…"), never the
  sentence alone, which looks stuck. A chart holds it in the middle of the
  room the chart will take (`ChartReading`), so the card does not grow when
  the chart comes. A log shows `Reading` over still placeholder lines in its
  shape, a time and a message of some length in `surfaceContainerHigh`
  (`LogSkeleton`, `ui/logs/LogPane.kt`); its sentence says the step it is at,
  with the source ("Connecting to web-7d9f", "Connecting to 4 pods",
  "Asking VictoriaLogs for the last 24 h", "Reading the previous run of
  api"), and is what a screen reader hears. It stays from the first frame to the first
  lines or the answer that there are none: the lines land where the
  placeholders were. Placeholders never shimmer (see Never); the spinner is
  the motion. A list read a page at a time shows `Reading` at the edge where
  the next page comes (older log lines), not the line of the page: what is
  shown is not being brought up to date.
- **Empty**: a note where the list would be (`EmptyNote`,
  `ui/components/Notice.kt`): the gray card and gray icon of a fact that
  asks nothing, its one sentence ("No events right now.") as the title.
  When an action fills the list, the note is that action: the whole note
  is the target, the action's name after the sentence, in the second
  color, with the chevron. Clear filters when filters hide every event,
  log line, Argo CD app or Helm release; Show all events when only
  warnings are shown and there are none; Show older on expired silences;
  Talos resources when a search finds no object; Open Settings on Events
  and Machines without a cluster. Never a bare sentence, a button under it, an
  illustration or a heading. A chart with nothing to draw keeps its line
  in its card, where a note would draw a box in a card, and so does the
  facet panel of Events; a find in a text keeps its "No match" in its
  field. A group of a list that is empty (a machine with none of a Talos
  type) says it in one line under its header, as a row does. The edge of a
  log read back that holds nothing older takes the same note, over its
  oldest line ("A log's lines").
- **Failed**: a page that has nothing to show (one that reads through
  `LoadContent`, an object's or a machine's page, Events, Machines, Now) tells
  its failed read as an expanded notice where its content would be, and
  the Node of a machine page that stands on Talos and a chart or the
  numbers of a metrics panel as inline ones; a log tells it as a notice
  too (in its room when it has no line, at its older edge, "Older lines
  not read", when a page of older lines could not be read, in its tail row
  when the stream could not be opened again);
  another part of a page (a section) tells it with `ReadFailed`
  (`ui/components/ReadFailed.kt`), a glyph, the sentence of the kind
  (`ReadFailure.line()`, which names the source once), the failure in its
  own words folded under Details, and Retry when asking again may help
  (the sentence centered on Retry, the glyph on its first line, Details
  under both so that unfolding it moves neither):
  the tone of the same failure's notice (`FailureKind.tone()`, from
  `FailureKind.toNotice()`, so the two never disagree): amber when the way
  or the server fails, red when the credentials are refused or not
  trusted, and gray, with the gray icon of its notice and See access, when
  a role may not read it (a fact of the credentials, not a fault). A read
  of the Talos API offers Retry only (`talosFixes`): the cluster's access
  says nothing of a Talos role. A row
  of a list keeps its one plain sentence (rule 6), red only when a person
  must act. The answer of a write, a field
  that does not validate and a refusal of a gate are not failed reads and
  keep their own lines. See "Notices" for the tones, the words and the
  fixes.
- **Stale**: when a refresh fails over content already shown, the content
  stays and a compact notice above it says since when it is old, why, and
  what helps (see "Notices"). An object's or a machine's page keeps the
  object as last read (its actions too, see "Where actions go"); Events
  date their rows from when the watch stopped following the cluster;
  Machines from the last list of nodes or pods; Now from its snapshot or
  its last read, under its dimmed headline (`NowNotices`,
  `ui/now/NowNotices.kt`). A page opened again shows what the app holds
  of it first, dated by the read that gave it, while it reads: an
  object's or a machine's page as last read (never a Secret's), a list or
  a section as its last read. When that read fails, the page keeps it
  under the same strip, never a failure in its place. A live log that
  cannot be opened again shows the newest 500 lines it had when it was
  left (the last six logs are held), under the strip; Search keeps its
  index searchable under it, dated by the older list it holds. After a
  cold start Machines and Search open on the nodes, pods and index kept
  on disk. Only a page that holds nothing
  tells the failure in the room of its content.
- **Updating**: while content already shown is being brought up to date,
  a line runs along the top of the page (`LoadLine`). See "Updating".

### Notices

What went wrong, what is old, what is missing and what a change answered
are told by one component, `NoticeView` (`ui/components/Notice.kt`), from one
typed model, `Notice` (`data/Notice.kt`). The anatomy is the same
everywhere; only the footprint changes.

**The model.** A notice holds separate answers to separate questions, so
none of them is read from another:

- **Cause**, why it is shown: disconnected (the way to a server), denied
  (credentials, a certificate, a role), rejected (a change the server turned
  down), failed (a 5xx, a failure of no known kind), managed, info, success.
  It picks the icon and the default title.
- **Tone**, the only input to its color: neutral (gray, a fact), positive
  (green, what a write answered), caution (amber), critical (red).
- **Recovery**, which picks its fixes: Lookout reads again by itself (Retry
  makes it sooner), asking again may pass, a person has to change something
  (the fix opens where it is changed), or nothing to do. Amber does not mean
  Retry and red does not mean no Retry.
- **Freshness** of the content beside it: live, stale since a time, or
  missing.
- **Scope**, where the cause lives: a page (or every page of a cluster), a
  section, a row, or a change in a sheet.

A failed read becomes a notice in one place, `FailureKind.toNotice()` and
`ReadFailure.toNotice()`: the way or the server failing (offline, a name
that does not resolve, refused, no answer, a 5xx, a failure of no known
kind) is **amber** and passes by itself, with Retry, and Cluster settings
too when nothing answers at the address or the name does not resolve (the
address may be wrong), and VPN settings beside Retry when Lookout goes
through no VPN and the server may need one (a private address, a name that
does not resolve; `ReadFailure.vpnOff`), which its sentence says;
credentials, a client or server certificate, a sign-in or a handshake
refused are **red** until a person mends them, with Cluster settings, Sign
in or Talos settings and no Retry, but for what no setting of Lookout
mends: the clock of the device has Date settings and Retry, a server
certificate that expired and a failed handshake have Retry alone; a role
that may not read something is **gray**, a fact of the credentials rather
than a fault, with See access. What it may not do is told in one form, for a
read as for a change, with the thing in it: "These credentials may not list
events." (`RoleRefusal`). A page that timed out is amber. The title is short and natural ("Connection timed out", "Access
denied", "Credentials refused"), the body is the kind's sentence with its
next step, and what the server or the client said is kept whole as the
technical details. A failure of no known kind keeps its own words as the
body.

**The anatomy**, in this order, each slot only when there is something to
put in it: the icon; the title, with the age beside it for stale content;
the reason, cut to four lines when it is a failure the technical details
hold whole (`Notice.excerpt`; open, they take its place, and there are none
when the lines show all of it), from its cause on where the steps a
controller writes before it are known (`page/Causes.kt`, for the kubelet's
sandbox and volumes, cert-manager, Crossplane and Helm, with "{…}" for a long value the API server refused;
also the rows of Now and of the Resources tab); the parts of a partial
result, each with its own icon and words; "Technical details", folded, in
Mono, selectable, with Copy, and on the same row, at its end, up to two
fixes, text buttons in the one accent, so a failed read's Cluster settings
is in sight beside Retry without opening what reads as raw error text; a
third fix and more show under the details once they are open (a notice
without details shows every fix on that row). When the toggle and the
fixes do not fit on one line (a large font, a phone under 411 dp, a narrow
host), the fixes wrap together under the toggle, never squeezed beside it
(`fixPlaces`, a `FlowRow`). The icon and the title share the first line, the age of stale
content at its end, the reason under them: `titleSmall` and `bodySmall`,
12 dp inside the card. In a card or a strip the words and the icon take
the container's color; inline, the neutral text colors and the tone's
glyph color.

**The footprint** follows from the scope and the freshness, never from the
caller (`Notice.presentation`), so no screen puts a full card in a chart:

- **Expanded**, a page with nothing to show, a change in a sheet, and the
  state of an object in trouble (see "A page"), whose title is a size up:
  a
  card filled with the container of its tone (`NoticeColors.container`, see
  Color, rule 7), with no edge; on a large screen it keeps the readable
  width of a page.
- **Compact**, a page that keeps its last content: the same card, on the
  16 dp gutter under the header, folded to its first two lines: the headline (for stale
  content, when it was read: "Data from 14:02", `clockOf`, on up to two
  lines) and one line with the age ("12 min ago", `ageOf`, left out under
  a minute) and the reason, a chevron, and the first fix at its end, or under
  the words from a font scale of 1.5. A tap on the strip unfolds it into
  the card: the whole reason, the details and the fixes, in a part that scrolls past 40 % of the
  window's height so the content keeps room; the details are outside the
  tapped line, so they stay selectable. Stale content is told from the
  first failed refresh and keeps what it shows. The strip slides in and
  out, so the rows under it do not jump when a read fails or passes again.
- **Inline**, a part of a page (a chart, a section, a tab): the same
  anatomy on the host's content edge, with no container of its own, so a failure
  never draws a box in a card. A row keeps its one line, with a gray icon:
  the row's `HealthGlyph` carries its health (rule 5).
- **Note**, a fact or a result the person expects that asks nothing (tone
  neutral or positive, no recovery, no fix but opening what it names, or
  the access of the credentials): one
  sentence of `bodySmall` on the container gray, the title in the first text
  color and the explanation after it in the second, a 16 dp icon, gray for a
  fact and green for a result, that wraps and is never cut. When it opens
  what it names, the whole note is the target, 48 dp, with a chevron; an
  empty list's note does the same with the action that fills it (see
  "Loading, empty and failed"). The icon sits on the first line of the
  words, and the words in the middle of the note's height (`NoteCard`,
  which the owner banner and `EmptyNote` share).

`clockOf` names the day once it is not today ("yesterday 14:02", "Tue
14:02" within the week, "3 Dec 14:02" within the year, "3 Dec 2025"
before it), so an old snapshot is never read as this week's.

A moment in a row of facts is written one way, `ObjectFacts.moment`: how long
ago or in how long, then `clockOf` ("3 h ago · 14:02", "in 2 d · 10 Dec
17:30"). It is on the phone's clock, as logs and events are, never the
cluster's UTC timestamp, which the YAML keeps.

**One cause, one notice.** Notices with the same source and cause are one
problem: `place()` puts it once at the longest path they share (a tab, a
panel, the page) and the parts it covers show only a quiet placeholder. A
metrics panel gathers what its charts say: charts that fail alike (one
store, one failure: a proxy that refuses with a 403, a handshake that
fails) get one notice from the panel, dated by the oldest chart when they
were drawn before, with its own fixes (Retry, and See access or Cluster
settings as the cause asks); a chart with nothing to draw leaves, one
drawn before keeps its lines; a store that does not answer at all (a
timeout, no pod behind its service) is told once by the panel and its
charts with nothing to draw leave. The Talos events of the followed
machines that do not answer are one partial notice on Events: one part per
failure naming the machines it holds (an expired talosconfig is one part
for every machine it stops), each with its own icon and tone, so a role a
machine refuses is gray and not told as a machine that does not answer.

**Fixes are contextual**: a screen hands `NoticeView` the fixes it can do
(`clusterFixes`: Retry, and the cluster or Talos page when the screen can
open them), and a fix the screen cannot do is not shown.

A screen reader reads out the title and the reason of an expanded, compact
or inline notice as it comes and when they change, at once when the tone is
critical and when idle otherwise. The age of stale content is not read out:
the headline says the clock time.

On a page that reads the Talos API, the fix for refused credentials opens
the Talos page, where the talosconfig is mended, and "See access" is not
offered: the cluster's access is Kubernetes roles.

Now tells its own states with the same model: why the cluster was not
read (the strip over what it shows, or the whole notice under "Cluster not
read" when it showed nothing). When the cluster page shows beside the list
it tells the failure: the whole notice is left to it, the strip stays,
since the time of what Now shows is Now's own fact; a cluster nobody is
signed in to keeps the strip to date what Now shows, without reason or
fix, and its sign-in card says the rest. Now also tells credentials that
may not read everything (a gray
note with See access) and a Talos API that still answers (a note that
opens Machines). The snapshot's time while the first read runs ("As of
14:02 · checking…") is no notice: nothing went wrong.

The home-screen widget draws with views and cannot hold a `NoticeView`; it
takes what it can of the notice of the last background read
(`ClusterReport.notice`): its title after the age ("As of Mon 14:02 ·
Connection timed out"), the stale icon beside the age in the tone of Now's
strip, amber or red (`widget_stale_*`, in the widget's own colors), the
title after a cluster's name when it reports on several, and the title with
where to go under "Cluster not read" when it was never read. A cluster still
being read in the background while the widget is drawn for the others is
told in Now's words for a read under way instead, without the stale icon:
"As of Mon 14:02 · refreshing…" (or "prod 3, refreshing…" on the line of
several), "Checking…" when it was never read.

Field validation keeps Material's own supporting text and is not a notice.

### What is still being checked

Now opens on what it showed last, and comes back on it after a while in the
background. Until a source answers again, what it told may be over, so its
items and its tile say so without hiding anything
(`ui/now/NowChecking.kt`, `ui/components/Checked.kt`):

- **The data stays, on a skeleton.** Each line of text keeps its words, a
  figure too, on a bar of `surfaceContainerHighest`, 4 dp wider than the
  text at each side. One sheen runs over the bars of the whole page. The
  list never changes its shape: no card, nothing moves.
- **The glyph stays**, as the words do: it is what was read. Red and amber
  words take the second text color, a tile that warned has the fill of the
  others. A screen reader hears "Checking" after the state of the glyph.
- **Each on its own.** An item or a tile takes its colors back when its own
  source answers, and an item that is over leaves the list. A source that
  fails has answered: its notice says why, as before.
- **The headline** stays in the second text color with "As of 14:02 ·
  checking…" under it until every source answered. That line then fades out
  and keeps its room.
- **When.** At a cold start on a snapshot, and for a source whose last read
  is over two minutes and its own poll old. It is there from the first frame,
  so what is old never shows as current. While the cluster cannot be
  read, the strip of Now says it instead.
- With the animations of the device off, the bars stand still.

### Updating

A page that shows what it read and reads it again says so with one line: an
indeterminate bar 2 dp high along the top edge of the page, under the status
bar, over the top of the header, in the gray of every bar of progress
(`usage`) on no track. It shows on every page the same way because no page
draws it: every entry of the back stack and every tab is a `PageFrame`
(`ui/components/PageFrame.kt`), and the line follows the page's reads in the
data layer (`PageReads`, `data/PageReads.kt`), not a flag of the screen.

- **When.** While a read the page collects is on its way and someone waits
  for it: a person asked (a pull, Refresh), a change was sent from here or
  touched what the page shows and the read that shows it is not in yet (a
  Restart, a Scale, a cordon, a Talos service restart), or what the page shows
  is older than its poll and is being read again (a page opened again on an
  old value). A person's choice of what the page shows counts as asking:
  the window of a chart (a chip, the menu, a zoom, through `Resource.ask`,
  which reads only what is not current), a log's history, window,
  container, previous run or return to the live log (its loads run under
  `Waiting`). A routine poll, a first read (the spinner says it) and a
  retry after a failure (the failure says it) show nothing.
- **No flicker.** A person's or a change's wait shows at once; an overdue
  read shows only after 500 ms, so a read that answers sooner shows nothing.
  Once shown, the line stays 500 ms at least, and reads in a row make one
  line.
- **Pull to refresh** lets go at once (`PullToRead`): its spinner says the
  gesture took, the line says the rest, so a pull and a write look alike.
  Every read the page shows is made again (`PageReads.pulled`), those of the tab
  on screen included. Left to their poll, unless their last read failed: what
  hardly changes (the kinds served, a schema, a window of the past) and what
  asks every kubelet (the fill of the volumes, which only the page of a claim
  asks on a pull). A screen names what to read again only for what it does not
  collect as a read. Now names all of it, without the health each Talos machine
  reports.
  Only a finger pulls (`PullToRead`): a scroll the system asks for, by a
  scrolling screenshot or a screen reader, never moves it.
- **Errors and offline**: the line ends when the read fails; the failure
  is told as before (its notice). It is no error color:
  it says something is on its way, not how it went.
- **Two panes**: each pane is a page with its own line; a change on the right
  that touches what the list on the left shows runs the line on both.
- **Sheets** have none: a sheet's button tells its own work, and the line of
  the page under it keeps running.
- **A screen reader** hears "Updating" when a person or a change waits,
  once, as a polite live region; an overdue read is not announced. The
  widget has no line.
- **Why a line at the top.** It takes no room, so nothing on the page moves
  when it comes and goes; every page has a top edge, while not every page
  has an "As of" line to turn into "Updating"; and it moves only while
  something is on its way, which is the information it carries. A pulse on
  the values that changed would be motion for its own sake (see Never), and
  would say nothing before the answer.

### A live log

A live log opens on the newest lines of each source, drawn at once at the
newest end, then follows (`LogOpening`, `ui/logs/LogOpening.kt`): a pod's
last 500 lines, fewer each when several pods or containers share the 2,000 a
log keeps, read apart before its streams open; a Talos service's last 500
lines, or the kernel's whole buffer, read in one call that ends, beside a
stream of the new lines asked for at the same time (`LiveTail`). The
read is drawn in one batch the moment it ends, with what the stream sent
meanwhile, each line once (`Seam`): the stream of a service starts with its
last 100 lines, which the read holds too, so a line written between the two
calls is neither lost nor shown twice. The skeleton stays until then, 10 s
at most: the log never scrolls while its recent lines come in. Lines that come in a
burst after are drawn in batches of 150 ms.

A followed log (a pod, the pods of a workload, a Talos service) ends with one
quiet row after its newest line (`TailRow`, `ui/logs/TailRow.kt`), in
`labelSmall` and `textTertiary`, that says what its streams do now:

- **Live**: "Live · last line 3 s ago", the age counting from the last line
  a stream sent. A log opened on lines read before its streams, which have
  sent none since, says "Live · waiting for new lines".
- **Paused**: "Paused"; a tap follows again. Follow in the bar counts the
  lines that wait ("The log's bar"). Only a person pauses a log: Pause, a
  scroll away from the newest line, or a jump to the oldest one ("A log's
  lines"). A stream that breaks, a reconnect or new lines never do. Paused,
  the streams stay open and their lines wait, shown when the log is followed
  again. A log paused by a scroll or a jump follows again once a scroll comes
  back to rest on the newest line (on a log the filters leave too short to
  scroll, any drag); one paused with Pause waits for Follow.
- **Down**: "Stream ended at 05:51:12 · reconnecting…" while the page's line
  runs (an overdue read), then "Reconnected · 2 lines while away" for 5 s.
  The streams close while the screen is in the background and open again
  when it is back, from the last line shown, so no line is shown
  twice. A pod's log is read again from the time of its last line shown, at
  most as many lines of a stream as its first read takes, and
  the lines already shown are left out by their time. Where the last line
  shown does not come again (more were written meanwhile, or the node
  rotated the file), a "⋯ app · lines skipped" marker stands in their place
  and the row gives no count. A read back fills that place first, and the
  marker goes once nothing is missing. A Talos log, the
  kernel's or a service's, cannot be read from a time: each opening reads
  the whole kernel buffer, or a service's last 500 lines, again, and shows
  what follows the last place where the last 3 lines shown appear, in order: a
  service's lines by their text and the time written in them, to the
  fraction of a second it carries, stamped once when the line is written;
  the kernel's by their text and a time within 1 s of their own. A read
  that does not hold them shows whole, after a "↺ replayed after reconnect"
  marker, as its first lines may repeat some above. One that breaks is
  opened again after 1, 2, 4, 8, 16 s, and at once when a person taps
  Follow or Retry. When the device's network changes
  (lost, back, Wi-Fi to mobile), every stream opens again: one left on the
  old network can hang without ever failing. The API server's stream
  connections are pinged every 15 s, so one the network left without a word
  fails and opens again; Talos's every 6 min, as apid closes a connection
  pinged more often than every 5 min; over HTTP/1.1 (an API server
  behind a proxy without HTTP/2), which has no ping, a log quiet for 2 min
  is opened again, quietly, as is one a proxy closes after 10 s or more of
  quiet (its idle timeout).
- **Failed**: after those attempts, an inline notice in this row with
  Retry and the fix its cause asks for (Cluster settings, Talos settings
  for a Talos log), where the missing lines would be, never over the lines. It leaves
  as soon as a stream is open again.
- **Waiting**: a container that has not started has no log, and the API
  server refuses it. It is no broken stream: the row says what it waits
  for, "Waiting for own-data" (the init container before it) or "Waiting to
  start" (its machine, its volumes, its image), for as long as it takes, and
  the log opens from its first line once the pods show it started. What
  keeps it from starting is named, with a glyph: "Cannot start:
  ImagePullBackOff", "Waiting for own-data: CrashLoopBackOff".
- **Over**: "Container exited (code 1) at 05:51:12", "Pod deleted", or
  "Stream ended" for a Talos log whose stream closed by itself (an empty one
  ends its skeleton there and shows this row alone). A container that
  exited with code 0 (a Job's run) has no glyph: it ended as expected. The log of a pod made again
  under its name (a StatefulSet's) goes on with the new one, after a
  "+ db-0 joined" marker, once its container runs.
- **Several pods**: "14 of 15 pods live · zgmgd ended"; past two sources
  down, they are counted ("0 of 6 containers live · 6 ended"). A pod whose
  stream failed or ended in error has a glyph in place of its color on
  its row of the list of pods, and the pods chip carries the glyph of the
  worst.
- **Several containers**: with All containers, each container of each pod
  is a stream of its own, reconnected and resumed apart, and the row counts
  them: "5 of 6 containers live · jclkh/app reconnecting", or "1 of 2
  containers live · jclkh/app waiting for own-data". An init container that
  ended well is not counted. A pod takes the
  glyph when one of its streams failed or all of them ended; in a pod's
  log, a container's chip does.
- **No line yet**: a live log that is open and holds no line at all shows
  only this row, "Live · no lines yet", in place of its skeleton. The row
  never says so over lines.
- **Filtered out**: when the filter or "errors only" hides every line, "No
  lines match these filters." stands over this row, so a live log does not
  read as quiet.

The row tells the state now; the events that led there sit among the lines
of a workload's log as markers, in the pod's color (a container's in a
pod's log of all containers), at their time, as stern
writes them: "+ 7x9k2 joined" when a pod starts streaming (a new pod, a
rollout, a scale up), "− gfmz7 left · exited (code 1)" when one stops
(deleted, exited, its stream ended), "↻ 7x9k2 restarted · attempt 6" when
its container restarts. With All containers, a container's stop and
restart name it ("↻ jclkh/app restarted · attempt 6"); a pod joins and
leaves once, whatever its containers. The pods are read again every 5 s while the log is
live; a pod that joins streams from its start, as does one not started yet
when the log opened. A marker is not a line a pod
wrote: copy and share leave it out, a text filter hides it, and a screen
reader hears it as a sentence ("Pod web-7x9k2 joined the log at 06:01:02").
The marker of a restart ends with "Previous run" in the accent and opens
that container's previous run on a tap (its pod alone in a workload's
log): one tap from the crash to the run that crashed. Only the newest restart of each container has it: the kubelet
keeps one run before, the one that ended there. Its row is 48 dp high, a
tap target, as other markers are not.
The marker of skipped lines ("⋯ app · lines skipped") ends with "Show lines"
in the accent, at the same height: a tap reads what is missing there, up to
the 5,000 lines a log holds, in its place. A followed log pauses for it as a
scroll pauses it. The marker says "Reading…" meanwhile, goes once nothing is
missing, and else says why some still are: "no longer on the node", "limit
reached", or the failure with Retry. Only the last hole of each container's
current run has it, as the kubelet gives the newest lines of that run. Past
what the node has, with a log store on, the marker ends with "Show from
VictoriaLogs": the lines come in under "↓ app · 240 lines from VictoriaLogs",
which stays, as it tells where they come from. A store with none of them is
told too.

A history and a previous run have no row: nothing streams. The row is what
k9s and Grafana do not have: k9s writes "stream closed" as a log line and
retries quietly, Grafana's live tail shows no stream state at all; a device
goes to the background and changes networks, so its log says which of
paused, flowing and down it is.

### A log's lines

A line of a log is read in a column of Mono that keeps as much of the row
as it can for the message (`LogRow`, `ui/logs/LogLines.kt`; how each line
is drawn, with the lines around it, is worked out off the main thread,
`LineLooks`, `ui/logs/LineLook.kt`).

- **The time is a column.** On a phone it is the second alone, `:03`, and a
  rule above the first line of each minute says `08:14`. The rule over the
  first line of each day, and over the first line of the log when it is not
  today, names the day before the minute, in the words of the app's other
  times (`yesterday 23:58`, `today 00:00`, `Tue 08:14`, `3 Dec 08:14`): a
  log that spans days spends no row more on them, and its other rules stay
  `08:15`. While older lines
  are above the top one, the rule of the top line's minute stays pinned
  over the lines, with its day when that is not today (`yesterday 23:59`),
  so the minute and who wrote the top line are always on
  screen. It names the source (`08:14 jclkh/app`) only while the top line
  does not show its own name, inside a run scrolled past its first line.
  The first line of a run names itself (a minute rule on a phone, a day
  rule with the full time, starts one), and so does each line of sources
  interleaved, each its own run: the pinned rule says `08:14` alone. One
  source has no name there either. Where a row holds 72 characters
  (`FULL_TIME_FROM`: about 560 dp at font 1.0, a tablet's pane, a wide
  dock, a phone on its side) every line shows its full time, `08:14:44`,
  and there is no minute rule: a rule names the day over the first line of
  each day ("yesterday", "Tue", "3 Dec", in the words of the app's other
  times), and over the first line of the log when it is not today, so a
  log that spans days keeps an 8-character column. While older lines are
  above the top one, the pinned rule names the top line's day when that
  day is not today, with its source as above. A line's day is that of its
  instant on the device's clock; a line without one (a Talos service's
  clock) has no day rule. Markers take the same column.
- **A sparse log shows the full time too.** Where its lines come fewer
  than 2 to each minute that has any (a kernel log, a quiet service), a
  rule would sit over nearly every line and spend two rows on each: every
  line shows its full time, `08:14:44`, under day rules only, as on a wide
  row. The
  log switches whole, so the messages stay lined up, and back to seconds
  and rules from 3 lines a minute, so a log between the two keeps its way
  as lines come and as it scrolls (`SparseTime`, `ui/logs/SparseTime.kt`).
  The lines read are a screen of them, 30: the newest at the newest line,
  else from the top line in view, once the list rests; a switch keeps that
  top line where it was. Each log and each set of filters is decided anew,
  from its newest lines. A Kubernetes log and a Talos one alike.
- **Wrapped rows line up under the message**, the time column a clean edge
  down the log.
- **The source is a bar and a name.** With several sources, a 4 dp bar in
  the source's color runs down the 16 dp gutter of every line, broken
  before a new run (lines of one source in a row, within one minute on a
  phone, one day where lines show their full time). The run's first line names it after the time while that leaves
  the message 24 characters or half the row, whichever is smaller, else on
  a row of its own over it, lined up with the messages. A sidecar (one
  Kubernetes marks so, or a mesh's proxy: `istio-proxy`, `linkerd-proxy`)
  has a dashed bar and its text in the second gray, so a pod's two
  containers stay apart after their names scroll off. One source has no
  bar and no name.
- **Spacing in three steps**: no gap between the wrapped rows of a line, 4
  dp between two lines, 8 dp before a new run. A line of one row is 20 dp.
- **An error is marked at the edge, not filled**: the fail glyph sits on
  the bar of an error line, a faint wash covers that line alone
  (`logErrorWash`, a little stronger in dark, where the light one
  vanishes), the bar turns red from it down the lines its source wrote
  within 20 ms of it (a stack, a traceback), and the line that names what
  was thrown (`AttributeError: …`, `Caused by: …`) is red. One failure has
  one mark: an error line inside its source's block (a `Traceback` under
  its `ERROR`) keeps the red lane only, though the errors chip counts it;
  each error line carries the block on. A klog `E` or `F` header is an
  error line. Wrapped rows keep the message's own indent, so a frame's
  wrapped row stays under the frame.
- **What repeats the time is left out.** A leading timestamp with its zone
  (envoy's `[…Z]`, RFC 3339) within 2 s of the line's time is not drawn,
  and a klog header (`I1210 08:14:02.118123       1 `) gives way to its
  level letter. Copy, Share, Save and the filter keep the line as written,
  and a line the filter matches only there shows it.
- **Long tokens break after punctuation**: a row may break after `,` `/`
  `|` `&` `;` and after a dot between two letters, so `cluster.local` or
  `"18.40"` is not cut in its middle.
  The places are zero-width spaces in what is drawn only; a selection's
  copy drops them (`CopiesWithoutBreaks`). A selection copies what shows
  (`:03` and the message, without a timestamp left out); Copy, Share and
  Save to… in the menu take the lines whole, with their full time.
- **A long line folds** to three rows, a chevron at the end of its last
  row in the end gutter, pointing down. A tap anywhere on the line opens
  it, and folds it again; a long press still selects, and a restart marker
  keeps its own tap. What was opened stays open as lines come and as it
  scrolls away, and a line opened or folded away from the newest one keeps
  its top in place. An error line and its block never fold.
- **The filter marks its matches** in the lines, every one, as the find of
  a YAML marks its occurrences (`primaryContainer` behind the text), never
  in a timestamp left out, and one mark across a break place. A line whose
  match runs past its third row shows unfolded, so the match is in view.
  Once the filter is cleared, the lines it unfolded fold again; those the
  reader unfolded stay open.
- **A screen reader hears a line whole**: its full time, its pod and
  container, its level and what it shows.
- **The top is where the source starts.** "Oldest line", last in the Log
  options menu, goes to the top of the lines from anywhere. A followed log
  pauses as a scroll pauses it; one paused with Pause stays so. The lines
  before the oldest one shown are read (`readBack`, `ui/logs/ReadBack.kt`):
  of a pod's log or a previous run, the newest lines the kubelet gives of each
  stream, as many as asked, less the ones already shown or waiting; of a
  Talos service, its newest lines likewise; of the kernel, its whole buffer
  again; of a history, the store's pages before it. "Reading older lines…"
  shows at the top edge meanwhile, the list stays at the top as they come,
  and lands on the first line; a screen reader hears both (a polite live
  region). A note over it then says that nothing is older (`EmptyNote`, the
  gray card of a fact that asks nothing, as #175 made the empty answers): "No older lines from the node." (the kubelet gives
  the run's current file: from its start, or from where the node rotated
  it), "No older lines from the machine.", "No older messages in the
  kernel's buffer.", "No older lines in the last 1 h." (or "in 14:02–14:17")
  for a history. A
  scroll near the oldest line of a paused log, or of a previous run, reads
  1,000 more the same way. A source that does not answer is left out of a
  read back; when none gave a line, the row says "Older lines not read"
  with Retry. Lines that waited past the 2,000 kept while paused, and blank
  lines a Talos service wrote, are asked for besides, so the lines shown are
  found and no start is claimed early; past 5,000 dropped, or
  when a read of 20,000 does not reach them, the lines shown are out of
  reach and the row says the limit. A source that keeps writing
  faster than it is read ends the read back where it is.
- **A log read back holds 5,000 lines**, as a history does. The read stops
  there, keeps the newest 5,000 without a gap, and says "Limit reached:
  5,000 lines read." Several streams share it: each is asked for its share
  of what is left, and one that starts early gives the rest of its share to
  the others. Older lines are read only while the log is paused: following
  it again keeps its newest 2,000 (`LogOpening.MAX_LINES`), as before the
  read.

Rules this breaks, and why: a log line is a row of 20 dp, not the 24 dp it
was and under the 48 dp of a tap target, as its rows are read far more
than tapped and the 4 dp between lines against none between wrapped rows
is what tells a new line from a wrapped one; under an error block the bar
is red, not its source's color ("`series` colors ... mean nothing else"),
the name of the run and the pinned rule still naming the source; and the
text drawn holds break places the line does not, which a selection strips.

### Long lines of a log

A log's lines wrap to its width by default. "Wrap long lines",
a switch in the log's menu, turns that off for every log, kept across
launches (`LogSettings`): each line then keeps one row, as in a terminal,
k9s or Android Studio's Logcat, so a phone shows many more lines of a Go,
JSON or Java log, and their starts line up.

- **One scroll for the lines.** A sideways drag anywhere on the lines moves
  every message together; a drag up or down scrolls the log, and a drag
  keeps the direction it starts in. How far they go is what the widest line
  laid out so far runs past its column (`LineReach`,
  `ui/logs/LineReach.kt`): the log is never measured whole, so a wider line
  coming into view goes further. Once scrolled, a hairline marks where the
  messages are cut. Lines that a filter, errors only or Structured leave,
  another log, its previous run, a new width (a turn, a fold, a pane
  resized) or the switch itself bring the lines back to their start.
- **The columns stay** while the message keeps 24 characters: the time
  and the level of a line do not move, and its bar stays in the gutter, so
  a line read at its end still says when, which source and how severe;
  only the message moves, with the name of a run's first line, cut at the
  edge of the log. A structured log keeps a level's five characters on
  every line, one without a level too, so the messages start level. Narrower (a phone at a large font, times with their
  day), they move with the message, as in a terminal, so a scroll never
  shows a handful of characters at a time.
- **Back stays Back.** The log asks for no part of the screen's edges: a
  drag that starts on the edge, the right one too, where the messages are
  cut, is the system's Back. A drag from inside the lines scrolls them.
- **A tap shows a line whole.** A line about wider than its column (a count
  of characters, so a line with tabs or wide characters at the edge may
  not) opens on a tap, wrapped, with all its fields if it is structured; a
  second tap folds it. A structured line that fits opens its fields as in
  the wrapped log. A log line is a row of 20 dp ("A log's lines").
- **What is not a line does not move**: markers, the last row of a live
  log, the row of older lines. An error line's wash and the tint of lines
  that just came span the row whatever the scroll.
- **Selection** works the same: a long press selects, a selection runs
  across lines and copies them whole, the part off screen too. Copy, Share
  and Save to… take the lines whole either way.

Lines cut at the edge with a tap to open each, and no scroll, would hide
the end of every line behind a tap; the scroll keeps all of it in reach
and the tap is for the one line that matters. The setting is in the menu,
not the chip row, which holds what filters the lines, nor Settings, far
from the line that makes a person want it.

### The log's bar

A log is read on call, often with one hand, by the newest line, which is
at the bottom. So its controls are one set, a selector of what is read and
a row of tools, placed by the window (`LogPlace`, `ui/logs/LogBar.kt`):

- **Phone**: everything in one bar at the foot (`LogBarFrame`), the
  selector row over the tools row, over the gesture bar and over the
  keyboard when it is open. While the filter is typed in, the selector row
  waits and the tools stay, so the lines keep the room the keyboard leaves.
  The title row holds the name and a line of what the page is (kind,
  namespace, the container of a pod that has one, the run read; the pods
  chip owns the count), nothing to tap
  but Back. Nothing floats over the lines, and a log with no line to show
  (none yet, or none the filters leave) says so at the bottom, by the
  filter; in a pane "No lines match these filters." is said there too.
- **Pane** of a large screen: the selector ends the title row, where there
  is room and reach does not count; the tools stay in the bar at the foot.
- **Dock**: its header row, which it is dragged by, holds the name, the
  selector and the tools from 1000 dp, then a hairline and the dock's own
  controls (the whole window, one line, Close), which act on the window;
  narrower, it holds the name and the dock's controls, and the selector
  and the tools are two rows under it. The dock is at the foot already.

**What is read is a row over the lines** (`RunRow`, `ui/logs/LogRunRow.kt`):
words with no box, one tap each, and one of them always on, in a pill
(`secondaryContainer`, as the tab bar's). It is one choice of several, not
filters that add up, so it has no outlines and no cross: Live is the way
back. "Previous" comes second, in view at any width, as soon as one
container of the log ran before; it reads that one when the container on
screen did not. Then the last 1 h, 6 h, 24 h and 7 d of the log store, and a
calendar for a day and its clock times, which then join the words. A word
keeps its width once on, so nothing moves; the pill is 32 dp high and the
tap target 48 dp. Live and the calendar stay in place at the two ends; the
words between them scroll where they do not fit (a small phone, a large
font), to the one that is on. A history stays as it was read and is not
followed: a reader looks for something in it. The row shows only where there
is a choice; a pod that is gone has its windows alone. In the dock it is
under the header.

The bar reads as one designed set, laid out as the page's action bar
(`ActionBar`): a hairline over it, the 16 dp gutter, 8 dp around and
between its rows and between two controls, and every control 48 dp high,
the action bar's buttons and a tap target, at any font scale (the filter
keeps one line, centred). One family per role, each the same shape, the
corners of a control:

| Control | Component | Role, and why |
|---|---|---|
| Pods: "6 pods", "15 of 24 pods", or the pod shown alone | `BarChip` with a chevron, opens the list of pods (`PodsSheet`, `ui/logs/LogSelector.kt`) | A choice of what is read. Pods are many and their names end in a hash: a list with full names and marks, not a chip each. Filled once one pod is shown alone, and kept while one is, even the last; the glyph of the worst pod leads it at rest. Read out as the drop-down "Pods" with the whole name of the pod shown alone |
| Containers | A `BarChip` each while they fit the row (measured at rest, with room for a check, so a tap never turns the row into the menu), none filled while all are read, a second tap on the one filled shows them all again; else one `BarChip` with a chevron, "All containers" or the one shown, that opens a short menu of them; on a phone a row with the pods chip always has the menu. In a pod's log a chip carries its container's color while the lines are tagged, its glyph while its stream is down | A choice of what is read. Containers are few and named; the pods chip and the containers chip never open the same list |
| Filter | `InsetField`, "Filter", read out as "Filter, regex, ! hides" | The one field: the fill of a field, the widest control, by the keyboard |
| Errors | `ErrorsChip`: the error glyph and the count ("4 errors" with 600 dp of room, "999+" at most without), in the chip's text color: a count takes no status color | A filter of the lines: a chip like the selector's, its number read without a tap, read out as "Errors only, 4 errors" with its state. It counts failures: an error line and the lines its source writes with it (a traceback, `ErrorBlocks`) are one, and "errors only" shows them whole |
| Pause, Follow | `BarButton` for Pause; once paused, `FollowButton`: the square's arrow, then the count of the lines that wait in figures of one width ("↓ 42", "↓ 999+" past it, as the errors chip), as wide as its count, 48 dp high at any font scale | Acts on the log. Read out as "Follow, 42 new lines" with the whole count ("2,000+" once as many wait as a log keeps). The count shows here only, by the thumb and in sight wherever the lines are scrolled; the last row says "Paused" |
| Newest line | `BarButton`, quiet, on a log that does not follow (a previous run, a history, a file) and has lines; dimmed while the newest line is in view | The way to the newest line where there is no Follow; Live, in the row over the lines, is the way back. Always there, so the bar does not move as the lines scroll |
| Log options | `LogMenu` (`ui/logs/LogShare.kt`): Copy the lines shown, Share…, Save to…, then the switches (Colors from the log, Wrap long lines, Structured), then Oldest line | The one place for what is done with the lines and for every switch of how they show: a later option is one more switch here, not a chip. Last in the row, where the action bar has its menu. Oldest line ends it, by its anchor when the bar is at the foot (a phone, a pane) |

- **A chip names what it picks or narrows in words** (`BarChip`: pods,
  containers, errors, whose glyph is its name): outlined while it narrows
  nothing, filled and led by a check once it does, so "on" never rests on
  the fill alone (it is the tonal squares' fill). A chip that opens a list
  ends with a chevron and is read out as a drop-down, the others as
  filters; a container chip says "Shown", "Shown alone" or "Hidden", as
  none filled means all of them show. **A square is an icon for a tool** (`BarButton`: Pause,
  Newest line, the options): the tonal square of the action bar's menu, its name
  for a screen reader. **The field** is the one input.
- **Icons**: 20 dp in a chip (the chevron, the check, the error glyph), 24
  dp in a square, as in the action bar's menu. The error glyph
  (`ic_log_errors`) is the fail circle and its "×" drawn with a stroke, as the chips
  beside it: the filled icons are a notice's.
- **One loud control.** A square button fills with the accent: Follow once
  the log is paused (grown by its count). The
  rest of the bar is quiet, so at rest it shows no hue but the tonal
  squares.
- **Nothing to pick, nothing shown**: a pod of one container and a Talos
  log have no selector row, and a log with no other run and no store has no
  row of runs.

Rules this breaks, and why: the errors chip and the containers are chips
under the lines they filter, not above them ("Filters and choices stay with
the content they change" still holds: the bar touches the newest line);
Copy is a menu item, not a button next to what it copies ("Where actions
go", row controls); the selector chips are 48 dp high where Material's are
32 dp, so every control of a row is one height; a square's icon is 24 dp
where Icons asks 20 dp in a button, as the action bar's menu has it; the
pane's title row holds the selector and the dock's header row the tools
and Pause, where "The header" holds no action: the selector says what the
page reads, beside its name, where a pane has the room, and the dock's
header is its one row of controls. Follow with its count is a button with
words, not a square: a count in a badge on the square would be cut at a
large font and has no name of its own. Oldest line is a menu item, two
taps, so Pause keeps its one tap in the bar. Newest line is a square that
is dimmed rather than hidden at the newest line ("Nothing to pick, nothing
shown"), so the filter keeps its width while the lines scroll.

### Tabs

The tabs of a page follow its links, in one row (`PageTabRow`,
`ui/components/Tabs.kt`) for every page with more than one view: an
object's, a machine's, a Talos resource's, a Helm release's. Their labels
are in the Label slot; the selected tab is blue, the others in the
secondary color.

**Disabled.** A tab that counts its rows ("Events 3", "Pods 12" on a
machine) is disabled once they are read and there are none: it keeps its
place and its "0", in `textDisabled` unless it is the one shown, a tap
does nothing, and a screen reader says "disabled" (`PageTab.enabled`).
It takes the room of its label, as any tab. While they are read, and
when the read failed (the tab then says "Events" and tells the failure),
it takes a tap. A swipe passes over a disabled tab: the pages swiped
through are the tabs that take a tap (`TabPager`, `TabPages`), so on an
object with no events Overview swipes straight to YAML. A tab that fills
again ("Events 0" once events arrive) comes back among them and the page
shown stays the same. A reader already on the tab when it empties stays
there and reads its note, and leaves it for good with the next swipe. A
page reopened on a tab kept that is disabled opens on the Overview.

**Fit, then scroll** (`TabFit`, `ui/components/TabFit.kt`). No tab is
hidden or moved to fit:

1. The first label starts on the 16 dp gutter and the last ends 16 dp
   from the edge. The room on each side of the labels between grows from
   Material's 16 dp to 24 dp at most; what is left stays at the end of
   the row, so a wide pane keeps its tabs from its start.
2. When that room would drop under 16 dp, every room, the gutter
   included, shrinks alike, down to 8 dp: two labels then stand 16 dp
   apart, about four spaces of their words.
3. Under 8 dp the row scrolls, with the gutter at its edges, and shows
   that it does: each edge with a tab hidden past it cuts through a word
   of three glyphs or more (never a count such as "0"), at least a glyph
   of it on each side and 16 dp of its label on each side; an edge with
   no tab past it stands at its end of the row, the gutter whole. The
   room between labels is chosen from 8 to 24 dp, closest to 16, so that
   whichever tab is selected has such a place, the cut words of tabs
   that take a tap where that can be; else so that the row at rest cuts
   such a word. The selected tab is scrolled whole into view at the place
   nearest to centered among those whose cut words are of tabs that take
   a tap, when there are any, else among the others. Where no place cuts
   such a word (a narrow window), an edge cuts any word a glyph in; else
   the tab is centered. Where no room cuts at all (the first label wider
   than the row), the room is 16 dp and nothing else says the row
   scrolls. Nothing fades ("Never").

When a count comes ("Pods" becomes "Pods 24"), the row is fitted again
and the selected tab kept in view. At font 1.0 on a device 411 dp wide,
an object's four tabs (Overview, Metrics, Events, YAML) fit with 24 dp
between labels, a machine's five (Overview, Pods, System, Events, YAML)
with about 15 dp, and its six (with Metrics) with about 8 dp, the gutter
too; at font 2.0 those five and four scroll. At rest the machine's row
then cuts its disabled "Events 0": with the gutter kept, no other word
falls under its edge.

A page whose object manages others (an Argo CD app) has a tab right after
the Overview, "Resources N", which counts them (not its hooks) and is
disabled when it has no row at all, like Events at 0; the Overview opens it
on a filter.

A CustomResourceDefinition's page has one more tab after the Overview,
"Instances N", which counts the objects of its kind and is disabled at 0
like Events. Its list is read once the tab is first shown, not when the
pager draws it beside the Overview. Then comes "Schema", the fields of the
kind it defines (below, "A kind's schema").

**A tab that only some objects have comes last.** A tab that shows only
when the object has something for it, and is not what a person opens the
page for, goes after YAML, so the tabs every page has keep their places
from one page to the next. "Admission N" is such a tab: an object's or a
machine's page has it only when at least one admission webhook or policy
applies to the object (none: no tab, never an "Admission 0"), counting
them. While webhooks that apply for certain have no ready endpoint, a
glyph stands before the words (`PageTabItem.alert`), selected or not, so
they are told without opening the tab, at the normal font on a phone of
411 dp: a last tab is the first one the edge cuts, and words after its own
would be out of sight. Where the row scrolls (a large font, a narrower phone)
the tab may start past the edge. How many are
down is for the rows, and for a screen reader ("Admission 3, 1 down"). The
glyph follows rule 3: red when one of them
fails closed (the writes it catches fail), amber when they all fail open
(the writes go through unchecked), as their rows' glyphs are. A check that
only may apply (its matchConditions decide, or its namespace could not be
read) is not counted. The tab lists one row per check, those down first
(`ui/objects/AdmissionTab.kt`).

A page remembers its tab by what the tab is, not by its position: coming
back from a page it opened lands on the tab that was left, also when the
list of tabs changed meanwhile.

### A kind's schema

The fields of a kind are told as `kubectl explain` tells them, in one list
(`SchemaFields`, `ui/objects/Explain.kt`) shown by two pages: the Schema tab
of a CustomResourceDefinition, from the definition already read, and the
page of a kind (`ExplainKey`, "Schema of this kind" among the actions of any other
object's page, or a `lookout://explain/` link), from the cluster.

- **One row per field**, flat, a hairline between two: its name in Mono,
  its type as kubectl writes it (`string`, `[]Container`,
  `map[string]string`, `int-or-string`) in the secondary color, "required"
  in the accent when it is, and the first paragraph of its description on
  two lines at most. A field under another is indented 12 dp per level, to
  six levels; deeper ones stay at six.
- **A tap unfolds a row in place**, with the chevron of what unfolds: the
  whole description (selectable), then a label column with its path
  (`spec.template.spec.containers[].image`, `[]` an item of a list, `*` a
  value of a map) and Copy next to it, its default, values, pattern,
  format, bounds and CEL rules, each value selectable, then what its
  `x-kubernetes-*` extensions mean in words ("A list keyed by name: an
  apply merges its items by key."). Its own fields follow under it. Every
  row unfolds, a field without fields of its own too: its path is there.
- **Versions are chips** over the list when there are several, the stored
  one (a CRD) or the preferred one (the cluster's catalog) first selected;
  on a definition's tab a version not served or deprecated says so on its
  chip. What is unfolded is kept per version while the list shows.
- A schema read once is kept on the device, so the page opens on it
  offline, under the strip that says how old it is.

### Where actions go

One rule, so an action is at the same place on every page: **the actions of a
page sit in one bar at its bottom**, right above the navigation bar, where the
thumb is. The bar is `ActionBar` in `ui/components/ActionBar.kt`; a page hands
it a list of `PageAction` and never lays out action buttons itself.

- **On a stale page** (a read failed after the page was shown) the actions
  stay enabled while the cluster answers (a 5xx, a refused role); while it
  cannot be reached they are off (see "Dimmed, never hidden"). Most are
  held to the live object when sent, never to the page's old copy: a scale
  reads the live count and is held to its version, a delete to the
  object's uid, an edit to the version the page read, a restart sets a
  time and changes nothing else, a drain reads the node's pods again once
  it is cordoned and holds each eviction to the pod's uid, and the reboot
  of a control-plane machine or a restart of its etcd reads etcd again
  right before the call. A change the cluster moved away from is refused,
  not sent over it. A drain evicts a pod that landed since its plan only
  when the sheet would have shown it without a warning (a controller
  starts it again, no `emptyDir`), after a dry run. Two are sent as the
  page read them, over what the cluster has now: an autoscaler's new
  range, and an Argo CD sync to the revision the page read.
- **Order.** Reads first (Logs, Shell, Forward port, Open Job, Kernel log, Files, Runbook,
  Silences, Refresh, Rescan), then changes (Restart, Scale, Roll back,
  Pause rollout, Cordon, Drain, Node shell, Run now, Sync, Reconcile, Suspend, Renew,
  Switch primary, Lift fence, New claim from it, Recover into a new cluster, Silence, Debug shell, Reboot, Disarm alarm, Hand off leadership,
  Use this cluster), then removals (Delete pod or Force delete, Delete,
  Remove kubeconfig). Delete pod is a pod's removal and becomes Force
  delete once the pod is being deleted; Delete, on the page of any other
  object, is seldom needed (`PageAction.menu`), last and in the error color.
  Forward port is a read, like Shell: it changes no object. On a pod or a
  workload it is seldom needed (`PageAction.menu`), so it leaves its button
  to Edit first. On a Service's page it is the read the page is opened for,
  before Edit; a Service that selects no pods or declares no TCP port keeps
  it dimmed, with why above the buttons. On an object's page Edit is the
  first change, so it keeps its button longest. Roll back and Pause or
  Resume rollout are seldom needed (`PageAction.menu`); Restart is not.
  While the rollout is failed, Roll back is what undoes it: it comes first
  of the changes, before Edit, and keeps its button (`undoes`).
  Schema of this kind is always in the menu (`PageAction.folded`) for a
  built-in kind and for a custom one Lookout has a page for; on an object
  of any other kind, whose fields are explained nowhere else, it keeps its
  button while the row has room.
  Create in this namespace (on a Namespace) and Duplicate (on any other
  object but a Secret) are changes, seldom needed (`PageAction.menu`).
  Browse has no action bar: it starts a creation from Material's floating
  button, "Create", the only one of the app, on its page and on a list of
  one kind or one namespace. Its word goes once the list scrolls, the last
  rows scroll clear of it, and it is not there while the person types, in a
  compact list, or where changes are off.
  Node shell is a change, unlike Shell: it creates a pod. So is Debug shell
  on a Talos machine: it has the machine pull an image and run a privileged
  container. Reboot is a change, not a removal: the machine comes back. The
  bar sorts by `ActionRole`, so a page cannot get it wrong.
  A machine's page has up to eight actions: Kernel log, Cordon and Drain
  keep a button longest, and Files, Node shell, Debug shell, Reboot and
  Edit are seldom needed (`PageAction.menu`). Without Talos, Node shell is
  not.
- **One Edit.** The quick edits (image, environment variable, requests
  and limits, data key, spec field, size of a claim, label, annotation) and Edit YAML share
  one action, Edit, the first change of an object's page. Its sheet (`EditSheet`) lists the ones
  the kind takes, one line each; they never get a button each. A form goes
  back to that list with the arrow next to its title.
- **Look.**
  - Filled: the one action the page is most opened for (Logs on an object,
    Sync on an Argo CD app, Reconcile on a Flux object without pods, Use
    this cluster). At most one per page, and a page may have none.
  - Tonal: every other read and change.
  - Outlined in the error color, apart at the end of the row: removals.
- **Overflow.** Every action has a button while they all fit at their
  own width, never squeezed. When they do not, actions go in the "More
  actions" menu at the end of the row, one at a time until the rest fit
  next to it: the seldom needed ones first (`PageAction.menu`), then the
  others, each from the end of the row, so Logs and Shell keep their
  first places longest. The row keeps its order; the menu lists them,
  removals last and in the error color.
- **Dimmed, never hidden.** An action that cannot run now (read-only cluster,
  no running container) keeps its place, disabled, and one line above the
  buttons says why. One rule turns off every action that needs the cluster
  (changes, shells, port forwards, new logs, menu items too), before a tap
  could start one that fails (`actionsOff`, `data/Reach.kt`, through
  `rememberActionsOff`): a cluster set read-only, a phone offline, or an API
  server that does not answer. The line says which ("Offline: no changes,
  no shell, no port forward, no new logs until this device is back
  online."), offline or not answering before read-only: what turning
  read-only off cannot fix comes first. The phone's network is told by the system the moment it is
  lost or found, so the actions go off within a second and come back as
  soon as a network is; an API server that does not answer is told by the
  first read that fails to connect, and comes back with its first answer.
  A change through the Talos API (Reboot, Debug shell, a service restart,
  etcd's leadership) goes off only offline or read-only, and the Talos
  reads (Kernel log, Files, an etcd snapshot) only offline: the machines
  may answer while Kubernetes does not, and the line of a machine's page
  then says the Talos actions stay on. Logs is decided by the reach alone,
  read-only or not (`logsOff`, through `rememberLogsOff`): off offline or
  while the server does not answer, unless the app holds that log's lines.
  The shortcuts in cards and rows follow the same rules: Logs on a failing
  workload of Now, in a container's row, on a gone object's page; Shell and
  Debug in a container's row are dimmed like the bar's. A card
  says why over its buttons as an action bar does; a row, with no room for
  the line, gives the reason to its dimmed button's description. Opening a
  page stays on: it shows what was read last, or why it was not. What the last action did shows there too: the page
  hands the bar a `Notice` (`ActionNotices`, `data/ActionNotices.kt`) and
  the fixes it can do for it. The view model holds it (`LastAction`), so
  Open the budget or Open Job, then Back, finds it still there; one that asks
  for nothing leaves with the page. A green note when it worked, a gray one while
  what it started still runs (a change of a workload is "Sent" until the page
  read it again; a rollout then has its block and the note leaves; a reboot or
  a service restart on Talos until the machine has settled, then "cp-3 is back
  after 2 min"), an amber inline notice when it did only part
  of what was asked (a drain with pods left, some refused), a red one when
  it failed. A drain whose pods left on the node are all held by a
  PodDisruptionBudget was turned down, not failed: an amber "Drain held by a
  PodDisruptionBudget" with the rejected icon, how many pods could not be
  evicted, which budget (by namespace and name, any that selects the pod)
  and when draining again passes, the API server's words under Technical
  details, Retry (Drain again) and Open the budget when one budget holds
  them all; before a Talos reboot it says the reboot was not sent and has
  no Retry. Its sheet ends on the same notice, with Retry for the held
  pods; a held pod's row keeps its budget line, in the secondary color (its
  glyph carries the warning), and leaves the server's words and its own
  Retry to the notice. A drain whose pods left were all turned away, some
  by a busy API server (a 429 that names no budget), is amber too, with
  how many and why and Retry (Drain again); a busy pod's row has the amber
  glyph, the server's words and its own Retry; before a Talos reboot the
  notice has no Retry. A drain the person stopped is no failure: an amber
  "Drain stopped" with the info icon, how many pods are left and why, and
  no Retry (Drain again goes on). Before a Talos reboot, every drain notice
  short of done says in its title that the reboot was not sent, and ends on
  how to reboot after all; a Stop after every pod was gone is "Stopped,
  reboot not sent". The line of
  why actions are dimmed is the one place a page says its cluster is
  read-only: cards do not repeat it.
  On an object's page, credentials that may only read there turn the changes
  off too (`rememberChanges`, "These credentials may only read here: ..."),
  told before read-only. With some rights, each change asks for its own
  (`Right`: `patch` on `deployments/scale` for Scale, `delete` on the kind,
  `create` on `pods/exec` for a shell), and those refused are dimmed under
  "These credentials may not do what is dimmed". That comes from the
  SelfSubjectRulesReview of the namespace, asked every 5 min while a page of
  it shows; for a kind without a namespace, from that of the first namespace
  read, which holds the rights given across the cluster. When the API server
  cannot tell every rule, and for a change of an integration, the action
  stays on and its sheet tells what is refused. A copy (Duplicate, Create
  again) stays on, as it may go to another namespace. It is dimmed too for
  credentials that do not read the whole cluster, once none of the namespaces
  Lookout knows of lets anything be written (`rememberCreateOff`).
- **Size.** Buttons are 48 dp high, labels stay on one line.
- **No bar** on a page without actions (Ceph, the silence list). Every object
  page has at least Edit: labels and annotations apply to any kind. The one
  exception is a ReplicaSet a Deployment owns: its page offers no change and
  a line at its top says where they are made.
  The page of an object that left the cluster while it was shown keeps its
  last state under a strip that says so and since when ("No longer in the
  cluster", Deleted when it was deleted from it): its actions are dimmed with
  the reason, but Logs when a log store may still hold its lines and Create
  again, a button where Duplicate was in the menu (not for a Secret, nor for
  what a controller made); the sheets that were open close. A YAML text
  being written stays, to be copied.
  Its links start with the one that took its place. A page that never showed
  the object is a title, the ways to what is there (what made it, the others
  of its kind) and Back.

What stays out of the bar:

- **Confirmation and connect sheets** (`ConfirmWrite`, `ConfirmDelete`, `ConfirmCreate`, `EditSheet`,
  `SilenceSheet`, `ShellConnect`, `ForwardSheet`, `NodeShellSheet`,
  `TalosDebugSheet`, `DrainSheet`, `TalosOpSheet`, `EtcdSnapshotSheet`, `ImportSheet`) keep their own 56 dp full-width button at
  the bottom of the sheet, Cancel under it. On the sheets that show a
  request or a plan (`ConfirmWrite`, `ConfirmDelete`, `ConfirmCreate`, `NodeShellSheet`, `TalosDebugSheet`,
  `DrainSheet`, `TalosOpSheet`, `EtcdSnapshotSheet`) the buttons stay in view under the part
  that scrolls, so neither the confirmation nor Stop is under a long
  request or plan. The form of a quick edit (`EditSheet`) does the same,
  on top of the keyboard, and what refuses an edit shows under the field it
  is about. On the ones that run for a while (a drain, a reboot
  after a drain, a creation of several objects), once something was sent
  the sheet closes with its button, not with a swipe; so do `ConfirmWrite`,
  `ConfirmDelete` and `SilenceSheet` while their request is out, and
  `EtcdSnapshotSheet` while its snapshot is written. The confirmation of a
  removal (`ConfirmDelete`) is filled in the error color, and for a
  Namespace or a CRD it wakes once the name is typed in the field above it.
  A sheet says what its action does in one line, with what a person has
  to know before confirming (what changes, what it reaches, whether it
  can be undone). The rest goes under a "Details" row (`Details` in
  `ui/components/Details.kt`), folded until tapped, so the button is in
  reach without scrolling. No line is there for what a figure or a list of
  the sheet says already, and how Lookout checks and sends is under Details.
- **The request** a sheet sends is one block (`RequestBlock`,
  `ui/components/RequestBlock.kt`): its method and path always in view, a
  body of more than 120 characters folded under them ("Body, 14 lines"), and
  Copy, which takes it whole.
- **Cards and rows in lists** keep their shortcuts in them (Logs in the
  unfolded row of a container that ran, init ones included, Open a shell in
  the unfolded row of a running container, Logs on
  a failing workload that has a log, which a tap on its log line opens too,
  with the line of its Argo CD app ("Argo CD app shop", a chevron at its
  end), and Snooze on every item of Now, Machine on a member
  of etcd, File, Paste and Scan where a config is added (`AddConfigRow` next
  to what they add, `AddConfigButtons` side by side under a section title,
  both in `ui/settings/AddConfig.kt`), Silence
  on a group of alerts, Longer and Expire on a silence of an alert's page, Delete on a
  node shell pod of a cluster's Safety section, Open in browser and Stop on a
  port-forward of the Port forwards sheet, the menu at the end of a file's
  row on Files with Preview, Download and Share). They act on that card or row, not on the page.
- **Row controls** stay in their row: a switch, a radio button (the Talos
  page pairs and unpairs with one: a row per talosconfig context and "None",
  the whole row being the radio button), Show or Hide
  on a masked value, Remove on one stored file or one talosconfig context, Restart on a Talos service,
  Retry on a pod a drain could not evict, Open in the browser on a published
  host (an Ingress rule, an HTTPRoute hostname, a LoadBalancer address), and
  every copy button, which sits next to what it copies. The log is the
  exception: Copy the lines shown is the first item of its Log options
  menu, with Share… and Save to…, two taps away, as the bar keeps its
  width for the filter ("The log's bar"); a long press on the lines still
  selects and copies a part of them.
- **Filters and choices** (chips, tabs, the search field, the shell input)
  stay with the content they change.
- **Files** (`ui/machines/TalosFilesScreen.kt`) shows where it is under its
  header: the whole path in mono, wrapped, never cut, its last step in the
  primary text color and what leads to it in the secondary one. A path cut
  at the edge of the screen hides the one part that tells two directories
  apart, and a row of crumbs to tap would sit at the top, out of the thumb's
  reach. So the path is read at the top and acted on at the bottom: a tap on
  it, or Go to in the action bar, opens a sheet (`GoToSheet`) with every
  directory above as a 48 dp row, the nearest first, and the field to type a
  path into. Download and Share are actions of a file's page; a transfer
  shows as one line above the bar (the name in mono, a bar that fills, the
  bytes so far) and Cancel takes the first place in the bar while it runs.
  A file without a preview opens a sheet (`FileSheet`) with its name, size
  and type and the two buttons, Download filled and Share tonal. A file
  that holds credentials says so before any tap: a lock at 20 dp and
  "Credentials" with the reason, in the secondary text color, under its
  name on its row and on its page (`CredentialsMark`). It is a fact about
  the file, not a state of health, so it takes no health color and no pill.
  Its page has Preview as its one filled action until it is shown. A Talos
  type that holds secrets takes the same mark, with the reason, under its
  name in the type picker and in Search, and above its rows once shown;
  its list and its page have Show as their one filled action until the
  unlock, then Read again.
- **The header** holds Back and markers of the page's state (the pin),
  never an action. On the Talos resource lists a hairline (`ScrollEdge`)
  shows under it once the list has left its top, so rows cut there read as
  scrolled away.
- **Shell screens** are the exception to the header rule: their bottom is the
  input (line mode) or the keys row glued to the keyboard (terminal mode),
  above the gesture handle beside a rail where no bar of tabs takes it (in
  a pane the terminal's grid starts 8 dp from its edge, clear of the
  divider and the hinge), so
  text size (A-, A+) and Copy all sit in the header, next to the pod or
  machine name. The line that says where the shell runs (namespace,
  container, cluster, command, or the profile and image of a Talos debug
  shell) has the width of the screen to itself under them, on two lines at
  most. A key of the row with a word on it (Esc, Tab, Ctrl, Paste) whose
  word is wider than its share (a large font, a narrow window) takes the
  width its word needs and the other keys share the rest; a word that
  still cannot fit shrinks rather than being cut (`TerminalKeys.widths`).
- **Find in YAML** (`YamlFindField` in `ui/objects/YamlFind.kt`) is a search
  field over the text it searches, as a filter is: always there on a YAML
  tab, opened by Find in the header of the YAML editor. Its count and its
  two steps show once something is typed. On a YAML tab it shares its row
  with the copy of the YAML (and Show, for a masked one), which leave the
  row to the count and the steps while something is typed.
- **The YAML editor** (`YamlEditor`) covers the window, Close in its header;
  in a book posture it keeps to the half of the pane that opened it, full
  height, the other half dimmed (a tap there is Close). Close on an edited
  text hides the keyboard before it asks, so the question opens where it
  stays.
  Its bottom is one row glued to the keyboard: the keys an on-screen keyboard
  hides, then Review, the editor's one action, at the end of that row where
  the thumb is. Over it, once the schema of the text's kind is read, a row
  of suggestions (chips in the monospace face) for the cursor's place; it
  keeps its 48 dp while empty, so the text does not jump as the cursor
  moves. What is wrong with the text shows in one line above the rows.
  What there is to know of the text (what is left to set, that its object
  changed) stands under the header and scrolls past four tenths of the
  height, so the text keeps its room on a small phone with the keyboard up.
  When the keyboard opens or that line shows, the line with the cursor
  stays in view, unless a person scrolled away from it: a scroll holds until
  the cursor moves or the text changes. A tap on what is wrong brings its
  line back into view each time. Edit YAML and
  Create from YAML share its frame (`YamlEditorWindow`): only the title, the
  line under it and how the text is read differ. A text with nothing in it
  yet says what to write in that line, in the secondary color.
- **The kind of a new object** (`CreateKindSheet`) is asked in a sheet, a
  field over one list: a row is the kind and its group, no section, no
  sentence, and what the person was looking at comes first.
- **The form of a new object** (`CreateFormWindow`) stands on the same ground
  (`EditorFrame`): the kind as its title, then one column of fields. A field
  is its name in the manifest, small, in mono, which opens its description,
  over a control 40 dp high: a form is denser than a list, and both still
  take a tap over 48 dp where nothing is beside them. The control says what
  goes in it before anything is typed: the default in gray, else the type.
  Two or three choices that fit are connected buttons, the default filled in
  gray until one is picked; more are a menu, drawn as the box with an arrow.
  A box with an arrow that also takes text (the namespace, the name of an
  object) lists what holds the text typed, with the namespace or the kind in
  gray beside a name where it is not the expected one. An optional choice is taken back
  by a second tap. A field that completes another stands right under it,
  optional or not: the namespace under the name, the namespace of a reference
  under the name it holds. Two or more fields of one list item stand on an
  outlined card under the names of the lists (`rules › paths`), and a field
  added to that item joins it. A label is the shortest end of the path that
  is told apart; one that says nothing alone (`name`), added elsewhere, has
  its whole path. The other optional ones follow under Optional. An
  optional one is one line, its name beside its control, up to a font scale
  of 1.3; what the object needs keeps its name above. No
  sentence helps to fill a field. What is wrong shows under it in red once
  the typing pauses, in a few words with the bound or the pattern; what is
  missing, once Review was tapped.
  What is added comes after the fields, under Add: chips for the few usual
  ones, then Any field, a search over the whole schema. Fields that come
  together (`name` and `value`) stand side by side on one outlined card, one
  under the other above a font scale of 1.3 and for a list or a text of
  several lines; Add a field is on a card only while its item can take one; the cards of one kind sit under a title that folds, with
  their count from two on.
  Edit as YAML and Review stay under the part that scrolls.
- **The form of an object that exists** (`EditFlow`) is the same form, filled
  with what the object sets. What holds its default is left out. The fields
  stand in the order of the manifest, under the path in `spec` of the object
  that holds them (`syncPolicy.retry.backoff` over `duration`), those of `spec`
  itself first, with no Optional part. An object with one field has no title:
  its name goes in front of the field's (`retry.limit`). A name past 20
  characters stands over its control. Each list or map is
  a section that folds, open while the form is short; past 16 fields only the
  one with the image is open. Labels and annotations come last. Review waits
  for a change.

## Content

### One place per fact

A fact (a count, a status, a list, an action) is shown where it belongs.
Another surface links to that place by name, or leaves the fact out. Before
adding something to a surface, find where it already shows.

Now's tiles are the one overview of a cluster: one number each, and a tap
opens the screen that owns the detail. No third surface repeats a tile.

| Fact | Owner | Elsewhere |
|---|---|---|
| What needs a person, and how many | Now (headline and items) | Nowhere |
| Machines ready | Machines (summary line, rows; in a large cluster the header of each group counts its own) | Now tile, opens Machines |
| The pool of a node, and the label that names the pools of a cluster | Machines (its groups when it groups by pool; while the chosen label groups it, the summary line counts the label's values); the label is chosen on the cluster's page, under Machines | Search narrows to a pool with `pool:<name>` |
| One machine: whether it is ready and why not, its Talos version, what it uses now, what Kubernetes knows of it, its services, disks and mounts | The machine's page, one for the Node and the Talos machine. Each is told once on it: Ready in the headline (the conditions list leaves it out), the Talos version, or for any other node its distribution, kubelet version and system, under the headline (the details leave out the OS row, and the kubelet row but for Talos), what it uses of what it has in "Resources", as on the page of a pod: CPU and memory with a dashed mark where the requests of its pods stand, its pods, and each resource that is counted (a GPU) with how many are asked for and by which pods, the devices each driver offers with how many are held, a line each when the page opens; a tap adds the words (the share, what the pods may have when the machine keeps some for itself), the memory's cache and swap where the machine has some when Talos counts them, and the load, which shows folded too once tasks wait (CPU and memory from the metrics store where it read the machine, so they agree with the Metrics tab, else from Talos, else metrics-server, never two at once; the Metrics tab holds charts over time only: CPU, load, memory, waits, disk IO, filesystems, network, pods, temperature, each where the store has its series) | A card of Machines carries what sorts and flags the fleet and opens the page on a tap (of the store's figures beyond CPU and memory, only warning lines, which give the row its amber "!" circle: memory pressure from 10 %, a filesystem from 85 % full); a Node opens the same page from Search, a pod's chip, Now, Events and links |
| The pods on a machine | The Pods tab of the machine's page, troubled first | Machines counts them per machine, on a card; a row of a large cluster names only those in trouble; Search narrows them with `on:<machine>`, opened from that tab or from the arrow of a machine found |
| The pods of a workload or a Job | Its page, worst first, 5 rows | Search lists all of them with `kind:pod of:<kind>/<name>`, opened from See all on the page |
| Pods running, of how many | Now tile, opens Search on the failing ones, or on every pod when none fails | Machines counts pods per machine only |
| Alerts firing, of this cluster only | Alerts, those of other clusters under a chip of their own | Now tile, which says how many are critical and is red then, gray otherwise; an object's or a machine's page shows the critical alerts about it under its headline, in the Overview, and counts the others on a chip there; one that is critical puts the red glyph beside the name. The Machines list names the critical ones on their machine, red there too |
| The cluster in use | Now's pill, or the rail's top beside the panes | Its color on the status bar and the tabs' edge, on every page; its name on each change sheet and in the unlock |
| Who a cluster acts as (impersonation): its user, groups, UID and extra fields | The cluster's page, Act as | "as alice" after the cluster's name: Now's pill and compact line, the rail, the rows that pick a cluster, each change sheet ("On ● homelab as alice") and the unlock's subtitle; the user only |
| The AWS role an EKS cluster's token is made with | The cluster's page, "Role assumed" under the cloud sign-in | The sign-in sheet's role field, where an access key's role is entered; the line of the credentials kept leaves it out |
| Argo CD apps synced | Argo CD apps | Now tile, which warns when an app has an item on Now and stays gray while a sync is only under way |
| Ceph health and fill | Ceph | Now tile; its integration row on the cluster's page |
| Helm releases deployed, of how many | Helm releases | Now tile, which warns when a release has an item on Now |
| The state of a Helm release, its chart, notes and values | The release's page | Its row on Helm releases names its status, before where it is, only when it is not deployed; the page of a Flux HelmRelease or of an installed object links to it by name; the page of a Secret or ConfigMap that stores a revision links to it with that revision's number and status |
| The phase of a Ceph pool, filesystem or object store | Its page (a pill and what Rook says, only when it is not Ready) | Its row on Ceph carries the pill, not the reason |
| What a Ceph pool stores and its placement groups | The page of the pool, filesystem or object store | Its row on Ceph says what it stores; Ceph counts the placement groups of the whole cluster |
| etcd members and quorum | etcd | Now tile; a chip on the Talos page and on a control plane's page, by name; a machine from the Talos API alone says whether etcd lists it |
| Talos resources of every machine | Its screen | "On every machine" in the bar of a type's screen on one machine; a chip on the Talos page, by name; in Search, a row per type (the type, its group and how many that screen lists), opening that screen |
| The health of the Talos fleet: versions that differ, a machine's stage and what keeps it from being ready, its clock, a failing disk, a staged upgrade, the kubelet's skew | Machines (a line per finding, under the summary and on each row) | Now: an item only for what needs a person (a clock out of sync, a failing disk, a stage that lasts, versions that differ outside an upgrade), which opens the machine or the Version resource of every machine |
| The events of the Talos machines | Events, merged with the cluster's, behind the "Talos machines" chip | Nowhere |
| Warnings of the last hour | Events | Now: their count on a tile when no Alertmanager is in use, which opens Events. Now lists no event: one that needs a person is an item there (a pod that does not start carries its last warning) |
| Clusters on the device: add one, open the page of one (use, sign in, clear, remove) | Settings | The cluster sheet of Now: a pencil on each opens its page, "Add a cluster" opens Settings (`ClusterSwitch`) |
| Which cluster is in use, and switching | Now: the pill names it, its sheet switches | The cluster's page says "In use" under its own name and offers "Use this cluster"; Settings marks none |
| Integrations found or added by hand, their switches, safety | The cluster's page | A row of an integration opens the view it adds |
| Which talosconfig context a cluster uses, the contexts on the device, their endpoints, roles and the end of their certificates | The Talos page | The cluster's page has a Talos section of one row, right after the sign-in, when a node reports Talos, no node could be read yet, or a talosconfig is paired (no Talos word at all on a cluster whose nodes were read without Talos): "Paired" with the context and its roles, or "Not paired", which opens the Talos page |
| Views of the cluster in use, by name | Now tiles | Integration rows on the cluster page open them too; Machines links to none; Search does not list them (the user found them out of place there) |
| What Argo CD says is wrong with an app: the cause, its type, the whole message | The rows at the top of the app's Overview (`ui/integrations/ArgoProblems.kt`) | Now and the list of apps give the type, Now with the cause; "Last sync" gives the cause of a sync that failed |
| What a status condition says: what it means, for how long, its type and reason as the cluster writes them, its message | The Conditions card of the object's or the machine's page (`kube/ConditionReading.kt`, `ui/objects/ConditionsSection.kt`): a row for each that asks for a look and is told nowhere above, one last row that names the others, each with its glyph and its type, or what it means when it is not True ("In use", never "Unused"), and unfolds them. A Job that ended has no row for `FailureTarget` nor `SuccessCriteriaMet`, which its Failed or Complete repeats word for word. The card comes right under the state when one of them is told nowhere above, else after the details | The card of the state and the rollout block tell what stops the object; those conditions are named with the others |
| The rollout of a workload: whether one runs, is paused or failed, how far it is, new pods against old | The rollout block at the top of the workload's Overview, shown only while there is one to tell (`ui/objects/RolloutSection.kt`) | The conditions list its conditions; no tile repeats its counts and no row that a spec is not picked up. A strategy that holds pods back once the rollout is over (a partition) says how many are updated in its row |
| The revision a workload is at and when it came; what an earlier one changes | The Revision row of the workload's Overview; the rows of Roll back (`kube/Revisions.kt`) | The rollout block names the ReplicaSets, not the date |
| The pods of a workload, the pods that mount a claim | The Overview of the object's page (its "Pods" list, "Mounted by") | No chip in the links row, which names the other objects around it |
| The targets of a scrape (ServiceMonitor, PodMonitor, Probe, ScrapeConfig, VM scrapes), up or down, and what it selects | The page of the scrape object | Now: one item per scrape with targets down, that selects nothing or that its operator refused, as for a rule or an alert route; a Service's or a Pod's page names the scrapes that pick it under "Scraped by", not their targets |
| How full the disk of a machine is now | "Disk" in the Resources of the machine's page, from its kubelet (`kube/NodeDisks.kt`) | Now, once it is nearly full or under DiskPressure, with what is left; the Talos disks and mounts of its System tab tell each filesystem |
| How full a claim's volume is now: the share used, bytes, inodes, where it was measured | "Used" on the claim's Overview, from the kubelets, else from the metrics store (`ClaimUse`, `ui/objects/ClaimUse.kt`): the bar is amber from 85 % and red from 95 % of the bytes or inodes, where a red glyph says "Nearly full" | Now: an item only from 85 % (amber) or 95 % of the bytes or inodes (red), with the share, the bytes and the pods that mount it, opening the claim. The Metrics tab holds the fill over time only. A volume on the node's own disk (a local path) has no item: its fill is the node's disk, told as DiskPressure on the node |
| A network policy: what it selects, its rules in words | The policy's page | A pod's page lists the policies that pick it, a namespace's page those of the namespace: a row each with what it makes of the traffic, opening its page |
| The admission webhooks and policies an object's writes go through, a webhook whose Service has no ready endpoint, and for a workload one down that turns its new pods away | The object's Admission tab, last after YAML and only when a check applies (or turns a workload's pods away, under "On its pods"): a row each, red when it fails closed with no ready endpoint, amber when it fails open; its label counts the checks and adds "· N down" for those that apply for certain, red when one of them fails closed, amber when they all fail open | The configuration's page lists its webhooks and their Services, the policy's page its bindings. Nothing in the Overview nor in Details. Now lists each configuration with webhooks down for 5 minutes or more, red when one fails closed, amber when all fail open, opening its page. A write sheet names the checks its write goes through ("Through admission"), a row for each one down |
| The endpoints of a Service: each address, its pod, node, zone, hints and whether it is ready, serving or terminating | The page of its EndpointSlice | The Service's page: how many are ready in the headline, a row per slice that opens it, and the endpoints not ready with their pods |
| Whether a route's backend in another namespace is let in | The route's row of that backend, amber with the refusal, from the ReferenceGrants of that namespace or the gateway's RefNotPermitted | The ReferenceGrant's page lists the routes and Gateways that rely on it; the Gateway's page shows the route as not resolved |
| Why a claim has no volume: the last warning event about it, in its provisioner's words | The state of the claim's page (`ObjectStates.unbound`) | Now: under the item of a claim Pending for over 5 min. The Events tab lists every event about it |
| Whether a claim may grow | The Size line of the claim's Edit sheet: off, with the reason, when its StorageClass does not allow expansion | Nowhere |
| What a Karpenter NodePool uses of its limits | Its page: a bar per limit, amber from 85 %, red from 95 % with "At its limit" | Now: a tile counts the pools that can launch, amber while a pool or a NodeClaim has an item; an item only while pods wait for a node, with how many; its row in Search says "At its limits" or "Not ready" |
| Cluster Autoscaler's health, its node groups, its nodes of their maximums, scale-up and scale-down | The page of its status ConfigMap | Now: a tile (its node groups healthy and not in backoff, of all), amber while it has an item; an item when it is unhealthy or silent, one per node group in backoff; its integration row on the cluster page |
| What a node autoscaler said of a pod that waits for a node | The pod's page: a node coming in its facts, none coming (and why) under its headline | Now: a line on the item of the pods the scheduler cannot place |
| The state of an object in a word (a claim's "Bound", a Flux object's "Ready", when a CronJob runs next) | The headline of its page, none when all it could say is its kind (a ConfigMap, a Secret); the glyph beside its name is the severity Now and the list of its kind give it | No tile and no row repeats it, nor what a chip of the page names; the other tiles carry other numbers |
| The state of a pod | Its page: how many containers are ready in the headline, or for a pod being deleted for how long it has been terminating and, past its grace period, the finalizers that hold it, amber once Now lists it as stuck (`PodDeletion`, the one rule for both); what is wrong under it (a failing container's reason; for a pod that does not start or is not ready, the scheduler's message or its last warning event), each container's state on its row, init containers and sidecars first | Details leaves the phase out once the rows tell a state, as on any page whose headline is its phase; a row leaves out the reason the page gives under its headline, and offers no shell it cannot open: the action bar says why |
| An object other than a pod being deleted | The headline of its page: for how long it has been deleted, and the finalizers that hold it | Its Delete is dimmed; the line above the bar says it is being deleted already |
| Port-forwards that run, of every cluster: address, connections, last failure, Open in browser, Stop | The Port forwards sheet (`ui/forward/PortForwardsSheet.kt`) | A row on Now, shown while one runs, gives their number and addresses and opens it; each forward's notification names it, opens it on a tap and has Open in browser, Copy and Stop |
| Who owns an object: the Argo CD app, the Flux object or the Helm release that applied it, the Crossplane composite that made it, the Deployment of a ReplicaSet | The owner banner at the top of the object's page, which opens the owner | No chip of the links row repeats it |
| Pinned objects, each with its state: the red or amber glyph of the worst item Now lists about it (a namespace has those of what is in it, a machine the amber of its row in Machines), a gray dot when there is none, "Gone" after the name once the cluster no longer has it (`data/PinReads.kt`), no mark for a kind Now does not watch (a Secret, a route, an Issuer) or could not read in this run (an integration off or refused) | Now (chips under the tiles, `ui/now/PinChips.kt`, `navigation/PinState.kt`: kind in short and name, two lines at most, then "+3" with the worst state of those left out, which opens Browse) and Browse (first on the line of recent objects) | The pin in the header of the object's page, and a long press on a namespace of Browse, whose chip then has the pin |
| What will need a person soon: a certificate within 30 days of its end, the kubeconfig's certificate within 30 days of its own, a claim's volume from 70 % full | The page of the certificate, of the cluster, of the claim | Now: a line of "Coming up" while nothing needs a person, which opens that page. The line leaves once the thing is an item |
| When a CronJob runs next | The CronJob's page (its schedule, its runs) | Now: a line of "Coming up" while nothing needs a person, for a run within the hour, which opens the CronJob |
| When a Kopiur SnapshotSchedule runs next, and how its snapshots went | The SnapshotSchedule's page (the next run, the last run, its snapshots failed first) | Now: a line of "Coming up" for a snapshot within the hour while nothing needs a person, and an item for snapshots that failed in the last day or a schedule that is late, each opening the SnapshotSchedule; a Snapshot's page names its schedule and policy by links |
| When a Velero Schedule backs up next, and how its backups went | The Schedule's page (the next run, the last backup, its backups worst first) | Now: a line of "Coming up" for a backup within the hour while nothing needs a person, and an item for backups that failed in the last day or a schedule that is late, each opening the Schedule; a Backup's page names its schedule by a link |
| What is under way on an Argo CD app: a sync asked or running (its hooks or wave, how many resources are synced, what waits or fails, for how long) and how it ended, a refresh asked from the page until Argo CD has done it | The block at the top of the app's Overview (`ArgoProgressSection`, `ui/integrations/ArgoProgressSection.kt`), while the app is watched, and once it ended when the page saw it run; the "Last sync" section lower down (its phase, when, Argo CD's message, the count of resources it failed on, which opens the Resources tab on them) leaves while the block tells it | The line above the action bar, in a few words: in the secondary color while it runs, then as a write's answer when the page asked for it (green, red when it failed); Now: a row under way while a sync runs and while the app is Progressing (see "Under way on Now"), an item once it fails or runs past 30 min; the row of the app on Argo CD apps: a line under its name, and the "In progress" chip |
| The resources an Argo CD app manages: each one's sync status, health and what the last sync did to it, and the orphans beside them | The Resources tab of the app's page, one row per resource, the orphans under their own chip | The Overview: a row counting those that need a look, when some do, which opens the tab on them; the orphan warning opens the orphans |
| The objects a Helm release's manifest or a Flux Kustomization's inventory names, each with the problem Lookout sees on it or that it is missing | The Resources tab of the release's or the Kustomization's page (`integrations/ManagedIndex.kt`, from Search's index), states from Lookout | The release's Overview: a row counting those that need a look, when some do, which opens the tab on them; the Kustomization's Overview has the same row |
| What a Crossplane composite is made of: each part with its own state and what keeps it from it | The Resources tab of the composite's page (`Crossplane.managed`), an Object as what it holds, with what the parts own in turn | The Overview: a row counting those that need a look, when some do, which opens the tab on them. The page of each part tells its state itself |
| What an object of a custom kind owns through ownerReferences (what its operator made for it), a pod with the state of its page, a claim that fills up with its fill | The Resources tab of the object's page (`kube/Owned.kt`, read in its namespace; the fills from the read Now shares), states from Lookout | The Overview: a row counting those that need a look, when some do, which opens the tab on them |
| What Argo CD, Flux and Helm changed in the last 7 days: the last sync of an app, the manifests a Kustomization applied, the revision a release took | The page of the app, of the Kustomization and of the release (its History) | Now: a line of "Changed lately" while nothing needs a person, or of "Changed just before" while a workload fails, which opens the object. It lists no event: Events owns them |
| What a pod, or the pods of a workload together, use now of what they ask for and may use: CPU, memory, ephemeral storage and extended resources | The Resources section of its Overview (`ui/objects/ResourcesSection.kt`, `kube/ResourceUse.kt`), over the lists: a line per resource when the page opens ("420m / 2", "420m, asks 1" without a limit), with a bar that ends at the limit and a dashed mark where the request stands. A tap opens the same in words, what one pod asks for, and the split by container and by pod, the pod closest to a limit first. Added up over the pods that run; with none, and for a CronJob, what one asks for as the scheduler counts it (sidecars added to the app containers, the largest init container when it is more). Without metrics the lines keep what is asked for, without a bar. Devices given through claims (Dynamic Resource Allocation, `kube/Dra.kt`) are a line per claim under them, the device or how many, or amber that the pod waits for one; open, each with its model and the pods that share it, opening its claim | The Metrics tab draws the same against time; the Edit sheet changes the requests and limits, and says there what a pod used in the last 7 days; the YAML holds them as written |
| Objects opened lately | Browse (one line under the namespaces, the pinned ones first) | Nowhere |
| Kinds and namespaces with their counts, and how many of a kind have a problem | Browse | The page of a namespace, in the same grid, for what that namespace holds |

A list of links (the chips of the Talos page, the integration rows) carries names
only, from the one list in `ui/integrations/Views.kt`.
A status next to a link is a second copy of what the screen behind it says.

### Under way on Now

What moves and is as expected is told on Now while it lasts, so a person
who started it sees it go, without it reading as trouble. Today that is
a machine rebooted from the app, and Argo CD (`Attention.argoUnderWay`, `kube/Attention.kt`): an app whose sync
is asked, runs or terminates, and an app Progressing once its sync is done.

- **After every item, in no count.** The rows follow the items and "N
  snoozed", whatever the headline says: "Nothing needs you" stays true
  while a sync runs. They are not snoozed and the widget does not show them.
- **Quiet.** The blue ring of what is not known yet, the name in Mono, one
  line in the secondary color: "Argo CD app · Syncing · PreSync hooks ·
  4 of 15 · wave 1 · 23 s", "Argo CD app · Progressing · 2 min 05 s". No
  amber, no fill, no snooze. A tap opens the app, whose page tells the sync
  in full.
- **A reboot asked here.** "Rebooting for 1 min 05 s, asked here" replaces
  what is wrong with that machine (`TalosItems.rebooting`), in Machines too,
  with the blue ring, for as long as the reboot is followed
  (`TalosFollows.rebooting`). A reboot asked elsewhere is not known: its
  machine is told as it is.
- **Grouped like items.** Three apps or more under way the same way make
  one row ("3 Argo CD apps syncing", "3 Argo CD apps Progressing"), opened
  in place.
- **Live.** The time moves each second on the device. The apps under way are
  watched one by one while Now or the list of apps shows
  (`ClusterData.argoAppsLive`, `integrations/ArgoLive.kt`, eight at most), so the
  count and the wave change as Argo CD writes them; the other apps keep
  their read every 30 s.
- **Until it ends.** A sync that ends Healthy leaves the list. One that
  fails, an app left Degraded or with an error, and a sync or a Progressing
  that lasts past 30 min become the item they already were. While a sync
  runs, an app out of sync, or missing what the sync has not created yet,
  is under way and not an item; Degraded and an error condition stay items.

### A quiet Now

Under "Nothing needs you", Now tells what comes next instead of leaving the
page empty: "Coming up" (what will need a person soon, the soonest first)
and "Changed lately" (what the deploy tools did, the newest first). The
rules that keep it calm:

- Only while the headline reads "Nothing needs you". With one item on the
  list, both sections are gone: Now is then about that item. One section
  may follow the items: "Changed just before", what the deploy tools
  changed about when a workload began to fail, as it is the first question
  of who is called. It is under everything that needs a person, three lines
  at most, and gone a day later.
- From the lists Now already reads for its items and tiles
  (`kube/QuietNow.kt`), and one more: the CronJobs, read every 5 minutes
  while Now shows, for their next runs. A section with nothing to tell is
  not shown, title included.
- A line is a summary that opens the page that owns the fact: the name, one
  line under it, a chevron. No health glyph and no status color, since
  nothing of it is wrong, and no snooze, since it asks for nothing.
- Five lines per section at most, six for both, then "and N more": with
  the tiles, the page fits a phone without a scroll. "Changed lately" takes
  the room "Coming up" leaves, two lines at least.
- "Coming up" also tells the runs planned within the hour, the soonest
  first: the next run of each CronJob that is not suspended, worked out
  from its schedule and time zone with the device's clock
  (`kube/CronSchedule.kt`), and the next backup of each Velero Schedule
  (`VeleroPages.runsAhead`, under the key `velero`), and the next snapshot
  of each Kopiur SnapshotSchedule at the time Kopiur wrote in its status
  (`KopiurPages.runsAhead`, under the key `kopiur`). Another source of planned runs (the schedules of
  an integration) adds its own as `ComingUp.Run`, under its own key of
  `NowUiState.Ready.runsAhead` (`withRuns`): the section sorts and caps them
  with the rest.
- "Coming up" stops where the items start: a line and an item never tell
  the same thing. A certificate, a volume or the kubeconfig's certificate
  moves from the section to the list when it crosses the threshold of its
  item.

### A healthy screen says nothing

A pill, a badge or a status word is for the exception. What is as expected
gets none:

- An Argo CD app shows a sync pill only when it is not Synced and a health
  pill only when it is not Healthy; a row without a pill is fine. The pills
  sit under the name, never beside it, and an Unknown one names its state
  ("Sync Unknown", "Health Unknown"). While a sync is under way, a line
  under the name tells it ("Syncing · 4 of 15 · wave 1 · 23 s"), and the
  pills of what it is changing are gray; an app Progressing within 30 min
  has the line ("Progressing · 2 min 05 s") in place of its pill.
- A Ceph cluster shows its health only when it is not `HEALTH_OK`, a pool
  its phase only when it is not Ready, and an OSD a glyph and a reason only
  when it is down or out.
- The Events header names the cluster and the count; a third part shows only
  while the stream does not follow the cluster ("reconnecting", "updating",
  "as of 14:02, updating", with its day once it is not today).
- The cluster in use says so in the subtitle of its page, as text.
- An integration row carries its name, where it was found, and a switch
  when it has one. Being listed is what says it was found; one added by
  hand has its whole address, and a line that says so with Remove.

### What text can be selected

One rule: **only data is selectable**. A long press on data selects it, and
the selection copies; a long press on anything else selects nothing. Data
goes in `Selectable` (`ui/components/Selectable.kt`), the one place that
turns selection on; there is no app-wide selection.

- **Data**: what was read from the cluster or a machine. The name and
  namespace a page is about (its header), the value of a field, a message,
  a condition, an event's reason and message, label and annotation keys and
  values, addresses, versions, image names, revisions, YAML (the text of
  the YAML editor has the selection of a text field), a diff, log
  lines, shell output and the request a sheet is about to send, alert
  labels and annotations, the fields of a Talos resource, the text of a
  file, what Argo CD or Ceph reports.
- **Not data**: buttons, chips, tabs, the navigation bar, a screen's own
  title, section titles, field labels (the "Image" over an image name),
  status pills, hints and explanations, empty states, the chrome of dialogs
  and sheets, the action bar and its notice.
- **Rows and cards that open something** (Now items, Search rows, list rows,
  event cards on Events, alert rows, a pod of a workload) are tap targets
  and select nothing: their data is selectable on the page they open. One
  exception: the host of an Ingress rule, on a row that opens its Service,
  selects on a long press, since no other page shows it.
- **A labelled value** wraps the value alone, so a long press on the label
  does nothing. A block that is data throughout (a log, YAML, a label with
  its value, a condition with its message) shares one `Selectable`, and a
  selection runs across it.
- **One selection at a time.** Selecting elsewhere drops it, and so does a
  tap anywhere outside it (`dropsSelectionOnTapOutside`, on the app's root
  and on each sheet); a scroll leaves it.
- **Copy buttons stay** next to what they copy: they take the whole value,
  the selection takes a part of it.
- **A copy button is for what a person pastes elsewhere**: a name, a
  revision, an address, an image, the text of an error. Status prose and
  warnings ("successfully synced", a SharedResourceWarning) take none; a
  long press still selects them.
- **A copy says what it copies.** One value per copy button, next to that
  value. The button is named for it in a few words ("Copy pod name", never
  "Copy web-0" nor a label that starts with "Copy"). From Android 13 the
  system confirms a copy itself, so a plain copy says nothing more; a form
  picked in a menu is confirmed by a toast in its words ("Copied image
  name"), since Android's notice shows the text at most, never which form
  it is. Before Android 13 every copy is confirmed by such a toast.
  Several forms of one thing are one menu (`CopyMenu`,
  `ui/components/Copy.kt`), an item per form ("Copy key: value"), its
  confirmation in the item's words; the forms are worked out in
  `page/Copies.kt`.
- **An image copies in its forms** wherever it shows (the Images of an
  Argo CD app, the Image of a container on a workload or a pod): a menu of
  its name (`ghcr.io/org/app`, registry and port kept, Docker Hub's never
  added), with its tag (`name:tag`), with its digest (`name@sha256:…`), and
  the digest alone, each shown under its item on one line, as far as the
  image has them. The digest is the one the reference pins, else the one
  its pods run (`kube/ImageRef.kt`); a workload's spec tells no digest.
- **The terminal** has its own selection, from its emulator: a long press
  on the grid selects, and nothing in its header or its keys row does.

### Scan, not read

The people who open Lookout know the cluster's words and look for one of
them. An eye finds a name in a column or a chip sooner than in a sentence.
This is a leaning, not a ban: between a row nobody can decode and a few
clear words, the words win.

- **What a person looks for or compares stands on its own first**: a name,
  a kind, a value, a count, a state is a field (a label and its value), a
  chip that opens what it names, or a row, in the API's words
  (`reclaimPolicy: Delete`, `replicas` `integer`), in Mono.
- **Several of a thing are rows**, each with its own state, not a list
  between commas.
- **A short sentence says why, what follows, or what to do.** It may name
  one thing: "Deleting `web` stops 3 pods" is right.
- **To rework**: a line that packs several values, a name in the middle of
  a paragraph, a sentence that only repeats a field.
- **No riddle.** A bare `selfHeal` keeps its few words, "live edits get
  reverted".

An item of Now is the model of a row: its name, its kind and namespace
(`whereOf`, `ui/now/NowWhere.kt`), then what is wrong, each on its own line
and always in that order. The kind is gray and what is wrong in the first
text color, so the two do not run together. A compact row keeps the name and the state.

The first run, the help to sign in, the warning before a dangerous change
and the sentence of a failed read (see "Color", rule 6) stay in words: a
wrong guess there costs more than a line to read. TalkBack hears a whole
phrase for each row or field, the label with its value.

A new screen follows this from its first version. An existing one is
brought to it as a whole when it is reworked, never one text at a time.

### Words

Every word a person reads comes from `res/values/strings.xml`, so a text
is found, reviewed and one day translated in one place. Code outside the
UI (`kube/`, `talos/`, `integrations/`, `data/`, view models) returns text
as data, a `Txt` (`text/Txt.kt`: a string id with its arguments, a plural,
or `raw` for what the cluster said), and a composable puts it in words
with `Txt.text()`. `TxtGuardTest` and `StringsTest` hold the rule;
`AGENTS.md` has the details for code.

- **Say it once, in ordinary English.** "No events match", not "The
  events listed carry none".
- **No sentence that explains the app to its user**, how it is built, or
  what it does not do. A caption says a consequence a person has to know
  ("Stored encrypted on this device."), never a mechanism.
- **"This device", never "phone".** Lookout runs on phones, tablets and
  foldables, and its copy has one word for the one it runs on: "this
  device" ("This device is offline"), "the device" where the sentence
  already points at it ("Deletes this context from the device"). "Phone"
  is said only of a real phone apart from this device; `StringsTest`
  keeps the word out of `strings.xml` and names in its allow-list the
  strings that keep it (none yet).
- **No hint that repeats its control.** A field named "Image" needs no
  "The image one container runs" under it.
- **No paragraph on a sheet**: one consequence line, the rest behind
  `Details`.
- **No tour.** The first run (`ui/onboarding/`) is what stands between an
  install and a cluster. A welcome says what Lookout does, once, with a
  picture of Now and the two ways in: a cluster or the demo. Then where the
  kubeconfig comes from; the clusters found in it, ticked, each with its
  name and color behind a pencil, and one read-only switch for all of them;
  the clusters added, the one in use tried, with a talosconfig, the app
  lock and automatic updates under "Optional". What is unticked is not
  stored, credentials included. A cluster that cannot open says why in its
  row and cannot be ticked. A screen explains itself by what is on it.
- **The cluster's own words stay raw**: a reason, a message, a condition,
  a kind are shown as the cluster wrote them, in mono when they are a name
  or a value. People search for those words.
- **A confirmation says the result**, in a few words ("Cache cleared").
