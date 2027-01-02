Your account is set up in **Profile**, from your account menu at the top right, across 11 tabs: **Personal information**, **Security**, **Preferences** (including **AI** settings and **Inbox watcher**), **Notifications**, **Offer feed**, **Emails**, **Billing**, **Public profile**, **Network**, **Privacy** and **Account**. This article covers sign-in and security, notifications and emails, developer tools, your data and how the app looks.

## Sign in and secure your account

Depending on your instance, you sign in with your email and password, or with **Continue with SSO**. A password has at least 8 characters.

To change your password:

1. Open **Profile → Security**.
2. Click **Change password**, enter the **Current password**, then the **New password** twice.

A new password signs out every other session. Forgot it? **Forgot your password?** on the login page emails you a link to choose a new one; it works for an hour. When you create an account, open the link we email you to confirm your address before you sign in.

### Turn on two-factor authentication

1. In **Profile → Security**, under **Two-factor authentication**, click **Enable**.
2. Add the secret shown to your authenticator app.
3. Enter the 6-digit **Verification code**, then **Verify & activate**.

Each time you sign in, your app gives you the code asked for. Indezy also generates **8 one-time recovery codes** (shown once during setup): save them somewhere safe in case you lose your device—each unused code works at sign-in, when disabling 2FA, or when deleting your account. To obtain a fresh set, disable and re-enable two-factor authentication.

## Sessions and account activity

**Where you're signed in**, in **Profile → Security**, lists each browser or app signed in: its system, how it signed in and when it was last active. **This browser** marks the one you are using.

- **Sign out** ends one session.
- **Sign out everywhere else** ends all the others.

A page open when its session ends (signed out from another device, or expired) tells you, and opens the login page: once you sign in again, you are back on that page.

**Account activity** lists sign-ins (and refused ones), sign-outs, password and two-factor changes, exports and imports, and administrator actions, over 12 months.

> **Tip:** a session you don't recognize? Sign it out, then change your password.

## Notifications and emails

**Profile → Notifications** holds switches saved at once:

- **Weekly digest**: **Email me a weekly digest**, every Monday morning, off by default. Pick its sections under **What the digest gives** (see [Dashboard](/help/dashboard)).
- **Booked calls**: **Email me each call booked** (see [Calendar](/help/calendar)).
- **Network messages**: **Email me the messages unread for an hour**. One email, at most every three hours, without the messages' text.
- **New offers**: **Count new offers next to Offers in the menu**.
- **Notifications on this device**: turn on **Web Push** browser notifications (up to 10 devices per account) for instant alerts across all 8 categories: network activity, messages, interviews, follow-ups, matching offers, booked calls, activity reports, and invoices.

Reminders of interviews, follow-ups and opportunities gone quiet always show on the dashboard. Each saved search sets its own emails (see [Offers](/help/offers)). Network notifications can be configured kind by kind directly here in **Profile → Notifications** as well as in **Profile → Network** (see [Network](/help/network)). Every email has a one-click unsubscribe link.

## Privacy: all your consents

**Profile → Privacy** gathers in one place everything you agree to or refuse.

