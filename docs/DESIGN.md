# Tallyproof design direction (Dec 2026)

Looked at: Linear, Vercel, Raycast, GitHub, Render, and 2026 landing-page trend roundups (saasframe, webflow).
What the best product sites share right now: dark-first with a real light mode, near-black (not pure black)
backgrounds, hairline borders instead of shadows, one bright accent used rarely, huge tight headlines, mono type
for labels and numbers, pill buttons, bento grids, a real product preview in the first screen, and small motion
that shows what the product does (not decoration).

**Idea:** "receipts for your numbers". The page itself looks like a report being checked: figures get a green tick
or a red strike, and the proof gets a signed stamp.

- **Colour:** near-black `#08090a`, surfaces `#0f1012` / `#16171a`, hairlines at 8% white. One accent: electric lime
  `#c6f34f` (the "proven" colour), with a soft violet glow `#8b7cff` behind the hero. Matches mint `#4ade80`,
  wrong coral `#ff6b5e`, couldn't check grey. Light mode: warm off-white `#fafaf9`, the same accent as a fill.
  Follows the device setting, with a toggle in the header.
- **Type:** Inter / Geist if installed, else the system font; headlines 56 to 76px, weight 650, letter spacing
  -0.045em. Mono (Geist Mono / JetBrains Mono / system mono) for eyebrows, figures, hashes and commands.
- **Layout:** sticky blurred top bar; hero with an inline email form and a live-looking check card; bento grid of 6
  features; 3 numbered steps; one closing call to action. App: stat cards, drop zones for files, figure cards
  sorted wrong first. Proof page: a big verdict with a match ring and a signed stamp.
- **Shape:** 14px cards, 999px pills, 10px inputs, 1px borders, no drop shadows in dark mode.
- **Motion:** content rises in on load (staggered), a scan line passes over the hero card, buttons lift 1px on
  hover. All motion stops when the device asks for reduced motion.
- **Rules kept:** no outside fonts, scripts or images (the security policy allows only this site's own files), no
  inline styles or scripts, all text added as text (never HTML), works without the AI.
