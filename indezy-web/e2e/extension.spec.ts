import AxeBuilder from '@axe-core/playwright';
import { BrowserContext, Worker, chromium } from '@playwright/test';
import { expect, test } from './fixtures';
import http from 'node:http';
import { AddressInfo } from 'node:net';
import path from 'node:path';

const EXTENSION = path.resolve(__dirname, '../extension');
const BASE = 'https://indezy.test';

/** Chromium with the extension loaded, and its service worker. */
async function withExtension(): Promise<{ context: BrowserContext; worker: Worker }> {
  const executablePath = test.info().project.use.launchOptions?.executablePath;
  // The headless shell Playwright runs by default loads no extension: the full Chromium's headless mode does.
  const context = await chromium.launchPersistentContext('', { headless: true, ...(executablePath ? { executablePath } : { channel: 'chromium' }),
    args: [`--disable-extensions-except=${EXTENSION}`, `--load-extension=${EXTENSION}`] });
  const worker = context.serviceWorkers()[0] ?? await context.waitForEvent('serviceworker');
  // Indezy itself is not needed: the test checks which form the extension opens.
  await context.route(`${BASE}/**`, route => route.fulfill({ contentType: 'text/html', body: '<!doctype html><title>Indezy</title>' }));
  return { context, worker };
}

