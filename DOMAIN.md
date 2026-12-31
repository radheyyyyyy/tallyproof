# Moving Tickfig to its own domain

These are Radhey's steps: each one is in your own accounts, and buying the domain costs money. Nothing here was done for you.
Below, `tickfig.in` stands for whichever domain you buy (tickfig.in or tickfig.com). About 30 minutes, plus waiting time.

The old address, `tallyproof-f3kk.onrender.com`, keeps working the whole time. Render can't rename it (its staff say an
onrender.com name can't be changed once a service exists), so once step 4 is done the app itself forwards every page at
the old address to the same page on the new domain. Proof links and sign-in links already sent keep working.

## 1. Buy the domain (yours to pay)

- **tickfig.in:** about ₹180-200 + GST the first year at GoDaddy India (UPI works), about ₹999 + GST a year after (prices
  from a May 2026 article; check at checkout). Turn off the paid extras at checkout: privacy, email, website builder.
- **tickfig.com:** about ₹569 the first year at Hostinger India for new customers, ₹1,499 a year after (Nov 2026 article).
- Turn auto-renew off if you want to decide each year, and put a reminder a month before it ends.

## 2. Let Cloudflare run the domain's DNS (free)

1. In your Cloudflare account: **Add a domain** → `tickfig.in` → **Free** plan.
2. Cloudflare shows two name servers. At GoDaddy (or Hostinger), open the domain → **Nameservers** → **Change** →
   **I'll use my own** → paste the two Cloudflare names → Save.
3. Wait until Cloudflare says the domain is **Active** (minutes to a few hours).

## 3. Point the domain at the app on Render

1. Render → the `tallyproof` service → **Settings** → **Custom Domains** → **Add** `tickfig.in`. Render adds `www` too.
   (Render's docs list 2 custom domains on the free Hobby plan.)
2. Render shows the DNS records to add. In Cloudflare → **DNS** → **Records**, add them exactly, with the cloud set to
   **DNS only** (grey), and delete any `AAAA` record for the name.
3. Back in Render, press **Verify**. Render makes the https certificate by itself.

## 4. Tell the app its new address

Render → the service → **Environment** → set `TALLYPROOF_BASE_URL` = `https://tickfig.in` → Save (it redeploys).

From then on:
- sign-in emails, proof links and the share card use `https://tickfig.in`;
- a page opened at the old onrender.com address moves to the same page on `tickfig.in` (the API and the health check
  stay where they are, so UptimeRobot keeps working). You can change the UptimeRobot check to
  `https://tickfig.in/api/health` whenever you like.

## 5. Send email from the domain with Brevo (free, 300 a day)

1. Brevo → **Senders, domains & dedicated IPs** → **Domains** → **Add a domain** → `tickfig.in`.
2. Brevo lists the records (a `brevo-code` TXT, two DKIM records, a DMARC TXT). Choose to add them by hand and copy each
   into Cloudflare DNS, **DNS only**. Then press **Authenticate** in Brevo.
3. Brevo → **Senders** → add `no-reply@tickfig.in`, name **Tickfig**.
4. Render → **Environment**: `TALLYPROOF_MAIL_FROM` = `no-reply@tickfig.in`, and `TALLYPROOF_MAIL_FROM_NAME` = `Tickfig`
   if that setting is there.

## 6. Receive email at the domain with Cloudflare (free)

1. Cloudflare → `tickfig.in` → **Email** → **Email Routing** → **Get started**. Let it add its MX and SPF records.
2. Add a rule: `hello@tickfig.in` → your Gmail. Confirm the email Cloudflare sends to your Gmail.
3. **One SPF record only.** If Cloudflare added `v=spf1 include:_spf.mx.cloudflare.net ~all`, edit that same record to
   `v=spf1 include:_spf.mx.cloudflare.net include:spf.brevo.com ~all`. Two SPF records break both.
4. To reply as `hello@tickfig.in` from Gmail: Gmail → Settings → **Accounts** → **Send mail as** → add the address, with
   Brevo's SMTP server and an SMTP key you make in Brevo (the key is yours to copy, not to share).

## 7. Tell Google and Bing (free)

1. Google Search Console → **Add property** → **Domain** → `tickfig.in` → it gives a TXT record → add it in Cloudflare →
   **Verify**. Then **Sitemaps** → submit `https://tickfig.in/sitemap.xml`.
2. Bing Webmaster Tools → **Import from Google Search Console** (one click once Google is set up).
3. Search for "Tickfig" after a few days. The home page and `/sample` are open to search; checks, proof links and the
   sign-in page are kept out.

## 8. Check it worked

- `https://tickfig.in` opens the home page with the padlock; `https://tickfig.in/sample` shows the sample check.
- `https://tallyproof-f3kk.onrender.com/sample` moves to `https://tickfig.in/sample`.
- Sign in: the email comes from `no-reply@tickfig.in`, lands in the inbox, and its link opens `tickfig.in`.
- An email to `hello@tickfig.in` reaches your Gmail.
