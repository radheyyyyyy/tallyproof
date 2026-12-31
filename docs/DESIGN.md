# Tallyproof design direction, second pass (31 Dec 2026)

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
- **Type:** Fraunces (a soft serif, headlines and the sample report text) and IBM Plex Sans (interface and figures,
  tabular numbers). Option: Mona Sans (GitHub's font) throughout, previewable with `?font=mona`. All open licence,
  served from this site.
- **Layout:** left-aligned. First screen: the headline is the product's own example ("Your report says 46.1%. The
  spreadsheet says 41.8%.") beside a 3D ledger. Then one marked-up report page with a legend, a four-step trace of
  who does the maths, the proof card, privacy, and a dark closing block.
- **The one bold thing:** a 3D sheet of cells traced one by one (each lifts, gets a tick or a red cross) under a
  turning proof seal. three.js, bundled and minified, loaded after the page has drawn, paused when off screen, still
  when the device asks for less motion, and a flat picture when there's no WebGL.
- **Kept out on purpose:** mono labels, ALL-CAPS eyebrows, middle-dot strings, arrows on buttons, gradient washes,
  identical card grids, fade-up on every section (one entrance in the first screen only).
