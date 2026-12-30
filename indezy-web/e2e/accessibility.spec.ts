import AxeBuilder from '@axe-core/playwright';
import { Page } from '@playwright/test';
import { expect, test } from './fixtures';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';
import { settleDialog } from './helpers/dialog';
import { offer } from './helpers/offer-feed';

/** The app's main pages, each audited once its content is shown. */
const PAGES = ['/dashboard', '/projects', '/projects/42', '/projects/new', '/clients', '/clients/3',
  '/contacts', '/contacts/2', '/sources', '/calendar', '/archive', '/review', '/profile', '/offers', '/welcome', '/p/workspace-test',
  '/admin', '/invoices', '/quotes', '/expenses', '/documents', '/timeline', '/activity-reports',
  '/offers/sites', '/offers/1', '/offers/2'];

/** Wave 1–5 authenticated pages audited in their own WCAG 2.2 AA test so each test stays fast. */
const WAVE_PAGES = ['/simulators', '/cashflow', '/projects/42/interview-prep/1'];

/**
 * The WCAG 2.1 A and AA rules a page breaks, and axe's best practices (one main landmark, everything in a landmark,
 * heading levels without a gap), one line each, empty when it breaks none.
 */
async function violations(page: Page): Promise<string[]> {
  const results = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa', 'best-practice']).analyze();
  return results.violations.flatMap(violation => violation.nodes.map(node =>
    `${violation.id} (${violation.impact}): ${node.target.join(' ')}`));
}

async function settled(page: Page): Promise<void> {
  await page.waitForLoadState('networkidle');
  await expect(page.locator('mat-spinner, mat-progress-bar:not([mode="determinate"])')).toHaveCount(0);
}

for (const { language, theme, phone } of [
  { language: 'en', theme: 'light', phone: false },
  { language: 'fr', theme: 'dark', phone: true }
]) {
  test(`meets WCAG 2.1 AA on every main page (${language}, ${theme}${phone ? ', phone' : ''})`, async ({ page }) => {
    test.setTimeout(180_000);
    if (phone) {
      await page.setViewportSize({ width: 390, height: 844 });
    }
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);
    await page.route('**/api/users/preferences', route => route.fulfill({ json: {
      theme, language, inactivityDays: 14, followUpDays: 5
    } }));
    await page.route('**/api/users/capabilities', route => route.fulfill({ json: { admin: true, features: {} } }));
    await page.route('**/api/admin/overview', route => route.fulfill({ json: { accounts: 40, disabledAccounts: 2,
      signupsLast30Days: 5, featureWorkspaces: { opportunities: 30, offer_feed: 12 } } }));
    await page.route('**/api/admin/ai/spend', route => route.fulfill({ json: { enabled: false, monthTotalUsd: 0, globalCapUsd: 100,
      accountCapUsd: 10, requests: 0, byFeature: [] } }));
    await page.route('**/api/admin/accounts?*', route => route.fulfill({ json: { accounts: [
      { id: 5, email: 'alice@example.com', firstName: 'Alice', lastName: 'Martin', createdAt: '2026-09-01T10:00:00Z',
        disabledAt: '2026-10-01T10:00:00Z', deleted: false, admin: false },
      { id: 1, email: 'workspace@example.test', firstName: 'Workspace', lastName: 'Test', createdAt: '2026-01-01T10:00:00Z',
        disabledAt: null, deleted: false, admin: true }], total: 2, page: 0, size: 20 } }));
    // An offer's own page, and an expired one: its card told by a badge and a dashed outline, at full contrast.
    await page.route(/\/api\/offers\/1$/, route => route.fulfill({ json: offer(1, { description: 'Refonte complète du SI bancaire.' }) }));
    await page.route(/\/api\/offers\/2$/, route => route.fulfill({ json: offer(2, { expired: true,
      expiresAt: new Date(Date.now() - 86_400_000).toISOString(), description: 'Plateforme data.' }) }));
    await page.route('**/api/admin/features', route => route.fulfill({ json: [
      { flag: 'OFFER_FEED', enabled: true }, { flag: 'DATA_IMPORT', enabled: false }] }));

    for (const path of PAGES) {
      await page.goto(path);
      await settled(page);
      if (path === '/offers/2') {
        // The expired offer itself was audited, not the page saying an offer is gone.
        await expect(page.locator('[data-offer-expired]')).toBeVisible();
      }
      expect(await violations(page), path).toEqual([]);
      // Spoken in the language shown (WCAG 3.1.1): the page does not stay marked French in English.
      await expect(page.locator('html'), path).toHaveAttribute('lang', language);
      if (phone) {
        // Nothing wider than the phone: the page never scrolls sideways.
        expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth), `${path} overflows`).toBeLessThanOrEqual(0);
      }
    }

    for (const tab of language === 'en' ? ['Accounts', 'Features'] : ['Comptes', 'Fonctionnalités']) {
      await page.goto('/admin');
      await page.getByRole('tab', { name: tab }).click();
      await settled(page);
      await expect(page.locator('[data-account], [data-feature]').first()).toBeVisible();
      expect(await violations(page), `admin ${tab}`).toEqual([]);
    }

    await page.goto('/dashboard');
    await page.getByRole('radio', { name: /Kanban/ }).click();
    await expect(page.locator('app-kanban-board .kanban-column').first()).toBeVisible();
    // On a phone the tap shows the radio's tooltip: measured once it has faded in.
    await settled(page);
    expect(await violations(page), 'kanban board').toEqual([]);

    await page.getByRole('button', { name: language === 'en' ? 'Search everything' : 'Tout rechercher' }).click();
    await expect(page.getByRole('dialog')).toBeVisible();
    // Measured once it has faded in: halfway, its text is half transparent.
    await settleDialog(page);
    expect(await violations(page), 'search dialog').toEqual([]);
  });
}