- The switches save at once: on the network, **Suggestions by my contacts**, **Suggestions by the same ESNs**, **Private card**, **Share my rates with the benchmark** (off by default), **Count my records in the ESN scorecards**, **Browse privately**, **Receive message requests**, **Read receipts**, **Typing indicator** and **Online presence**; for emails, **Weekly digest**, **Unread messages by email** and **Booked calls**.
- The settings that live in a larger form (what your card shows, each network notification, the digest's sections, saved search emails, automatic archiving, contact anonymization, the public profile, exporting and deleting the account) each have a **Change** button that opens their tab.

**Suggestions by my contacts** is on by default: you are suggested to members who have your address in their contacts, and members among your contacts are suggested to you. Off on either side, no suggestion by contacts between you.

## API tokens

A token lets a script, a spreadsheet or an automation service **read** your workspace. It never changes anything and cannot reach your account settings.

1. Open **Profile → Security → API tokens**.
2. Enter the **Token name** and choose **Expires after** (30, 90 or 365 days, or **Never**).
3. Under **It reads**, narrow it if you like across up to 10 scopes: **Opportunities and interviews**, **Activity reports and purchase orders**, **Clients, contacts and sources**, **Invoices**, **Compliance documents**, **Offers**, **Bookings & availability page**, **Email & pipeline templates**, **Profile, career & CVs (read-only)**, and **Browser extension (autofill & CV)**. With nothing ticked, it reads **The whole workspace**.
4. Click **Create token**, then **Copy token**: it won't be shown again.

An account holds 10 tokens at most. **Revoke** cuts access at once.

## Webhooks

A webhook tells your tools (Zapier, Make, n8n, a script) about up to 15 workspace events: an opportunity created or moved, an activity report submitted, approved or rejected, an invoice issued, paid or overdue, a credit note issued, a quote sent, accepted or declined, a call booked or cancelled, and a testimonial received.

1. Open **Profile → Security → Webhooks**.
2. Enter the **HTTPS address** and tick the **Events**.
3. Click **Add the webhook**, then **Copy the secret**: it signs each delivery and is shown only once.

**Send a test** checks it arrives (ten tests an hour at most per webhook); **Latest deliveries** shows the last 20. A delivery that fails is tried again several times; after 20 failures in a row the webhook turns off until you click **Turn on**. A workspace has 5 webhooks at most.

## Fill in your profile from your CV or LinkedIn

**Profile → Personal information → Import my profile** reads your CV (PDF, Word .docx or .doc, or OpenDocument, 10 MB at most, scanned for viruses and read by AI) or LinkedIn's archive of your data (scanned for viruses and read without AI) into your profile's fields: name, phone, city, position, company, presentation, links, languages, skills with their years (and the level your CV states), and certifications. The file is not kept.

To get LinkedIn's archive: on LinkedIn, **Settings & Privacy → Data privacy → Get a copy of your data**; LinkedIn emails you a ZIP, usually within a day. Quicker, your profile's PDF: on your own LinkedIn profile, **More → Save to PDF**. It is read without AI too, but lists only your three top skills and your certifications without their dates.

1. Click **Choose my CV** or **Choose my LinkedIn archive or PDF**. With a CV kept in your profile, **Read my kept CV again** reads that one, to pick up a position, a school or a certification your profile still lacks.
2. Tick what to take: each field found shows what your profile holds now; the empty ones are ticked. Skills and languages your profile lacks are added, none removed. A skill your profile already names, under another spelling ("spring-boot" for "Spring Boot") or a known alias ("JS" for JavaScript), is listed as already there, and a language your profile does not offer as left out. A profile names 50 skills at most: when more are found than it has room for, choose which to add.
3. Click **Fill in the form**, check it, then **Save**: nothing is saved before, except the certifications you ticked.

Certifications go to **Trainings and certifications** on the [Documents](/help/documents) page, with their issuer, the date obtained and the expiry; one your trainings already name is marked **Already in your trainings** and not added again. Positions and schools go to **Past positions** and **Education** under your personal information, kept off your public profile until you show them; one your profile holds already is marked **Already in your profile**. Importing again months later so ticks only what is new.

Tick **Keep … as my profile's CV** to keep the file read: it then waits under **My CV** in your personal information, to download and attach to your applications. **Keep a CV** there keeps one without importing it, and **Replace** or **Delete** changes it; it is checked for viruses first.

When the CV kept is a Word file (.docx), **Translate my Word CV (AI)** under **My CV** translates it into English or French in its own layout, titles and lists too: your name, contact details, clients and employers never reach the AI and stay as they are. Keep, edit or leave out each paragraph, then download the translated file; the CV kept stays as it is.

A scanned CV without text cannot be read. Reading a CV uses your monthly AI allowance, or your own key; LinkedIn's archive does not. When AI is not available, your CV is read by its headings (Profile, Skills, Experience, Education, Languages, Certifications) instead: check what it found, as a CV in columns or tables reads better with AI.

## Export and import your data

- **Profile → Account → Export my data** downloads all your data as JSON.
- **Profile → Account → Import data** brings an Indezy export (20 MB at most, scanned for viruses) into your workspace; profile avatars (512 KB at most) are scanned for viruses as well.

To import:

1. Click **Choose an export file**.
2. Read the preview: each record is new, already here or left out (with the reason).
3. Click **Import**: nothing is saved before.

The import restores all 32 structured workspace sections: profile & billing identity, sources, clients and ESNs, contacts, exchanges and relations, seasons, opportunities with their steps, journal notes, referrals, activity reports, purchase orders, invoices, quotes, expenses, recurring expenses, unavailability periods, experiences, education, trainings, testimonials, CV profiles, saved searches, email & pipeline templates, simulator scenarios, forfait milestones, time entries, subcontractors, mission logs, and transition plans. Importing the same file twice adds nothing. Binary attachments and offers are not imported.

## Storage quota

**Profile → Account → Storage usage** shows how much of your workspace's **500 MB** file quota is used across project attachments, compliance documents, expense receipts, profile CV, billing templates/logos/fonts/letterheads/terms, network files, and support attachments. Removing old attachments or receipts frees space immediately; uploads that would exceed the quota are refused until space is freed.

## Delete your account

1. Open **Profile → Account**.
2. Click **Delete my account**.
3. Type your email to confirm, enter your **Current password** (for local password accounts), and provide a 6-digit authenticator code or unused recovery code if two-factor authentication is enabled.

At once, you are signed out everywhere, your API tokens are revoked, nobody can sign in, and your card, posts and public page are hidden. An email tells you the deletion date. For 30 days, signing in offers **Restore my account**, which brings it back as it was. After that, everything is deleted for good. Messages you sent stay with the members you wrote to, from a **Former member**.

> **Tip:** export your data before deleting your account if you want to keep it.

## Language and theme

- Change the language (French or English) on this browser with the globe icon in the top bar, or save your account's default language in **Profile → Preferences → Language**.
- Set the theme in **Profile → Preferences → Theme**: **Light**, **Dark** or **Auto**, then **Save**. The moon or sun icon in the top bar switches between light and dark.

## Use Indezy offline

On the production instance, Indezy installs as a web app. Without a connection, it shows what it last loaded of your workspace's main pages, kept seven days, and a banner tells you so. Changes need a connection. Downloads, exports, your sessions and tokens are never kept, and signing out forgets everything.