test('opens Indezy\'s form for the page or link chosen, at the address set in its options', async () => {
  const { context, worker } = await withExtension();
  try {
    const id = new URL(worker.url()).host;
    const options = await context.newPage();
    await options.goto(`chrome-extension://${id}/options.html`);
    const field = options.getByLabel('Your Indezy address');
    await expect(field).toHaveValue('https://indezy.swirlit.dev');
    await field.fill('http://indezy.test/app');
    await options.getByRole('button', { name: 'Save' }).click();
    await expect(options.getByRole('status')).toHaveText('Enter an https:// address without a path.');
    await expect(field).toHaveAttribute('aria-invalid', 'true');
    const audit = await new AxeBuilder({ page: options }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa', 'best-practice']).analyze();
    expect(audit.violations.map(violation => violation.id)).toEqual([]);
    await field.fill(`${BASE}/`);
    await options.getByRole('button', { name: 'Save' }).click();
    await expect(options.getByRole('status')).toHaveText('Saved.');
    await expect(field).toHaveValue(BASE);

    const opened = context.waitForEvent('page');
    await worker.evaluate(address => (globalThis as unknown as { openInIndezy: (url: string) => Promise<unknown> }).openInIndezy(address),
      'https://jobs.example/offer?id=7#apply');
    const form = await opened;
    await form.waitForURL(`${BASE}/projects/new?from=link&url=https%3A%2F%2Fjobs.example%2Foffer%3Fid%3D7%23apply`);

    // The browser's own pages are not offers: nothing opens.
    const pages = context.pages().length;
    expect(await worker.evaluate(() => (globalThis as unknown as { openInIndezy: (url: string) => Promise<unknown> })
      .openInIndezy('chrome://extensions'))).toBeNull();
    expect(context.pages()).toHaveLength(pages);
  } finally {
    await context.close();
  }
});

test('fills an application form with the Indezy profile read with its token, then opens Indezy\'s form for it', async () => {
  // A local Indezy answering the profile to its token, and a job board's application form.
  const form = `<!doctype html><html lang="en"><title>Apply</title><h1>Lead Angular</h1><form>
    <label for="fn">First name</label><input id="fn" name="first_name">
    <label for="ln">Last name</label><input id="ln" name="last_name">
    <input type="email" name="contact" aria-label="Your email">
    <input name="telephone" placeholder="Téléphone">
    <label for="li">LinkedIn profile</label><input id="li" name="li">
    <label for="tjm">TJM souhaité</label><input id="tjm" type="number" name="tjm">
    <label for="city">City</label><input id="city" name="city" value="Paris">
    <label for="pw">Password</label><input id="pw" type="password" name="password">
    <label for="cv">Cover letter</label><textarea id="cv" name="message"></textarea>
    <label for="resume">Your CV (PDF)</label><input id="resume" type="file" name="resume">
    <label for="other">Other documents</label><input id="other" type="file" name="attachments">
    <button>Send</button></form></html>`;
  const postings: string[] = [];
  const picked: (string | null)[] = [];
  const server = http.createServer((request, response) => {
    if (request.url === '/api/application-profile/cv-profiles') {
      const authorized = request.headers.authorization === 'Bearer idz_secret';
      response.writeHead(authorized ? 200 : 401, { 'Content-Type': 'application/json' });
      response.end(authorized ? JSON.stringify([{ id: 3, name: 'Backend', language: 'FR', isDefault: true },
        { id: 8, name: 'Front', language: 'EN', isDefault: false }]) : '[]');
      return;
    }
    if (request.url?.startsWith('/api/application-profile/cv')) {
      const query = new URL(request.url, 'http://127.0.0.1').searchParams;
      postings.push(query.get('posting') ?? '');
      picked.push(query.get('profileId'));
      response.writeHead(request.headers.authorization === 'Bearer idz_secret' ? 200 : 401,
        { 'Content-Type': 'application/pdf', 'Content-Disposition': 'attachment; filename="CV Léa Martin.pdf"; filename*=UTF-8\'\'CV%20L%C3%A9a%20Martin.pdf' });
      response.end('%PDF-1.7 CV');
      return;
    }
    if (request.url === '/api/application-profile') {
      const authorized = request.headers.authorization === 'Bearer idz_secret';
      response.writeHead(authorized ? 200 : 401, { 'Content-Type': 'application/json' });
      response.end(authorized ? JSON.stringify({ firstName: 'Léa', lastName: 'Martin', email: 'lea@example.test', phone: '06 12 34 56 78',
        city: 'Lyon', linkedin: 'https://www.linkedin.com/in/lea', targetDailyRate: 650 }) : '{}');
      return;
    }
    response.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
    response.end(request.url?.startsWith('/apply') ? form : '<!doctype html><title>Indezy</title>');
  });
  await new Promise<void>(resolve => server.listen(0, '127.0.0.1', resolve));
  const local = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
  const { context, worker } = await withExtension();
  try {
    await worker.evaluate(address => chrome.storage.sync.set({ base: address }), local);
    const board = await context.newPage();
    await board.goto(`${local}/apply`);
    const tab = await worker.evaluate(async () => (await chrome.tabs.query({ url: '*://127.0.0.1/apply*' }))[0]);
    type Fill = { fillForm: (tab: unknown) => Promise<number | null> };

    // Without a token, nothing is read and the page says how to set one.
    expect(await worker.evaluate(given => (globalThis as unknown as Fill).fillForm(given), tab)).toBeNull();
    await expect(board.getByRole('status')).toContainText('API token');
    await expect(board.locator('#fn')).toHaveValue('');

    await worker.evaluate(() => chrome.storage.local.set({ token: 'idz_secret' }));
    const opened = context.waitForEvent('page');
    expect(await worker.evaluate(given => (globalThis as unknown as Fill).fillForm(given), tab)).toBe(7);
    await expect(board.locator('#fn')).toHaveValue('Léa');
    await expect(board.locator('#ln')).toHaveValue('Martin');
    await expect(board.locator('[name=contact]')).toHaveValue('lea@example.test');
    await expect(board.locator('[name=telephone]')).toHaveValue('06 12 34 56 78');
    await expect(board.locator('#li')).toHaveValue('https://www.linkedin.com/in/lea');
    await expect(board.locator('#tjm')).toHaveValue('650');
    // What is typed already, a password and the cover letter are left as they are.
    await expect(board.locator('#city')).toHaveValue('Paris');
    await expect(board.locator('#pw')).toHaveValue('');
    await expect(board.locator('#cv')).toHaveValue('');
    // The CV kept in Indezy, in the file field asking for one only.
    expect(await board.locator('#resume').evaluate((input: HTMLInputElement) => [input.files?.[0]?.name, input.files?.[0]?.size]))
      .toEqual(['CV Léa Martin.pdf', 11]);
    expect(await board.locator('#other').evaluate((input: HTMLInputElement) => input.files?.length)).toBe(0);
    // Asked with the page's text, so that the CV profile closest to the posting comes when no CV file is kept.
    expect(postings.at(-1)).toContain('Lead Angular');
    await expect(board.getByRole('status')).toContainText('7 fields filled');
    const indezy = await opened;
    await indezy.waitForURL(url => url.origin === local && url.pathname === '/projects/new'
      && url.searchParams.get('from') === 'link' && url.searchParams.get('url') === `${local}/apply`);
    expect(new URLSearchParams(new URL(indezy.url()).hash.slice(1)).get('posting')).toContain('Lead Angular');

    expect(picked.at(-1)).toBeNull();

    // A CV profile picked in the options goes with every form instead.
    const id = new URL(worker.url()).host;
    const options = await context.newPage();
    await options.goto(`chrome-extension://${id}/options.html`);
    const choice = options.getByLabel('CV to attach to application forms');
    await expect(choice.locator('option')).toHaveText([
      'Auto: CV profile closest to the offer, else kept CV or dossier',
      'Always use my uploaded Kept CV file',
      'Backend (FR)',
      'Front (EN)'
    ]);
    await expect(choice).toHaveValue('');
    await choice.selectOption({ label: 'Front (EN)' });
    await options.getByRole('button', { name: 'Save' }).click();
    await expect(options.getByRole('status')).toHaveText('Saved and connected to Indezy.');
    await expect(choice).toHaveValue('8');
    expect(await worker.evaluate(() => chrome.storage.local.get('cvProfileId'))).toEqual({ cvProfileId: 8 });
    expect(await worker.evaluate(given => (globalThis as unknown as Fill).fillForm(given), tab)).toBe(0);
    expect(picked.at(-1)).toBe('8');
    expect(postings.at(-1)).toContain('Lead Angular');
    await options.reload();
    await expect(choice).toHaveValue('8');

    await worker.evaluate(() => chrome.storage.local.set({ token: 'idz_wrong' }));
    expect(await worker.evaluate(given => (globalThis as unknown as Fill).fillForm(given), tab)).toBeNull();
  } finally {
    await context.close();
    server.close();
  }
});