test('says which language is chosen in its menu, each named in its own language (WCAG 3.1.2, 4.1.2)', async ({ page }) => {
  await mockWorkspaceSession(page, 'en');
  await mockWorkspaceData(page, 'en');
  await page.goto('/dashboard');
  await settled(page);
  await page.getByRole('button', { name: 'Change language' }).click();
  await expect(page.getByRole('menuitemradio', { name: 'English' })).toHaveAttribute('aria-checked', 'true');
  await expect(page.getByRole('menuitemradio', { name: 'Français' })).toHaveAttribute('aria-checked', 'false');
  await expect(page.getByRole('menuitemradio', { name: 'Français' }).locator('[lang="fr"]')).toHaveCount(1);
  // The menu itself; the overlay holding it lies outside the page's landmarks, as every menu's does.
  const menu = await new AxeBuilder({ page }).include('.mat-mdc-menu-panel').withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa']).analyze();
  expect(menu.violations.map(violation => violation.id)).toEqual([]);
});

test("skips the toolbar and the menu from the keyboard, to the page's one main landmark (WCAG 2.4.1)", async ({ page }) => {
  await mockWorkspaceSession(page, 'en');
  await mockWorkspaceData(page, 'en');
  await page.goto('/invoices');
  await expect(page.locator('main')).toHaveCount(1);
  await page.keyboard.press('Tab');
  const skip = page.locator('[data-skip-link]');
  await expect(skip).toBeFocused();
  await expect(skip).toHaveText('Skip to content');
  await expect(skip).toBeInViewport();
  await page.keyboard.press('Enter');
  await expect(page.locator('main#main-content')).toBeFocused();
  await expect(page).toHaveURL(/\/invoices$/);

  // A menu link leaves the keyboard on the page it opens, not on the link.
  await page.locator('a[href="/quotes"]').first().click();
  await expect(page).toHaveURL(/\/quotes$/);
  await expect(page.locator('main#main-content')).toBeFocused();
});

test('meets WCAG 2.1 AA on the sign-in page', async ({ page }) => {
  await page.goto('/login');
  await expect(page.getByRole('button', { name: /Sign in|Se connecter/ }).first()).toBeVisible();
  expect(await violations(page)).toEqual([]);
});

test('meets WCAG 2.1 AA on the account pages a visitor opens: registration, password reset and email confirmation', async ({ page }) => {
  // The emailed links' tokens are refused here, so each page shows its expired-link state, measured too.
  await page.route('**/api/auth/**', route => route.fulfill({ status: 400, json: { message: 'This link has expired or was already used' } }));
  for (const path of ['/register', '/forgot-password', '/reset-password#expired', '/verify-email#expired', '/help']) {
    await page.goto(path);
    await settled(page);
    await expect(page.locator('main, form, h1').first()).toBeVisible();
    expect(await violations(page), path).toEqual([]);
  }
});

test('meets WCAG 2.1 AA on the legal pages', async ({ page }) => {
  for (const path of ['/legal', '/legal/terms', '/legal/privacy', '/legal/notice']) {
    await page.goto(path);
    await settled(page);
    await expect(page.locator('h1').first()).toBeVisible();
    expect(await violations(page), path).toEqual([]);
  }
});

