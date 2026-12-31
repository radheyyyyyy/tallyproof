# Tickfig (code name tallyproof)

Tickfig checks the figures in a report (PDF, Word or text) against the spreadsheet they came from (Excel or CSV).

Renamed from Tallyproof to Tickfig on 31 Dec 2026, because the Tallyproof name was taken. Code names (Java packages, the
`tallyproof` repository, `TALLYPROOF_*` settings, the `X-Tallyproof` header) stay as they are; only what people see changed.
To move to your own domain, see [DOMAIN.md](DOMAIN.md).

An AI only finds each figure and writes a small **recipe** (which cells, which calculation). Plain Java code runs the
recipe on the real cells with exact decimals (DuckDB), then marks each figure **MATCHED**, **WRONG** (with the number the
source gives) or **NOT CHECKED**. When a figure is wrong, the code tries nearby recipes by itself (another quarter,
average instead of median, percent change instead of points) and says which one would match, so a slip in wording shows up.

Everything here is free and runs on your laptop. All test data is made up.

## Putting it online for free

See [DEPLOY.md](DEPLOY.md): Render (app), Neon (database), Cloudflare Workers AI (AI), Brevo (sign-in emails) and UptimeRobot (wake-up pings and alerts), with tests and deploys running by themselves from GitHub.

## Phase 1: the web checker (31 Dec 2026)

A website you run with one command. It has email sign-in links (no passwords), uploads, a results screen, a fix
for any figure's recipe, a free tier of 10 checks a month, and signed proof links that anyone can open.

### Run it on your Windows laptop

```
java -jar dist\tallyproof-web.jar
```
Then open http://localhost:8080 in your browser. Sign in with any email address. With no mail server set up, the
sign-in link is printed in the Command Prompt window where the app runs: copy it into the browser. Stop the app
with Ctrl+C. Everything it keeps is in the `tallyproof-data` folder next to where you started it (the database,
the signing key and the file-encryption key). Keep that folder private.

### What it does

- **Sign-in:** an emailed link that works once and lasts 15 minutes. Only hashes of links and sessions are stored.
- **Uploads:** a report (.pdf, .docx, .txt, .md) and 1 to 5 sheets (.xlsx, .csv), up to 10 MB each. Checks run in the
  background, 2 at a time, and each person can have at most 2 waiting.
