import { Page } from '@playwright/test';
import { expect, test } from './fixtures';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';

const ME_CARD = {
  handle: 'workspace',
  firstName: 'Workspace',
  lastName: 'Test',
  avatar: null,
  headline: 'Staff Java Architect',
  stack: ['Java', 'Angular'],
  city: 'Lyon',
  remote: true,
  availability: 'AVAILABLE',
  availabilityDate: null,
  languages: ['French', 'English'],
  verified: true
};

const PEER_CARD = {
  handle: 'claire_d',
  firstName: 'Claire',
  lastName: 'Dupont',
  avatar: null,
  headline: 'Staff Kotlin Engineer',
  stack: ['Kotlin', 'Spring'],
  city: 'Paris',
  remote: true,
  availability: 'AVAILABLE',
  availabilityDate: null,
  languages: ['French'],
  verified: true
};

async function mockNetworkBaseline(page: Page): Promise<void> {
  await page.route('**/api/users/capabilities', route =>
    route.fulfill({ json: { admin: false, features: { SOCIAL_NETWORK: true, OFFER_FEED: true, PUBLIC_PROFILES: true } } })
  );
  await page.route('**/api/network/membership', route =>
    route.fulfill({
      json: {
        joined: true,
        handle: ME_CARD.handle,
        fields: { photo: true, headline: true, stack: true, location: true, availability: true, languages: true, remote: true },
        availability: { mode: 'AUTO', date: null },
        card: ME_CARD,
        privateCard: false,
        esnSuggestions: false,
        contactSuggestions: true
      }
    })
  );
  await page.route('**/api/network/notifications/unread', route => route.fulfill({ json: { count: 0 } }));
  await page.route('**/api/network/conversations/unread', route => route.fulfill({ json: { conversations: 0 } }));
  await page.route('**/api/network/conversations/requests', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/conversations?*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/messages/settings', route =>
    route.fulfill({ json: { readReceipts: true, typing: true, presence: true, requests: 'EVERYONE' } })
  );
  await page.route('**/api/network/tags/trending', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/tags/followed', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/suggestions*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/communities?*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/events?*', route => route.fulfill({ json: { items: [], more: false } }));
  await page.route('**/api/network/feed/missions*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
  await page.route('**/api/network/stream*', route => route.abort());
}

test.describe('Pass 14 extended end-to-end flows', () => {
  test('1. Invoice draft confirmed delete and mark-unpaid (@Version)', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let invoices = [
      {
        id: 101,
        freelanceId: 1,
        clientId: 3,
        clientName: 'Acme Corp',
        kind: 'INVOICE',
        status: 'DRAFT',
        number: null,
        currency: 'EUR',
        language: 'FR',
        lines: [{ description: 'Architecture audit', quantity: 2, unitPrice: 700, vatRate: 20 }],
        totalExcludingVat: 1400,
        totalVat: 280,
        total: 1680,
        version: 1
      },
      {
        id: 102,
        freelanceId: 1,
        clientId: 3,
        clientName: 'Acme Corp',
        kind: 'INVOICE',
        status: 'PAID',
        number: '2026-001',
        issuedOn: '2026-05-01',
        dueOn: '2026-05-31',
        paidOn: '2026-05-15',
        currency: 'EUR',
        language: 'FR',
        lines: [{ description: 'Backend delivery', quantity: 10, unitPrice: 650, vatRate: 20 }],
        totalExcludingVat: 6500,
        totalVat: 1300,
        total: 7800,
        version: 3
      }
    ];
    let deletedDraft = false;
    let unpaidBody: Record<string, unknown> | null = null;

    await page.route('**/api/invoices/by-freelance/1', route => route.fulfill({ json: invoices }));
    await page.route('**/api/invoices/101', async route => {
      if (route.request().method() === 'DELETE') {
        deletedDraft = true;
        invoices = invoices.filter(i => i.id !== 101);
        await route.fulfill({ status: 204, body: '' });
      }
    });
    await page.route('**/api/invoices/102/payment', async route => {
      unpaidBody = route.request().postDataJSON() as Record<string, unknown>;
      invoices = invoices.map(i => i.id === 102 ? { ...i, status: 'ISSUED', paidOn: null, version: 4 } : i);
      await route.fulfill({ json: invoices.find(i => i.id === 102) });
    });

    await page.goto('/invoices');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-invoice="101"]')).toBeVisible();
    await expect(page.locator('[data-invoice="102"]')).toBeVisible();

    // Confirmed delete on draft invoice
    await page.locator('[data-invoice="101"] button[aria-haspopup="menu"]').click();
    await page.getByRole('menuitem', { name: /^delete$/i }).click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deletedDraft).toBe(true);
    await expect(page.locator('[data-invoice="101"]')).toHaveCount(0);

    // Mark paid invoice as unpaid (sends paidOn: null + version: 3)
    await page.locator('[data-invoice="102"] button[aria-haspopup="menu"]').click();
    await page.getByRole('menuitem', { name: /unpaid/i }).click();
    await expect.poll(() => unpaidBody).not.toBeNull();
    expect(unpaidBody!['paidOn']).toBeNull();
    expect(unpaidBody!['version']).toBe(3);
  });

  test('2. Quote draft edit (@Version), confirmed delete and refusal (@Version)', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const clients = [{ id: 3, companyName: 'Acme Corp', city: 'Paris', isFinal: true, freelanceId: 1, version: 1 }];
    let quotes = [
      {
        id: 201,
        freelanceId: 1,
        clientId: 3,
        clientName: 'Acme Corp',
        status: 'DRAFT',
        number: null,
        validityDays: 30,
        currency: 'EUR',
        language: 'FR',
        lines: [{ description: 'Initial scoping', quantity: 3, unitPrice: 650, vatRate: 20 }],
        totalExcludingVat: 1950,
        totalVat: 390,
        total: 2340,
        notes: 'Old note',
        version: 2
      },
      {
        id: 202,
        freelanceId: 1,
        clientId: 3,
        clientName: 'Acme Corp',
        status: 'SENT',
        number: 'D-2026-002',
        validityDays: 30,
        validUntil: '2026-08-30',
        expired: false,
        currency: 'EUR',
        language: 'FR',
        lines: [{ description: 'Platform migration', quantity: 15, unitPrice: 700, vatRate: 20 }],
        totalExcludingVat: 10500,
        totalVat: 2100,
        total: 12600,
        version: 5
      }
    ];
    let updatedPayload: Record<string, unknown> | null = null;
    let deletedDraft = false;
    let refusePayload: Record<string, unknown> | null = null;

    await page.route('**/api/clients/by-freelance/1', route => route.fulfill({ json: clients }));
    await page.route('**/api/quotes', route => route.fulfill({ json: quotes }));
    await page.route('**/api/quotes/201', async route => {
      if (route.request().method() === 'PUT') {
        updatedPayload = route.request().postDataJSON() as Record<string, unknown>;
        quotes = quotes.map(q => q.id === 201 ? { ...q, notes: String(updatedPayload!['notes'] ?? ''), version: 3 } : q);
        await route.fulfill({ json: quotes[0] });
      } else if (route.request().method() === 'DELETE') {
        deletedDraft = true;
        quotes = quotes.filter(q => q.id !== 201);
        await route.fulfill({ status: 204, body: '' });
      }
    });
    await page.route('**/api/quotes/202/decision', async route => {
      refusePayload = route.request().postDataJSON() as Record<string, unknown>;
      quotes = quotes.map(q => q.id === 202 ? { ...q, status: 'REFUSED', decidedOn: '2026-06-15', version: 6 } : q);
      await route.fulfill({ json: quotes.find(q => q.id === 202) });
    });

    await page.goto('/quotes');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-quote="201"]')).toBeVisible();

    // Edit draft quote with @Version
    await page.locator('[data-quote="201"] button[aria-haspopup="menu"]').click();
    await page.getByRole('menuitem', { name: /^edit$/i }).click();
    await page.locator('mat-dialog-container textarea[formcontrolname="notes"]').fill('Updated scope notes');
    await page.locator('[data-save-draft]').click();
    await expect.poll(() => updatedPayload).not.toBeNull();
    expect(updatedPayload!['version']).toBe(2);
    expect(updatedPayload!['notes']).toBe('Updated scope notes');

    // Confirmed delete draft quote
    await page.locator('[data-quote="201"] button[aria-haspopup="menu"]').click();
    await page.getByRole('menuitem', { name: /^delete$/i }).click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deletedDraft).toBe(true);
    await expect(page.locator('[data-quote="201"]')).toHaveCount(0);

    // Refuse sent quote with @Version (confirmed)
    await page.locator('[data-quote="202"] button[aria-haspopup="menu"]').click();
    await page.locator('[data-refuse-quote]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => refusePayload).not.toBeNull();
    expect(refusePayload!['accepted']).toBe(false);
    expect(refusePayload!['version']).toBe(5);
  });

  test('3. Expense edit (@Version) and confirmed delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const now = new Date();
    const year = now.getFullYear();
    const month = String(now.getMonth() + 1).padStart(2, '0');
    const spentOn = `${year}-${month}-05`;

    let expenses = [
      {
        id: 301,
        spentOn,
        category: 'SOFTWARE',
        label: 'JetBrains All Products',
        amount: 240,
        vat: 40,
        notes: 'Annual license',
        rebillable: false,
        receipt: { assetId: 9001, fileName: 'jetbrains-invoice.pdf', contentType: 'application/pdf' },
        version: 4
      }
    ];
    let updatedPayload: Record<string, unknown> | null = null;
    let deleted = false;

    await page.route('**/api/expenses/recurring', route => route.fulfill({ json: [] }));
    await page.route('**/api/expenses/forwarded', route => route.fulfill({ json: [] }));
    await page.route('**/api/expenses/forwarding-address', route => route.fulfill({ json: { address: 'receipts-abc@inbound.indezy.dev' } }));
    await page.route(`**/api/expenses/summary/${year}`, route =>
      route.fulfill({
        json: {
          year,
          total: expenses.reduce((s, e) => s + e.amount, 0),
          vat: expenses.reduce((s, e) => s + e.vat, 0),
          treatment: 'DEDUCTIBLE',
          months: Array.from({ length: 12 }, (_, i) => i === now.getMonth() ? expenses.reduce((s, e) => s + e.amount, 0) : 0),
          byCategory: { SOFTWARE: expenses.reduce((s, e) => s + e.amount, 0) }
        }
      })
    );
    await page.route('**/api/expenses?*', route => route.fulfill({ json: expenses }));
    await page.route('**/api/expenses/301', async route => {
      if (route.request().method() === 'PUT') {
        updatedPayload = route.request().postDataJSON() as Record<string, unknown>;
        expenses = [{ ...expenses[0], amount: Number(updatedPayload!['amount']), notes: String(updatedPayload!['notes'] ?? ''), version: 5 }];
        await route.fulfill({ json: expenses[0] });
      } else if (route.request().method() === 'DELETE') {
        deleted = true;
        expenses = [];
        await route.fulfill({ status: 204, body: '' });
      }
    });

    await page.goto('/expenses');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-expense="301"]')).toBeVisible();

    // Edit expense with @Version
    await page.locator('[data-expense="301"] button[aria-haspopup="menu"]').click();
    await page.getByRole('menuitem', { name: /^edit$/i }).click();
    await page.locator('[data-expense-amount]').fill('288');
    await page.locator('[data-expense-notes]').fill('Updated license');
    await page.locator('[data-save-expense]').click();
    await expect.poll(() => updatedPayload).not.toBeNull();
    expect(updatedPayload!['version']).toBe(4);
    expect(updatedPayload!['notes']).toBe('Updated license');

    // Confirmed delete expense
    await page.locator('[data-expense="301"] button[aria-haspopup="menu"]').click();
    await page.getByRole('menuitem', { name: /^delete$/i }).click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deleted).toBe(true);
    await expect(page.locator('[data-expense="301"]')).toHaveCount(0);
  });

  test('4. Recurring Expense edit (@Version) and confirmed delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const year = new Date().getFullYear();
    let recurring = [
      {
        id: 401,
        label: 'Fiber Internet',
        amountTtc: 49.9,
        vatRate: 20,
        category: 'TELECOM',
        frequency: 'MONTHLY',
        dayOfMonth: 5,
        dueThisMonth: false,
        lastGeneratedMonth: `${year}-05`,
        version: 3
      }
    ];
    let updatedPayload: Record<string, unknown> | null = null;
    let deleted = false;

    await page.route(`**/api/expenses/summary/${year}`, route =>
      route.fulfill({ json: { year, total: 0, vat: 0, treatment: 'DEDUCTIBLE', months: Array(12).fill(0), byCategory: {} } })
    );
    await page.route('**/api/expenses?*', route => route.fulfill({ json: [] }));
    await page.route('**/api/expenses/forwarded', route => route.fulfill({ json: [] }));
    await page.route('**/api/expenses/forwarding-address', route => route.fulfill({ json: { address: 'receipts-xyz@inbound.indezy.dev' } }));
    await page.route('**/api/expenses/recurring', route => route.fulfill({ json: recurring }));
    await page.route('**/api/expenses/recurring/401', async route => {
      if (route.request().method() === 'PUT') {
        updatedPayload = route.request().postDataJSON() as Record<string, unknown>;
        recurring = [{ ...recurring[0], label: String(updatedPayload!['label']), amountTtc: Number(updatedPayload!['amountTtc']), version: 4 }];
        await route.fulfill({ json: recurring[0] });
      } else if (route.request().method() === 'DELETE') {
        deleted = true;
        recurring = [];
        await route.fulfill({ status: 204, body: '' });
      }
    });

    await page.goto('/expenses');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-toggle-recurring]').click();
    await expect(page.locator('[data-recurring-expenses-panel]')).toContainText('Fiber Internet');

    // Inline edit recurring expense with @Version
    await page.locator('[data-rec-edit]').click();
    await page.locator('[data-rec-label]').fill('Fiber Pro 2Gbps');
    await page.locator('[data-rec-amount]').fill('59.9');
    await page.locator('[data-rec-add]').click();
    await expect.poll(() => updatedPayload).not.toBeNull();
    expect(updatedPayload!['version']).toBe(3);
    expect(updatedPayload!['label']).toBe('Fiber Pro 2Gbps');
    await expect(page.locator('[data-recurring-expenses-panel]')).toContainText('Fiber Pro 2Gbps');

    // Confirmed delete recurring expense
    await page.locator('[data-recurring-expenses-panel] .rep-list button[aria-label="Delete"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deleted).toBe(true);
    await expect(page.locator('[data-recurring-expenses-panel] .rep-list')).toHaveCount(0);
  });

  test('5. Simulators scenario favorite toggle, update (@Version) and confirmed delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const simResult = {
      status: 'SASU_IS',
      taxYear: 2026,
      annualRevenueHt: 136500,
      operatingExpenses: 7800,
      socialContributions: 25000,
      corporateTax: 9000,
      incomeTax: 8500,
      flatTaxAndPs: 4500,
      pumaTax: 0,
      netImmediateCashAnnual: 66000,
      netImmediateCashMonthly: 5500,
      taxFreePerksAnnual: 3000,
      retirementAndSavingsAnnual: 4000,
      retainedCompanyCashAnnual: 8700,
      totalNetWealthAnnual: 81700,
      effectiveRetentionPercent: 59.9,
      cdiEquivalentGrossAnnual: 105000,
      salaryGross: 45000,
      salaryNetBeforeIr: 35000,
      dividendsGross: 30000,
      dividendsNet: 20580,
      socialProtection: { retirementQuarters: 4, estimatedAnnualPensionPoints: 88, unemploymentCovered: false, dailyAllowancesCovered: true, pumaTriggered: false, pumaAmount: 0 },
      pasSummary: { effectiveIrRatePercent: 12.8, appliedPasRatePercent: 12.8, pasWithheldAnnual: 9000, actualIrAnnual: 9000, estimatedPasRegularization: 0, customPasMode: false },
      alerts: [],
      formulaTrail: [],
      optimizationDeltas: []
    };
    let scenarios = [
      {
        id: 501,
        name: 'SASU 2026 Base',
        description: 'Initial baseline',
        taxYear: 2026,
        favorite: false,
        version: 2,
        input: {
          taxYear: 2026, status: 'SASU_IS', tjm: 650, billedDays: 210, vatOptIn: true,
          remuneration: { salaryShare: 0.5, acreEligible: false, hasEmployee: false },
          household: { married: false, children: 0, microVersementLiberatoire: false },
          expenses: {}, optimizations: {}
        }
      }
    ];
    const updates: Record<string, unknown>[] = [];
    let deleted = false;

    await page.route('**/api/simulators/prefill', route => route.fulfill({ json: { tjm: 650, billedDays: 210, status: 'SASU_IS' } }));
    await page.route('**/api/simulators/compare', route => route.fulfill({ json: { results: [simResult], bestNetCashStatus: 'SASU_IS', bestTotalWealthStatus: 'SASU_IS' } }));
    await page.route('**/api/simulators/simulate', route => route.fulfill({ json: simResult }));
    await page.route('**/api/simulators/scenarios', route => route.fulfill({ json: scenarios }));
    await page.route('**/api/simulators/scenarios/501', async route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        updates.push(body);
        scenarios = [{
          ...scenarios[0],
          name: String(body['name'] ?? scenarios[0].name),
          favorite: Boolean(body['favorite']),
          version: scenarios[0].version + 1
        }];
        await route.fulfill({ json: scenarios[0] });
      } else if (route.request().method() === 'DELETE') {
        deleted = true;
        scenarios = [];
        await route.fulfill({ status: 204, body: '' });
      }
    });

    await page.goto('/simulators');
    await page.waitForLoadState('networkidle');
    await page.getByRole('tab', { name: /scenarios/i }).click();
    await expect(page.locator('[data-sim-scenarios-list]')).toContainText('SASU 2026 Base');

    // Toggle favorite (@Version = 2)
    await page.locator('[data-sim-scenarios-list] button[aria-pressed]').click();
    await expect.poll(() => updates.length).toBe(1);
    expect(updates[0]['favorite']).toBe(true);
    expect(updates[0]['version']).toBe(2);

    // Load scenario into editor, rename and update (@Version = 3)
    await page.locator('[data-sim-scenarios-list] button').filter({ hasText: /^load$/i }).click();
    await page.locator('[data-sim-scenario-name]').fill('SASU 2026 Revised');
    await page.locator('[data-sim-save-scenario]').click();
    await expect.poll(() => updates.length).toBe(2);
    expect(updates[1]['name']).toBe('SASU 2026 Revised');
    expect(updates[1]['version']).toBe(3);

    // Confirmed delete scenario
    await page.locator('[data-sim-scenarios-list] button[aria-label="Delete"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deleted).toBe(true);
    await expect(page.locator('[data-sim-scenarios-list]')).toHaveCount(0);
  });

  test('6. Profile Webhooks edit (@Version), pause/resume toggle and confirmed delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let webhooks = [
      {
        id: 601,
        url: 'https://hooks.example.test/indezy',
        events: ['INVOICE_ISSUED'],
        active: true,
        consecutiveFailures: 0,
        lastDeliveryAt: null,
        lastStatus: null,
        version: 4
      }
    ];
    const updates: Record<string, unknown>[] = [];
    let deleted = false;

    await page.route('**/api/users/webhooks', route => route.fulfill({ json: webhooks }));
    await page.route('**/api/users/webhooks/601', async route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        updates.push(body);
        webhooks = [{
          ...webhooks[0],
          url: String(body['url']),
          events: (body['events'] as string[]) ?? webhooks[0].events,
          active: Boolean(body['active']),
          version: webhooks[0].version + 1
        }];
        await route.fulfill({ json: webhooks[0] });
      } else if (route.request().method() === 'DELETE') {
        deleted = true;
        webhooks = [];
        await route.fulfill({ status: 204, body: '' });
      }
    });

    await page.goto('/profile?tab=security');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-webhook="601"]')).toBeVisible();

    // Inline edit webhook URL with @Version
    await page.locator('[data-edit-webhook]').click();
    await page.locator('[data-edit-webhook-url]').fill('https://hooks.example.test/v2');
    await page.locator('[data-save-webhook-edit]').click();
    await expect.poll(() => updates.length).toBe(1);
    expect(updates[0]['url']).toBe('https://hooks.example.test/v2');
    expect(updates[0]['version']).toBe(4);

    // Pause webhook (toggle active -> false with @Version = 5)
    await page.locator('[data-toggle-webhook]').click();
    await expect.poll(() => updates.length).toBe(2);
    expect(updates[1]['active']).toBe(false);
    expect(updates[1]['version']).toBe(5);
    await expect(page.locator('[data-toggle-webhook]')).toHaveAttribute('aria-pressed', 'false');

    // Confirmed delete webhook
    await page.locator('[data-webhook="601"] button[color="warn"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deleted).toBe(true);
    await expect(page.locator('[data-webhook="601"]')).toHaveCount(0);
  });

  test('7. Project AI Chat clear and Interview Step confirmed delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let turns = [
      { id: 1, fromMember: true, text: 'How should I negotiate the rate?', createdAt: '2026-06-01T10:00:00Z' },
      { id: 2, fromMember: false, text: 'Anchor on your Kafka architecture impact.', createdAt: '2026-06-01T10:00:02Z' }
    ];
    let steps = [
      {
        id: 701,
        projectId: 1,
        title: 'Technical deep-dive',
        status: 'PLANNED',
        date: '2026-06-20T14:00:00',
        notes: 'System design round',
        version: 1
      }
    ];
    let chatCleared = false;
    let stepDeleted = false;

    await page.route('**/api/projects/1', route =>
      route.fulfill({
        json: {
          id: 1, role: 'Senior Java Architect', status: 'INTERVIEW', clientId: 3, clientName: 'Acme Corp',
          dailyRate: 680, workMode: 'HYBRID', startDate: '2026-09-01', durationInMonths: 6,
          techStack: 'Java, Kafka', freelanceId: 1, totalSteps: steps.length, completedSteps: 0, version: 1
        }
      })
    );
    await page.route('**/api/ai/chat/1', async route => {
      if (route.request().method() === 'DELETE') {
        chatCleared = true;
        turns = [];
        await route.fulfill({ status: 204, body: '' });
      } else {
        await route.fulfill({ json: turns });
      }
    });
    await page.route('**/api/interview-steps/by-project/1/ordered', route => route.fulfill({ json: steps }));
    await page.route('**/api/interview-steps/701', async route => {
      if (route.request().method() === 'DELETE') {
        stepDeleted = true;
        steps = [];
        await route.fulfill({ status: 204, body: '' });
      }
    });

    await page.goto('/projects/1');
    await page.waitForLoadState('networkidle');

    // AI chat auto-opens when history exists; confirm clearing conversation
    await expect(page.locator('[data-ai-chat-turn]')).toHaveCount(2);
    await page.locator('[data-ai-chat-clear]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => chatCleared).toBe(true);
    await expect(page.locator('[data-ai-chat-turn]')).toHaveCount(0);

    // Confirmed delete interview step
    await expect(page.locator('.step-item')).toContainText('Technical deep-dive');
    await page.locator('.step-item button[aria-label="Delete"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => stepDeleted).toBe(true);
    await expect(page.locator('.step-item')).toHaveCount(0);
  });

  test('8. Purchase Order edit (@Version) and confirmed delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let orders = [
      {
        id: 801,
        projectId: 1,
        number: 'PO-2026-001',
        periodStart: '2026-01-01',
        periodEnd: '2026-06-30',
        dayCeiling: 100,
        amountCeiling: 65000,
        notes: 'Initial order',
        version: 2,
        amendments: [],
        usage: { workedDays: 45, dayCeiling: 100, amount: 29250, amountCeiling: 65000, daysLeft: 55, periodEnd: '2026-06-30', level: 'OK' }
      }
    ];
    let updatedPayload: Record<string, unknown> | null = null;
    let deleted = false;

    await page.route('**/api/projects/1', route =>
      route.fulfill({
        json: {
          id: 1, role: 'Cloud Mission', status: 'WON', clientId: 3, clientName: 'Acme Corp',
          dailyRate: 650, workMode: 'REMOTE', startDate: '2026-01-01', durationInMonths: 12,
          techStack: 'Java', freelanceId: 1, version: 1
        }
      })
    );
    await page.route('**/api/projects/1/purchase-orders', route => route.fulfill({ json: orders }));
    await page.route('**/api/purchase-orders/801', async route => {
      if (route.request().method() === 'PUT') {
        updatedPayload = route.request().postDataJSON() as Record<string, unknown>;
        orders = [{
          ...orders[0],
          number: String(updatedPayload!['number']),
          dayCeiling: Number(updatedPayload!['dayCeiling']),
          version: 3,
          usage: { ...orders[0].usage, dayCeiling: Number(updatedPayload!['dayCeiling']) }
        }];
        await route.fulfill({ json: orders[0] });
      } else if (route.request().method() === 'DELETE') {
        deleted = true;
        orders = [];
        await route.fulfill({ status: 204, body: '' });
      }
    });

    await page.goto('/projects/1');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-order="801"]')).toContainText('PO-2026-001');

    // Edit purchase order (@Version = 2)
    await page.locator('[data-order="801"] button[aria-haspopup="menu"]').click();
    await page.getByRole('menuitem', { name: /^edit$/i }).click();
    await page.locator('[data-order-number]').fill('PO-2026-001-REV');
    await page.locator('[data-order-days]').fill('120');
    await page.locator('[data-save-order]').click();
    await expect.poll(() => updatedPayload).not.toBeNull();
    expect(updatedPayload!['version']).toBe(2);
    expect(updatedPayload!['number']).toBe('PO-2026-001-REV');

    // Confirmed delete purchase order
    await page.locator('[data-order="801"] button[aria-haspopup="menu"]').click();
    await page.getByRole('menuitem', { name: /^delete$/i }).click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deleted).toBe(true);
    await expect(page.locator('[data-order="801"]')).toHaveCount(0);
  });

  test('9. Forfait Milestone, Mission Log and Subcontractor confirmed deletes', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let milestones = [
      { id: 901, title: 'Kickoff Blueprint', percentage: 30, amountHt: 9000, dueDate: '2026-06-30', status: 'PLANNED', invoiceId: null, version: 1 }
    ];
    let logs = [
      { id: 902, weekStart: '2026-06-08', summary: 'Cut API p99 latency by 40%', impactTags: ['Performance'], includeInCra: true, version: 1 }
    ];
    let subcontractors = [
      { id: 903, partnerName: 'Studio Nova', role: 'UX Designer', dailyCostHt: 500, totalDays: 0, totalCostHt: 0, entries: [], version: 1 }
    ];
    let deletedMilestone = false;
    let deletedLog = false;
    let deletedSubcontractor = false;

    await page.route('**/api/projects/1', route =>
      route.fulfill({
        json: {
          id: 1, role: 'Forfait Delivery', status: 'WON', pricingKind: 'FORFAIT', fixedBudget: 30000,
          clientId: 3, clientName: 'Acme Corp', dailyRate: 650, workMode: 'REMOTE',
          startDate: '2026-01-01', durationInMonths: 6, techStack: 'Java', freelanceId: 1, version: 1
        }
      })
    );
    await page.route('**/api/projects/1/milestones', route =>
      route.fulfill({ json: { fixedBudget: 30000, invoicedHt: 0, remainingHt: 30000, milestones } })
    );
    await page.route('**/api/projects/1/milestones/901', async route => {
      if (route.request().method() === 'DELETE') {
        deletedMilestone = true;
        milestones = [];
        await route.fulfill({ status: 204, body: '' });
      }
    });
    await page.route('**/api/projects/1/time-entries', route =>
      route.fulfill({ json: { totalLoggedDays: 0, effectiveDailyRate: null, targetDailyRate: 650, health: 'ON_TRACK', entries: [] } })
    );
    await page.route('**/api/projects/1/mission-log', route => route.fulfill({ json: logs }));
    await page.route('**/api/projects/1/mission-log/902', async route => {
      if (route.request().method() === 'DELETE') {
        deletedLog = true;
        logs = [];
        await route.fulfill({ status: 204, body: '' });
      }
    });
    await page.route('**/api/projects/1/subcontractors', route =>
      route.fulfill({ json: { totalSubcontractedCostHt: 0, netMarginHt: 30000, netMarginPct: 100, subcontractors } })
    );
    await page.route('**/api/projects/1/subcontractors/903', async route => {
      if (route.request().method() === 'DELETE') {
        deletedSubcontractor = true;
        subcontractors = [];
        await route.fulfill({ status: 204, body: '' });
      }
    });

    await page.goto('/projects/1');
    await page.waitForLoadState('networkidle');

    // Delete Forfait Milestone
    await expect(page.locator('[data-forfait-tracking-card]')).toContainText('Kickoff Blueprint');
    await page.locator('[data-forfait-tracking-card] .ft-list button[aria-label="Delete"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deletedMilestone).toBe(true);

    // Delete Mission Log entry
    await expect(page.locator('[data-mission-log-card]')).toContainText('Cut API p99 latency by 40%');
    await page.locator('[data-mission-log-card] .ml-list button[aria-label="Delete"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deletedLog).toBe(true);

    // Delete Subcontractor
    await expect(page.locator('[data-subcontracting-card]')).toContainText('Studio Nova');
    await page.locator('[data-subcontracting-card] .sub-head button[aria-label="Delete"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deletedSubcontractor).toBe(true);
  });

  test('10. Network Community co-moderator promote and demote', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let members = [
      { card: ME_CARD, moderator: true },
      { card: PEER_CARD, moderator: false }
    ];
    let promoted = false;
    let demoted = false;

    const communityPage = () => ({
      community: {
        slug: 'java-lyon',
        name: 'Java Lyon',
        description: 'Lyon JVM freelancers',
        members: 2,
        joined: true,
        requested: false,
        moderator: true,
        privateCommunity: false
      },
      creator: true,
      moderators: members.filter(m => m.moderator).map(m => m.card)
    });

    await page.route('**/api/network/communities/java-lyon', route => route.fulfill({ json: communityPage() }));
    await page.route('**/api/network/communities/java-lyon/posts*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
    await page.route('**/api/network/communities/java-lyon/members', route => route.fulfill({ json: members }));
    await page.route('**/api/network/communities/java-lyon/moderators/claire_d', async route => {
      if (route.request().method() === 'PUT') {
        promoted = true;
        members = members.map(m => m.card.handle === 'claire_d' ? { ...m, moderator: true } : m);
        await route.fulfill({ json: members });
      } else if (route.request().method() === 'DELETE') {
        demoted = true;
        members = members.map(m => m.card.handle === 'claire_d' ? { ...m, moderator: false } : m);
        await route.fulfill({ json: members });
      }
    });

    await page.goto('/network/communities/java-lyon');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-community-tab-members]').click();
    await expect(page.locator('[data-community-member="claire_d"]')).toBeVisible();

    // Promote co-moderator
    const modBtn = page.locator('[data-community-moderator="claire_d"]');
    await expect(modBtn).toHaveAttribute('aria-pressed', 'false');
    await modBtn.click();
    await expect.poll(() => promoted).toBe(true);
    await expect(modBtn).toHaveAttribute('aria-pressed', 'true');

    // Demote co-moderator
    await modBtn.click();
    await expect.poll(() => demoted).toBe(true);
    await expect(modBtn).toHaveAttribute('aria-pressed', 'false');
  });

  test('11. Network Draft inline edit (@Version) and confirmed delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let drafts = [
      {
        id: 1101,
        text: 'Initial release checklist draft',
        kind: 'POST',
        scheduledAt: null,
        updatedAt: '2026-06-10T09:00:00Z',
        version: 2
      }
    ];
    let updatedPayload: Record<string, unknown> | null = null;
    let deleted = false;

    await page.route('**/api/network/members/workspace/page', route =>
      route.fulfill({
        json: {
          card: ME_CARD,
          own: true,
          followed: false,
          requested: false,
          followsYou: false,
          muted: false,
          blocked: false,
          privateCard: false,
          followers: 1,
          following: 0,
          sharedSkills: []
        }
      })
    );
    await page.route('**/api/network/members/workspace/about', route =>
      route.fulfill({ json: { bio: 'Staff architect', skills: ['Java'], languages: ['French'], experiences: [], education: [], certifications: [], testimonials: [], version: 1 } })
    );
    await page.route('**/api/network/members/workspace/posts*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
    await page.route('**/api/network/drafts', route => route.fulfill({ json: drafts }));
    await page.route('**/api/network/drafts/1101', async route => {
      if (route.request().method() === 'PUT') {
        updatedPayload = route.request().postDataJSON() as Record<string, unknown>;
        drafts = [{ ...drafts[0], text: String(updatedPayload!['text']), version: 3 }];
        await route.fulfill({ json: drafts[0] });
      } else if (route.request().method() === 'DELETE') {
        deleted = true;
        drafts = [];
        await route.fulfill({ status: 204, body: '' });
      }
    });

    await page.goto('/network/drafts');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-draft="1101"]')).toContainText('Initial release checklist draft');

    // Inline edit draft with @Version
    await page.locator('[data-draft-edit]').click();
    await page.locator('[data-draft-edit-text]').fill('Polished architecture post draft');
    await page.locator('[data-draft-edit-save]').click();
    await expect.poll(() => updatedPayload).not.toBeNull();
    expect(updatedPayload!['text']).toBe('Polished architecture post draft');
    expect(updatedPayload!['version']).toBe(2);
    await expect(page.locator('[data-draft="1101"]')).toContainText('Polished architecture post draft');

    // Confirmed delete draft
    await page.locator('[data-draft-delete]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deleted).toBe(true);
    await expect(page.locator('[data-drafts-empty]')).toBeVisible();
  });

  test('12. Client Review confirmed delete, AI BYOK key removal and Single Project confirmed delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    // 12a. Client review confirmed delete
    let reviewDeleted = false;
    const companyReviews = () => ({
      companyId: 10,
      companyName: 'Acme Corp',
      summary: { count: reviewDeleted ? 0 : 1, averageRating: reviewDeleted ? null : 4.5 },
      mine: reviewDeleted ? null : {
        id: 1201,
        track: 'MISSION',
        status: 'PUBLISHED',
        paymentRating: 5,
        processRating: 4,
        rateRating: 5,
        text: 'Smooth contract and timely payment.',
        mine: true,
        helpfulCount: 0,
        helpfulVotedByMe: false,
        createdAt: '2026-05-01T10:00:00Z'
      },
      mineInterview: null,
      reviews: reviewDeleted ? [] : [{
        id: 1201,
        track: 'MISSION',
        status: 'PUBLISHED',
        paymentRating: 5,
        processRating: 4,
        rateRating: 5,
        text: 'Smooth contract and timely payment.',
        mine: true,
        helpfulCount: 0,
        helpfulVotedByMe: false,
        createdAt: '2026-05-01T10:00:00Z'
      }]
    });

    await page.route('**/api/clients/10', route =>
      route.fulfill({ json: { id: 10, companyName: 'Acme Corp', city: 'Paris', isFinal: false, freelanceId: 1, version: 1 } })
    );
    await page.route('**/api/clients/10/external-benchmarks', route =>
      route.fulfill({ json: { openData: null, snapshot: null, realityGap: null, links: [] } })
    );
    await page.route('**/api/network/reviews/client/10*', async route => {
      if (route.request().method() === 'DELETE') {
        reviewDeleted = true;
        await route.fulfill({ status: 204, body: '' });
      } else {
        await route.fulfill({ json: companyReviews() });
      }
    });

    await page.goto('/clients/10');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-delete-review]')).toBeVisible();
    await page.locator('[data-delete-review]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => reviewDeleted).toBe(true);

    // 12b. AI BYOK key removal
    let keyRemoved = false;
    await page.route('**/api/ai/status', route =>
      route.fulfill({
        json: {
          available: !keyRemoved,
          ownKey: !keyRemoved,
          reason: keyRemoved ? 'NO_KEY' : null,
          model: keyRemoved ? null : 'CLAUDE_SONNET',
          models: { FIT: 'CLAUDE_SONNET' },
          chosen: {},
          spentUsd: 0,
          limitUsd: 5
        }
      })
    );
    await page.route('**/api/ai/key', async route => {
      if (route.request().method() === 'DELETE') {
        keyRemoved = true;
        await route.fulfill({
          json: { available: false, ownKey: false, reason: 'NO_KEY', model: null, models: null, chosen: {}, spentUsd: 0, limitUsd: 5 }
        });
      }
    });

    await page.goto('/profile?tab=preferences');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-ai-remove-key]')).toBeVisible();
    await page.locator('[data-ai-remove-key]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => keyRemoved).toBe(true);
    await expect(page.locator('[data-ai-key-form]')).toBeVisible();

    // 12c. Single Project confirmed delete from project list
    let projectDeleted = false;
    let projects = [
      {
        id: 1205,
        role: 'Legacy Migration Lead',
        status: 'IDENTIFIED',
        clientId: 10,
        clientName: 'Acme Corp',
        dailyRate: 620,
        workMode: 'HYBRID',
        techStack: 'Java',
        freelanceId: 1,
        version: 1
      }
    ];
    await page.route('**/api/projects/by-freelance/1', route => route.fulfill({ json: projects }));
    await page.route('**/api/projects/1205', async route => {
      if (route.request().method() === 'DELETE') {
        projectDeleted = true;
        projects = [];
        await route.fulfill({ status: 204, body: '' });
      }
    });

    await page.goto('/projects');
    await page.waitForLoadState('networkidle');
    await expect(page.getByText('Legacy Migration Lead')).toBeVisible();
    await page.locator('mat-card button[color="warn"]').filter({ hasText: /delete/i }).first().click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => projectDeleted).toBe(true);
    await expect(page.getByText('Legacy Migration Lead')).toHaveCount(0);
  });
});