test('meets WCAG 2.2 AA on Wave 1–5 authenticated pages (Simulators, Cashflow, Interview Prep)', async ({ page }) => {
  test.setTimeout(90_000);
  for (const { language, theme, phone } of [
    { language: 'en', theme: 'light', phone: false },
    { language: 'fr', theme: 'dark', phone: true }
  ]) {
    await page.setViewportSize(phone ? { width: 390, height: 844 } : { width: 1280, height: 900 });
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);
    await page.route('**/api/users/preferences', route => route.fulfill({ json: {
      theme, language, inactivityDays: 14, followUpDays: 5
    } }));
    for (const path of WAVE_PAGES) {
      await page.goto(path);
      await settled(page);
      await expect(page.locator('h1').first()).toBeVisible();
      expect(await violations(page), `${path} (${language}, ${theme}${phone ? ', phone' : ''})`).toEqual([]);
      await expect(page.locator('html'), path).toHaveAttribute('lang', language);
      if (phone) {
        expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth), `${path} overflows`).toBeLessThanOrEqual(0);
      }
    }
  }
});

test('meets WCAG 2.2 AA on Wave 1–5 public pages (TJM calculator, Factur-X checker, Mission portal)', async ({ page }) => {
  test.setTimeout(90_000);
  await page.route('**/api/public/calculators/tjm', route => route.fulfill({ json: {
    taxYear: 2026,
    comparison: {
      taxYear: 2026,
      bestByCash: 'MICRO_BNC',
      bestByWealth: 'EURL_IS',
      results: [
        { status: 'MICRO_BNC', taxYear: 2026, annualRevenueHt: 136500, operatingExpenses: 7200, socialContributions: 31000,
          corporateTax: 0, incomeTax: 14000, flatTaxAndPs: 0, pumaTax: 0, netImmediateCashAnnual: 84300, netImmediateCashMonthly: 7025,
          taxFreePerksAnnual: 0, retirementAndSavingsAnnual: 0, retainedCompanyCashAnnual: 0, totalNetWealthAnnual: 84300,
          effectiveRetentionPercent: 61.8, cdiEquivalentGrossAnnual: 130000, salaryGross: 0, salaryNetBeforeIr: 0, dividendsGross: 0,
          dividendsNet: 0, socialProtection: { retirementQuarters: 4, estimatedAnnualPensionPoints: 80, unemploymentCovered: false,
            dailyAllowancesCovered: true, pumaTriggered: false, pumaAmount: 0 },
          formulaTrail: [], alerts: [], optimizationDeltas: [] }
      ]
    },
    reverse: null
  } }));
  await page.route('**/api/public/mission-portal/tok-demo', route => route.fulfill({ json: {
    label: 'Client Portal',
    seller: { name: 'Swirl SASU', accentColor: '#4f46e5', siret: '12345678900012' },
    missionRole: 'Lead Architect',
    clientName: 'Big Bank',
    showCras: true,
    showInvoices: true,
    showCompliancePack: true,
    showPurchaseOrders: true,
    allowTestimonial: false,
    cras: [{ id: 1, year: 2026, month: 11, status: 'SUBMITTED', workedDays: 20 }],
    invoices: [{ id: 2, number: 'F2026-0001', status: 'ISSUED', totalTtc: 14400, currency: 'EUR' }],
    purchaseOrders: [{ id: 3, number: 'PO-1', dayCeiling: 60, workedDays: 20, consumedAmount: 14000, level: 'OK' }],
    complianceDocuments: [{ id: 4, type: 'URSSAF_VIGILANCE', label: 'URSSAF', fileName: 'urssaf.pdf', sizeBytes: 1200 }]
  } }));

  for (const [scheme, width] of [['light', 1280], ['dark', 390]] as const) {
    await page.emulateMedia({ colorScheme: scheme });
    await page.setViewportSize({ width, height: 900 });
    for (const path of ['/calculateur-tjm', '/en/tjm-calculator', '/verificateur-facturx', '/en/facturx-checker', '/mission-portal/tok-demo']) {
      await page.goto(path);
      await settled(page);
      await expect(page.locator('h1').first()).toBeVisible();
      expect(await violations(page), `${path} (${scheme}, ${width}px)`).toEqual([]);
      if (width === 390) {
        expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth), `${path} overflows`).toBeLessThanOrEqual(0);
      }
    }
  }
});

test('meets WCAG 2.1 AA on the page not found, in both themes and at phone width', async ({ page }) => {
  for (const [scheme, width] of [['light', 1280], ['dark', 390]] as const) {
    await page.emulateMedia({ colorScheme: scheme });
    await page.setViewportSize({ width, height: 900 });
    await page.goto('/no-such-page');
    await settled(page);
    await expect(page.locator('h1').first()).toBeVisible();
    expect(await violations(page), `not found (${scheme}, ${width}px)`).toEqual([]);
  }
});