- **Results:** every figure with Matches, Wrong (with the source's number) or Couldn't check, the sentence it sits in,
  the recipe in plain words and the cells used. Wrong figures come first.
- **Fix a figure:** change its recipe and re-run just that figure. This works while the files are kept.
- **Files:** kept encrypted (AES-256) for 24 hours so fixes work, then deleted. There's also a "Delete my files now" button.
- **Free tier:** 10 checks a month per account. Failed checks don't count.
- **Proof links:** each link freezes the results, with the numbers shown or hidden, and signs them with the server's
  Ed25519 key. The public page shows every figure and has a box where a reader can drop their own copy of a file:
  the browser works out its fingerprint and says whether it's the same file that was checked. The file never leaves
  their computer. Links expire after 90 days, and the owner can turn one off. Anyone can check a downloaded proof
  offline: `java -jar dist\tallyproof.jar verify tallyproof-proof.json --key <the key at /api/proof-key>`.
- **Safety:** every change needs a custom request header, so other sites can't post forms here. Sign-in cookies are
  HttpOnly and SameSite. Pages are served with a strict Content-Security-Policy. Requests are rate-limited per address
  and sign-in emails per address and per email. The sheet database can't read files or reach the internet.

### Settings

Set them as options (`java -jar dist\tallyproof-web.jar --tallyproof.free-checks-per-month=20`) or as environment
variables (`set TALLYPROOF_BASE_URL=https://...`). The main ones are in `web/src/main/resources/application.properties`:
- `tallyproof.base-url`: the address people open. It's used in sign-in and proof links.
- `tallyproof.ai-url`, `tallyproof.ai-model`, `tallyproof.ai-key`: leave them empty to use the no-AI rules. Set them
  to use an AI, for example a local Ollama at `http://localhost:11434/v1`. If the AI can't be reached, the check falls back to the rules and says so.
- `spring.mail.host`, `spring.mail.username`, `spring.mail.password`: set these to send real sign-in emails.
- `--spring.profiles.active=postgres` with `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD`: use PostgreSQL on a server instead of the built-in file database.

### Tested here

- `web/test/e2e.sh`: 30 checks of the whole flow against the running app, all passing. It covers sign-in,
  single-use links, the PDF and Word reports, two CSVs, matching the Phase 0 engine's results, fixing a recipe, proof links
  with numbers shown or hidden, offline signature checks, spotting an edited proof, one person not seeing another's
  checks, turning links off, deleting files, encryption on disk, the 10-a-month limit and signing out.
- `web/test/pages-smoke.mjs`: loads the real pages in a simulated browser (jsdom) and checks that the home page,
  checks list, results screen and public proof page draw, with no script errors. All passing.
- The signing key survives a restart, so proof links stay valid.

Since then, the flow test also passes on PostgreSQL (32 of 32) with the app held to 512 MB, and the Docker image ran checks in a container limited to 0.1 CPU and 512 MB like Render's free plan.

Not tested yet: the pages in a real browser (none was available here), real email sending through Brevo, the Docker build on Render (the build stage couldn't reach Maven here; the run stage was tested), and Workers AI.

## Phase 0 result (31 Dec 2026)

50 made-up reports, 496 figures, 169 of them planted wrong on purpose (wrong period, average instead of median,
swapped digits, rose instead of fell, just past rounding, and more). Pass bar from the plan: catch 9 in 10,
false alarms under 1 in 20, couldn't check under 1 in 5.

| Test set | Recipe writer | Caught | False alarms | Couldn't check | Gate |
|---|---|---|---|---|---|
| Tidy wording | Blind AI | 169/169 (100%) | 0/327 | 0/496 | Pass |
| Reworded, natural wording | Blind AI | 169/169 (100%)* | 0/327 | 0/496 | Pass |
| Tidy wording | Rules, no AI | 169/169 (100%) | 0/327 | 0/496 | Pass (rules were written for this wording) |
| Reworded, natural wording | Rules, no AI | 148/169 (87.6%) | 76/327 (23.2%) | 59/496 (11.9%) | Fail |

\* First run 166/169: the code missed 3 rise-or-fall words ("slumped", "2.8% higher than", "0.9 points lower").
That was fixed in the code's word list and the run repeated.

"Blind AI" means a strong AI (Claude, run as a sealed-off helper) that saw only the prompt, the sheet map and the
sentences, never the spreadsheets' cells or the answer keys. Its recipe files are in `tests/*/ai-recipes/`.

What this does and doesn't prove: the recipe-plus-code idea works when the AI writes good recipes, and the maths,
rounding and nearby search are solid. It does not yet prove that a **free** model (a small one on your laptop, or a free
hosted plan) writes recipes as well, and these reports are cleaner than real ones (no tables inside PDFs, no
footnotes, one source file per report).

## What you need on Windows

- Java 21 (for example Eclipse Temurin 21, free). Check with `java -version`.
- Maven, only if you want to rebuild from source. The ready-made jar is in `dist\tallyproof.jar`.

Open Command Prompt in this folder. For the euro sign to show properly, run `chcp 65001` first.

## Commands

```
java -jar dist\tallyproof.jar
```
shows the help.

Check one report against its spreadsheet with the no-AI rules:
```
java -jar dist\tallyproof.jar check tests\tidy\cases\case01\report.txt tests\tidy\cases\case01\source.xlsx
```

Check it with recipes an AI wrote earlier:
```
java -jar dist\tallyproof.jar check tests\tidy\cases\case01\report.txt tests\tidy\cases\case01\source.xlsx --writer file:tests\tidy\ai-recipes\case01.json --json result.json
```

Re-run the pass-or-stop test:
```
java -jar dist\tallyproof.jar test tests\reworded --writer files:tests\reworded\ai-recipes
java -jar dist\tallyproof.jar test tests\reworded
```
Scores and a line for every figure go to `tests\<set>\results\`.

Make a fresh test set (new made-up data, new planted mistakes):
```
java -jar dist\tallyproof.jar gen mytests --n 50 --seed 11
```

See exactly what the AI is sent (instructions, sheet map, numbered sentences; never the whole sheet):
```
java -jar dist\tallyproof.jar prompt tests\tidy\cases\case01\report.txt tests\tidy\cases\case01\source.xlsx
```

## Using a free AI on your own laptop (optional)

The AI step talks to any OpenAI-compatible address. With Ollama or LM Studio installed and a model downloaded:
```
set TP_LLM_URL=http://localhost:11434/v1
set TP_LLM_MODEL=qwen2.5:7b
java -jar dist\tallyproof.jar test tests\reworded --writer llm
```
Use whatever model name you have. Nothing leaves your laptop this way. A hosted service works the same with
`TP_LLM_URL`, `TP_LLM_MODEL` and `TP_LLM_KEY`, but free hosted plans may keep what you send, so use them only on
made-up files. This path was tested only against a fake local server here, not a real model.

## Rebuild from source

```
mvn install
```
The command-line engine lands in `engine\target\tallyproof-engine-0.1.0-cli.jar` and the web app in `web\target\tallyproof-web.jar`.
The ready-made copies are in `dist`.

## How the code is laid out

`engine/` is the checking engine (meant to be the open-source part). `web/` is the website around it.
Inside `engine/src/main/java/com/tallyproof/`:

- `io/ReportReader` reads .txt, .md, .docx, .pdf. `io/SheetStore` loads .xlsx and .csv sheets into an in-memory DuckDB
  with file access switched off, and makes the short sheet map.
- `engine/FigureFinder` finds numbers and reads their unit, scale (k, M, million, lakh, crore), rounding and rise/fall words.
- `recipe/RecipeRunner` runs recipes. Only a fixed list of operations is allowed (sum, avg, median, min, max, count,
  count_distinct, value, ratio, share, pct_change, pp_change, diff, add, cagr). Table and column names are checked
  against the sheets and every value is passed as a query parameter, so text hidden in a file can't become a command.
- `engine/Checker` compares with rounding allowed, runs the nearby search and gives the verdict.
- `writer/` holds the pluggable AI step: `RuleWriter` (no AI), `FileWriter` (recipes from a JSON file), `LlmWriter`
  (any OpenAI-compatible AI), and `Prompt` (the instructions the AI gets).
- `testkit/` makes the test sets and scores them. True values are worked out separately from the engine.

Inside `web/src/main/java/com/tallyproof/web/`: `api/Guard` (headers, rate limits, sign-in check), `api/Api` (all
endpoints), `service/AuthService` (sign-in links and sessions), `service/CheckService` (uploads, background checks,
fixes, 24-hour deletion), `service/Vault` (file encryption), `service/ProofService` (signed proof records), `model/`
(database tables). The pages are plain HTML and JavaScript in `web/src/main/resources/static/`.
