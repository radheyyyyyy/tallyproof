# Tickfig (formerly Tallyproof) design direction, second pass (31 Dec 2026, updated after Radhey's review)

Made with Anthropic's frontend-design skill (anthropics/skills, skills/frontend-design) after studying 19 product
sites in a browser: Linear, Stripe, Vercel, Raycast, Framer, Spline, Resend, Clerk, Supabase, Render, Ramp, Mercury,
DataSnipper, GitHub, Arc, Attio, Cursor, PostHog, Pitch.

What the best of them share: lots of space, one hero object that does the talking (Stripe's ribbon, Render's 3D
landscape, Mercury's scene), a quiet nav with one clear action, and finance products (Stripe, Ramp, Mercury, Clerk)
mostly on light backgrounds, which reads as trustworthy.

The first pass was dark with a neon-lime accent, mono labels and ALL-CAPS eyebrows: the skill names exactly these as
the commonest "generated" look, so this pass starts from the subject instead.

**Subject:** checking the figures in a report against the spreadsheet. **Audience:** analysts, finance teams,
consultants who send numbers to other people. **Job:** catch wrong figures before the reader does, then prove it.

**Idea: the auditor's sheet.** Auditors mark up a report with tick marks in the margin and a red pencil. The page
uses that vernacular: paper, ink, ticks, crosses, a red margin line, a stamped seal.

- **Colour:** mist `#F4F7FA` page, paper `#FFFFFF`, ink navy `#0B1F3A`, slate `#4A5B72`, tick green `#0E9F6E`,
  pencil red `#D92D3A`, seal navy `#14325E`. Green and red only ever mean "agrees" and "doesn't". Dark mode: navy
  night `#0A1422`, same meanings.
- **Type:** Mona Sans (GitHub's open-licence font) for the interface and headlines; Fraunces only for report text
  being checked, so it reads like a document. Both served from this site.
- **Logo:** "the traced t", a small t whose tail runs on to the cell the figure came from (ink stroke, green cell).
  Drawn with the logo-design skill (kaankiziltug/logo-design-skill, MIT) and tested at 16 px and in one colour.
- **Layout:** left-aligned. First screen: the headline is the product's own example ("Your report says 46.1%. The
  spreadsheet says 41.8%.") beside a 3D ledger. Then one marked-up report page with a legend, a four-step trace of
  who does the maths, the proof card, privacy, and a dark closing block.
- **The one bold thing:** a 3D scene of a report figure on a card, a line tracing down into glossy cells, the source
  cells lighting up and the card turning to what the sheet says. Made with the Three.js Skills guides
  (CloudAI-X/threejs-skills, MIT): physical materials, studio reflections, one instanced draw for the cells. three.js, bundled and minified, loaded after the page has drawn, paused when off screen, still
  when the device asks for less motion, and a flat picture when there's no WebGL.
- **Kept out on purpose:** mono labels, ALL-CAPS eyebrows, middle-dot strings, arrows on buttons, gradient washes,
  identical card grids, fade-up on every section (one entrance in the first screen only).

## The signed-in app (batch 1, 31 Dec 2026)

Studied the dashboards of Linear, Vercel, Stripe, Mercury, Ramp, PostHog, Supabase and Attio, and used two skills
(both MIT, read before installing): UI/UX Pro Max (nextlevelbuilder/ui-ux-pro-max-skill) suggested the shape "app
shell with a status strip, a list and a detail panel"; Vercel's Web Interface Guidelines were the checklist for the
finished pages. Its suggested dark look and Fira fonts were not used, to keep the approved auditor's-sheet design.

- **Dashboard:** this month's totals in one ruled strip (checks run, figures checked, wrong found, match rate), then
  the new-check box beside the recent checks. Running checks show their step, a bar and seconds left; finished ones
  a small green/red/grey bar. Filters: all, has wrong figures, running. An empty list teaches the three steps.
- **One check:** live steps while it runs (waiting, reading, finding, checking) with seconds left and "email me when
  it's ready". Then the figure list on the left (wrong first, filter tabs) and the chosen figure on the right: what
  the report says against what the sheets give, the sentence, how it was checked as lettered steps, the rows it used
  (the used column picked out), and a drop-down editor to change it, with JSON kept as an advanced option.
- **Email when ready:** holds only the file name, the counts and a link into the signed-in app, at most one per check
  and at most 40 a day in all, so sign-in emails keep most of Brevo's free 300.

## Batch 2 (31 Dec 2026)

- **Suggested fix:** each wrong figure gets the sheets' number written in the figure's own style (₹ and lakh,
  commas, decimals, %), inside its sentence, with a copy button; the whole corrected report downloads as text.
- **Likely cause:** a nearby recipe that gives the written number (wrong row, missing filter, average for total,
  points for percent, Total row counted twice), or a slip in the digits (swapped, one wrong, a factor of 1,000, a
  lakh or 100, the sign, rounding).
- **Review and history:** tick each figure as reviewed with a note; every change to a check is logged.
- **Strictness:** exact to the digits written (default), within 0.5% or within 2%, at upload or afterwards.
- **Downloads:** marked-up PDF (DejaVu Sans bundled, so ₹ prints), Excel with Figures and Summary sheets, CSV with
  formula-looking cells made plain text.
- **New version:** upload a newer report against the same spreadsheets; the page shows fixed, still wrong and new.

## Ease-of-use pass (10 fixes, Dec 31)

Found by walking the landing page, sign-in, dashboard and check page on desktop and phone width, scored against
Nielsen's 10 rules and the Vercel web interface checklist, and compared with how Linear, Superhuman, Notion and DataSnipper
handle first use, uploads, waiting, results and errors.

1. **Sample first.** `/app.html#sample` opens a finished check of a made-up report with no account. It is served from
   `static/sample/*.json` (made by running case01 plus one sourceless sentence). Changes and downloads in the sample say
   "This is the sample…" instead of failing.
2. **Sign-in code.** Each sign-in email carries a 6-digit code beside the link. The code is stored only as a hash tied to its
   link, works once, ends with the link (15 minutes), only the newest open link's code counts, and 5 wrong tries kill the
   code and the link. Codes are limited to 20 tries per address and 10 per email in 10 minutes. Typing the 6th digit signs in;
   "Open Gmail" shows for Gmail addresses; "Send again" waits 30 seconds.
3. **One drop area.** Drop everything at once; files are sorted into Report and Sheet chips by type, each with ×, and the
   button says "Check 1 report against 2 sheets". A file of another kind is named with how to go on.
4. **Figure in 3 tabs.** What's wrong (or Result, or What to do) · How it's worked out · Rows used. The pane no longer scrolls
   inside itself.
5. **Next steps for "Can't tell yet".** A best guess with "Yes, check it", "Pick the cells myself" (opens the editor), and
   "Not a figure to check" (sets it aside; set-aside figures count in no total and show as "Set aside" in exports).
6. **Plain words.** "Can't tell yet", "How it's worked out", "How close is close enough?". The public proof page keeps
   "Couldn't check", since its reader can't act on it.
7. **Calmer toolbar.** Download menu (PDF, Excel, CSV, corrected text), Share a proof link, Upload a new version, and the
   strictness setting in its own small menu.
8. **Phone.** Under 900 px a figure opens as a full screen with Back and ↑ ↓; Escape closes it.
9. **First visit.** No empty totals or list until the first check; just the upload box and the sample link.
10. **Errors and waiting.** A failed check shows what happened, Upload again, and which files work. While a check runs it
    shows how many figures it has found so far. J and K move between figures.

## Batch 3 (Dec 31)

- **Clients and search:** a check can be filed under a client or project (80 characters, hidden characters dropped),
  renamed in Settings, and a new version keeps it. The dashboard searches report and client names (any case; % and _
  are plain characters) and filters by client. `GET /api/checks?q=&client=`, `GET /api/clients`, `POST /api/checks/{id}/client`.
- **Many reports at once:** drop up to 5 reports with their sheets. The first upload carries the sheets; the others pass
  `sameSheetsAs` and are checked against the same stored copy, each as its own report. Up to 5 checks may wait per person.
- **WhatsApp:** each live proof link has a WhatsApp button (wa.me with a plain message) and, where the phone offers it, the
  phone's own Share sheet; the public proof page has one too. Only the link and the counts go in the message.
- **Next month's report:** "Next month's report" on each finished check opens the new-version form. Figures set by hand,
  and numbers set aside, keep that setting in the new version when they sit in the same place in the sentence (numbers and
  month names ignored), even though their values changed.
- **Biggest mistakes first:** each wrong figure carries `offBy`, how far it is from the sheets in percent; the list, the
  PDF and the first figure opened put the biggest first. The CSV and Excel files have an "Off by (%)" column.

## Renamed to Tickfig, and search basics (Dec 31)

- Everything people see says Tickfig: pages, emails, the PDF, downloads, the proof page. Code names stay `tallyproof`.
- The traced "t" with the green cell still fits (t for Tickfig, the green cell for a ticked figure), so it stays.
  New: `brand/og.png` (1200×630 share card) and `brand/icon-180.png` (phone home-screen icon).
- Search: home page title, description, canonical link, Open Graph and Twitter card, SoftwareApplication structured
  data; `/robots.txt` and `/sitemap.xml` built from the base address; the sample check at `/sample` is open to search;
  `/app.html`, `/signin.html`, `/p/*` and the API send `X-Robots-Tag: noindex`.
- Moving address: when `TALLYPROOF_BASE_URL` is an https domain of our own, GET and HEAD requests for pages at a
  `*.onrender.com` host get a 301 to the same path there. The API is not moved. See DOMAIN.md for the steps.