test('meets WCAG 2.2 AA on authenticated form and edit routes', async ({ page }) => {
  test.setTimeout(120_000);
  const FORM_PAGES = [
    '/clients/new',
    '/clients/3/edit',
    '/clients/3/contacts/new',
    '/contacts/new',
    '/contacts/2/edit',
    '/sources/new',
    '/sources/7/edit',
    '/projects/42/edit'
  ];
  for (const { language, theme, phone } of [
    { language: 'en', theme: 'light', phone: false },
    { language: 'fr', theme: 'dark', phone: true }
  ]) {
    await page.setViewportSize(phone ? { width: 390, height: 844 } : { width: 1280, height: 900 });
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);
    await page.route('**/api/users/preferences', route => route.fulfill({ json: {
      theme, language, inactivityDays: 14, followUpDays: 5
    } }));
    for (const path of FORM_PAGES) {
      await page.goto(path);
      await settled(page);
      await expect(page.locator('h1').first()).toBeVisible();
      expect(await violations(page), `${path} (${language}, ${theme}${phone ? ', phone' : ''})`).toEqual([]);
      await expect(page.locator('html'), path).toHaveAttribute('lang', language);
      if (phone) {
        expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth), `${path} overflows`).toBeLessThanOrEqual(0);
      }
    }
  }
});

test('meets WCAG 2.2 AA on public booking cancel, email unsubscribe variants, and English localized routes', async ({ page }) => {
  test.setTimeout(90_000);
  await page.route('**/api/public/*/status', route => route.fulfill({ json: { subscribed: true, language: 'EN' } }));
  const PUBLIC_EXTRA_PAGES = [
    '/book/cancel/cancel-tok-1',
    '/emails/unsubscribe/weekly-digest#tok-1',
    '/emails/unsubscribe/network-messages#tok-1',
    '/emails/unsubscribe/network-notifications#tok-1',
    '/en',
    '/en/help'
  ];
  for (const [scheme, width] of [['light', 1280], ['dark', 390]] as const) {
    await page.emulateMedia({ colorScheme: scheme });
    await page.setViewportSize({ width, height: 900 });
    for (const path of PUBLIC_EXTRA_PAGES) {
      await page.goto(path);
      await settled(page);
      await expect(page.locator('h1').first()).toBeVisible();
      expect(await violations(page), `${path} (${scheme}, ${width}px)`).toEqual([]);
      if (width === 390) {
        expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth), `${path} overflows`).toBeLessThanOrEqual(0);
      }
    }
  }
});

test('meets WCAG 2.2 AA on all 11 Profile tabs (Personal, Security, Preferences, Notifications, Offers, Emails, Billing, Public, Network, Privacy, Account)', async ({ page }) => {
  test.setTimeout(180_000);
  const PROFILE_TABS = ['personal', 'security', 'preferences', 'notifications', 'offers', 'emails', 'billing', 'public', 'network', 'privacy', 'account'];
  for (const { language, theme, phone } of [
    { language: 'en', theme: 'light', phone: false },
    { language: 'fr', theme: 'dark', phone: true }
  ]) {
    await page.setViewportSize(phone ? { width: 390, height: 844 } : { width: 1280, height: 900 });
    await mockWorkspaceSession(page, language);
    await mockWorkspaceData(page, language);
    await page.route('**/api/users/capabilities', route => route.fulfill({ json: {
      admin: false,
      features: { OFFER_FEED: true, PUBLIC_PROFILES: true, DATA_IMPORT: true, YEARLY_REVIEW: true, SOCIAL_NETWORK: true, AI: true, WEBHOOKS: true, BOOKINGS: true }
    } }));
    await page.route('**/api/users/preferences', route => route.fulfill({ json: {
      theme, language, inactivityDays: 14, followUpDays: 5
    } }));
    await page.route('**/api/users/storage', route => route.fulfill({ json: {
      usedBytes: 425 * 1024 * 1024,
      quotaBytes: 500 * 1024 * 1024,
      percentUsed: 85,
      breakdown: {
        projectAttachments: 300 * 1024 * 1024,
        complianceDocuments: 75 * 1024 * 1024,
        expenseReceipts: 50 * 1024 * 1024,
        profileCv: 0,
        billingDocuments: 0,
        networkFiles: 0,
        supportAttachments: 0
      }
    } }));
    for (const tab of PROFILE_TABS) {
      await page.goto(`/profile?tab=${tab}`);
      await settled(page);
      await expect(page.locator('h1').first()).toBeVisible();
      expect(await violations(page), `/profile?tab=${tab} (${language}, ${theme}${phone ? ', phone' : ''})`).toEqual([]);
      if (phone) {
        expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth), `/profile?tab=${tab} overflows`).toBeLessThanOrEqual(0);
      }
    }
  }
});
