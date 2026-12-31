# Put Tallyproof online for free

Everything here uses free plans. As of 31 Dec 2026, none of these providers' pages asked for a card for their free plan
(Render's page doesn't mention one, Brevo's says none is needed; check each sign-up page yourself). You make each account
yourself; nothing here was signed up for on your behalf.

## What runs where

| Part | Free home | Free limits that matter |
| --- | --- | --- |
| Website, API and checker | Render, free web service (Docker) | 0.1 CPU, 512 MB, 750 hours a month, sleeps after 15 minutes without visits |
| Database | Neon, free Postgres | 1 GB, 100 compute-hours a month, sleeps after 5 minutes idle |
| AI that writes recipes | Cloudflare Workers AI, free | 10,000 neurons a day (about 75 checks, my estimate); Cloudflare says it doesn't train on customer content |
| Sign-in emails | Brevo, free | 300 emails a day |
| Wake-up pings and alerts | UptimeRobot, free | checks every 5 minutes, emails you when the site is down |
| Code and automatic tests | GitHub, private repository | Actions minutes on private repositories are limited; one test run takes a few minutes |

Measured here, in a container limited like Render's free plan (0.1 CPU, 512 MB): the app starts in about 100 seconds,
the first check takes about 23 seconds and later ones about 6, and it uses about 230 MB.

How it looks after itself:
- **Deploys:** every push to GitHub runs the tests (the Phase 0 accuracy gate and the 32-step flow test on PostgreSQL). Render deploys only if they pass.
- **Clean-up:** uploaded files are kept encrypted in the database and deleted after 24 hours by the app itself.
- **Free database stays free:** the app keeps no idle database connections and runs its clean-up once an hour, so Neon can sleep.
- **When the AI's free daily allowance runs out:** checks carry on with the built-in rules and say so on the results screen. Those rules are weaker on natural wording.
- **Alerts:** UptimeRobot emails you if the site stops answering.

## Steps (about an hour)

### 1. Secret keys: nothing to do
Render makes `TALLYPROOF_FILES_KEY` by itself. On first start the app makes its proof-signing key and keeps it in the
database, encrypted with that files key. Never change `TALLYPROOF_FILES_KEY` later: every proof link and kept file depends on it.

### 2. GitHub: a private repository
Create a **private** repository (for example `tallyproof`) and push the contents of this `tallyproof` folder to it.
The `.gitignore` already leaves out the big `dist` jars and any local data.

### 3. Neon: the database
Sign up at neon.com, create a project (pick the region closest to your users, and remember it), and copy the
**connection string**. It looks like `postgresql://user:password@...neon.tech/neondb?sslmode=require`.

### 4. Cloudflare: the AI
Sign up at cloudflare.com (free plan). Copy your **Account ID** (on the account's overview page) and create an
**API token** that is allowed to use Workers AI. The AI address is
`https://api.cloudflare.com/client/v4/accounts/<your account id>/ai/v1`.

### 5. Brevo: sign-in emails
Sign up at brevo.com (free plan). Add and verify a **sender** email address. Then create an **API key**.
Render's free plan blocks normal mail ports, so the app sends through Brevo's web API instead.

### 6. Render: the app
Sign up at render.com with your GitHub account. Choose **New > Blueprint**, pick your repository, and Render reads
`render.yaml`. Pick the same region as Neon. Fill in the settings it asks for:

| Setting | Value |
| --- | --- |
| `TALLYPROOF_BASE_URL` | the address Render gives the service, for example `https://tallyproof.onrender.com` (add it after the first deploy if you don't know it yet, then redeploy) |
| `DATABASE_URL` | the Neon connection string from step 3 |
| `TALLYPROOF_AI_URL` | the Cloudflare AI address from step 4 |
| `TALLYPROOF_AI_KEY` | the Cloudflare API token from step 4 |
| `TALLYPROOF_BREVO_KEY` | the Brevo API key from step 5 |
| `TALLYPROOF_MAIL_FROM` | the sender address you verified in Brevo |

The first build takes several minutes. Then open the address, sign in with your email and run a check.

### 7. UptimeRobot: keep it awake and get alerts
Sign up at uptimerobot.com (free). Add an **HTTP monitor** for `https://<your address>/api/health` every 5 minutes,
with alerts to your email. This keeps the free service from sleeping. That uses about 744 of Render's 750 free hours a
month, so keep only this one free service on Render. Without the monitor the site still works, but the first visit
after 15 quiet minutes waits about 2 minutes.

## Before real users' files
- Try the AI first: run the Phase 0 test with Workers AI on your laptop
  (`set TP_LLM_URL=<the AI address>`, `set TP_LLM_KEY=<token>`, `set TP_LLM_MODEL=@cf/openai/gpt-oss-120b`,
  then `java -jar dist\tallyproof.jar test tests\reworded --writer llm`). It hasn't been run against Workers AI yet.
- Free plans can change their limits. The app's own limits (10 checks a month per person, 2 waiting at a time, rate limits) keep use inside them.
