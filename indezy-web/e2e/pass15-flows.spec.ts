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

const ACME_CLIENT = {
  id: 3,
  companyName: 'Acme Corp',
  city: 'Paris',
  isFinal: true,
  freelanceId: 1
};

const ONE_PX_PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=',
  'base64'
);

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
  await page.route('**/api/network/notifications/unread', route => route.fulfill({ json: { unread: 0 } }));
  await page.route('**/api/network/conversations/unread', route => route.fulfill({ json: { conversations: 0 } }));
  await page.route('**/api/network/conversations/requests', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/conversations?*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/messages/settings', route =>
    route.fulfill({ json: { readReceipts: true, typing: true, presence: true, requests: 'EVERYONE' } })
  );
  await page.route('**/api/network/tags/trending', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/tags', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/suggestions*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/communities?*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/events?*', route => route.fulfill({ json: { items: [], more: false } }));
  await page.route('**/api/network/feed/missions*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
  await page.route('**/api/network/stream*', route => route.abort());
}

test.describe('Pass 15 extended end-to-end flows', () => {
  test('1. Archive bulk restore and confirmed bulk delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let projects = [
      {
        id: 201,
        role: 'Archived Cloud Lead',
        status: 'ABANDONED',
        lostReason: 'RATE',
        archivedAt: '2026-12-20T10:00:00Z',
        dailyRate: 650,
        clientId: 3,
        clientName: 'Acme Corp',
        freelanceId: 1,
        version: 2
      },
      {
        id: 202,
        role: 'Archived Staff SRE',
        status: 'NO_RESPONSE',
        archivedAt: '2026-12-21T10:00:00Z',
        dailyRate: 700,
        clientId: 3,
        clientName: 'Acme Corp',
        freelanceId: 1,
        version: 4
      }
    ];
    const restoredIds: number[] = [];
    const deletedIds: number[] = [];

    await page.route('**/api/projects/by-freelance/1', route => route.fulfill({ json: projects }));
    await page.route('**/api/projects/bulk', async route => {
      const body = route.request().postDataJSON() as { projectIds: number[]; action: string };
      if (body.action === 'RESTORE') {
        restoredIds.push(...body.projectIds);
        projects = projects.map(p => body.projectIds.includes(p.id) ? { ...p, archivedAt: undefined as unknown as string } : p);
      }
      await route.fulfill({ json: { updated: body.projectIds.length } });
    });
    await page.route('**/api/projects/202', async route => {
      if (route.request().method() === 'DELETE') {
        deletedIds.push(202);
        projects = projects.filter(p => p.id !== 202);
        await route.fulfill({ status: 204, body: '' });
      }
    });

    await page.goto('/archive');
    await page.waitForLoadState('networkidle');
    await expect(page.getByText('Archived Cloud Lead')).toBeVisible();
    await expect(page.getByText('Archived Staff SRE')).toBeVisible();

    // Select Archived Cloud Lead and bulk restore
    await page.locator('.archive-card', { hasText: 'Archived Cloud Lead' }).locator('mat-checkbox input[type="checkbox"]').check({ force: true });
    await expect(page.locator('[data-archive-bulk]')).toBeVisible();
    await page.locator('[data-archive-bulk-restore]').click();
    await expect.poll(() => restoredIds).toEqual([201]);

    // Select Archived Staff SRE and bulk delete after confirmation
    await page.locator('.archive-card', { hasText: 'Archived Staff SRE' }).locator('mat-checkbox input[type="checkbox"]').check({ force: true });
    await page.locator('[data-archive-bulk-delete]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();
    await expect.poll(() => deletedIds).toEqual([202]);
  });

  test('2. Invoice duplicate, PDF download and yearly register CSV export', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const invoice = {
      id: 301,
      freelanceId: 1,
      clientId: 3,
      clientName: 'Acme Corp',
      kind: 'INVOICE',
      status: 'ISSUED',
      number: 'F2026-0042',
      issueDate: '2026-06-01',
      dueDate: '2026-07-01',
      periodStart: '2026-05-01',
      periodEnd: '2026-05-31',
      currency: 'EUR',
      language: 'EN',
      lines: [{ description: 'Architecture consulting', quantity: 10, unitPrice: 700, vatRate: 20 }],
      totalExcludingVat: 7000,
      totalVat: 1400,
      total: 8400,
      version: 2
    };
    let pdfDownloaded = false;
    let registerExported = false;
    let duplicated = false;

    await page.route('**/api/clients/by-freelance/1', route => route.fulfill({ json: [ACME_CLIENT] }));
    await page.route('**/api/invoices/by-freelance/1', route => route.fulfill({ json: [invoice] }));
    await page.route('**/api/invoices/301/pdf', async route => {
      pdfDownloaded = true;
      await route.fulfill({ status: 200, contentType: 'application/pdf', body: Buffer.from('%PDF-1.4\n') });
    });
    await page.route('**/api/invoices/export/2026*', async route => {
      if (route.request().url().includes('format=REGISTER')) {
        registerExported = true;
      }
      await route.fulfill({ status: 200, contentType: 'text/csv', body: 'number,total\nF2026-0042,8400\n' });
    });
    await page.route('**/api/invoices', async route => {
      if (route.request().method() === 'POST') {
        duplicated = true;
        await route.fulfill({ status: 201, json: { ...invoice, id: 302, status: 'DRAFT', number: null, version: 0 } });
      }
    });

    await page.goto('/invoices');
    await page.waitForLoadState('networkidle');

    // Download PDF from row actions menu
    await page.locator('[data-invoice="301"] button[aria-haspopup="menu"]').click();
    await page.getByRole('menuitem', { name: /pdf/i }).click();
    await expect.poll(() => pdfDownloaded).toBe(true);

    // Duplicate opens draft dialog prefilled and submits
    await page.locator('[data-invoice="301"] button[aria-haspopup="menu"]').click();
    await page.locator('[data-invoice-duplicate]').click();
    await expect(page.locator('mat-dialog-container')).toBeVisible();
    await page.locator('mat-dialog-container button[type="submit"]').click();
    await expect.poll(() => duplicated).toBe(true);

    // Export yearly register CSV
    await page.locator('[data-export-invoices]').click();
    await page.locator('[data-export-year="2026"]').hover();
    await page.locator('[data-export-register]').click();
    await expect.poll(() => registerExported).toBe(true);
  });

  test('3. Quote duplicate and billing style preview', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const quote = {
      id: 401,
      freelanceId: 1,
      clientId: 3,
      clientName: 'Acme Corp',
      status: 'SENT',
      number: 'D2026-0011',
      sentOn: '2026-06-01',
      validUntil: '2026-07-01',
      validityDays: 30,
      currency: 'EUR',
      language: 'EN',
      lines: [{ description: 'Platform audit', quantity: 5, unitPrice: 800, vatRate: 20 }],
      totalExcludingVat: 4000,
      totalVat: 800,
      total: 4800,
      version: 2
    };
    let duplicatedQuote = false;
    let previewCalled = false;

    await page.route('**/api/clients/by-freelance/1', route => route.fulfill({ json: [ACME_CLIENT] }));
    await page.route('**/api/quotes', async route => {
      if (route.request().method() === 'GET') {
        await route.fulfill({ json: [quote] });
      } else if (route.request().method() === 'POST') {
        duplicatedQuote = true;
        await route.fulfill({ status: 201, json: { ...quote, id: 402, status: 'DRAFT', number: null, version: 0 } });
      }
    });
    await page.route('**/api/invoices/style-preview*', async route => {
      previewCalled = true;
      await route.fulfill({
        status: 200,
        contentType: 'image/png',
        headers: { 'X-Preview-Pages': '1' },
        body: ONE_PX_PNG
      });
    });

    await page.goto('/quotes');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-quote="401"] button[aria-haspopup="menu"]').click();
    await page.locator('[data-quote-duplicate]').click();
    await expect(page.locator('mat-dialog-container')).toBeVisible();
    await page.locator('mat-dialog-container button[type="submit"]').click();
    await expect.poll(() => duplicatedQuote).toBe(true);

    await page.goto('/profile?tab=billing');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-billing-preview-button]').click();
    await expect.poll(() => previewCalled, { timeout: 10000 }).toBe(true);
  });

  test('4. Activity report PDF download, validation link renew and invoice-from-report', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const wonProject = {
      id: 501,
      role: 'Lead Platform Architect',
      status: 'WON',
      dailyRate: 700,
      clientId: 3,
      clientName: 'Acme Corp',
      freelanceId: 1,
      startDate: '2026-01-01',
      version: 1
    };
    const submittedReport = {
      id: 51,
      projectId: 501,
      year: 2026,
      month: 6,
      status: 'SUBMITTED',
      dailyRate: 700,
      workedDays: 18,
      days: [{ date: '2026-06-01', kind: 'WORKED', unit: 1 }],
      publicHolidays: [],
      comment: 'Sprint delivery',
      submittedAt: '2026-06-30T10:00:00Z',
      linkExpiresAt: '2027-02-01T00:00:00Z',
      validatorContactId: 11,
      validatorName: 'Alice Sponsor',
      version: 3
    };
    let pdfRequested = false;
    let renewRequested = false;
    let invoicedFromReport = false;

    await page.route('**/api/projects/501', route => route.fulfill({ json: wonProject }));
    await page.route('**/api/projects/501/activity-reports', route => route.fulfill({ json: [submittedReport] }));
    await page.route('**/api/projects/501/activity-reports/*/*', async route => {
      if (route.request().method() === 'GET') {
        await route.fulfill({ json: submittedReport });
      }
    });
    await page.route('**/api/projects/501/activity-reports/*/*/pdf*', async route => {
      pdfRequested = true;
      await route.fulfill({ status: 200, contentType: 'application/pdf', body: Buffer.from('%PDF-1.4\n') });
    });
    await page.route('**/api/projects/501/activity-reports/*/*/link*', async route => {
      renewRequested = true;
      await route.fulfill({ json: { token: 'renewed-token-15', expiresAt: '2027-02-01T00:00:00Z', report: { ...submittedReport, version: 4 } } });
    });
    await page.route('**/api/invoices/from-report', async route => {
      invoicedFromReport = true;
      await route.fulfill({ status: 201, json: { id: 901, status: 'DRAFT', clientId: 3, clientName: 'Acme Corp', total: 12600, lines: [] } });
    });

    await page.goto('/projects/501');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-report-status]')).toBeVisible();

    await page.getByRole('button', { name: /pdf/i }).first().click();
    await expect.poll(() => pdfRequested).toBe(true);

    await page.locator('app-activity-report-card button', { hasText: /new link|renew/i }).first().click();
    await expect.poll(() => renewRequested).toBe(true);
    await expect(page.locator('[data-validation-link]')).toHaveValue(/renewed-token-15/);

    await page.locator('[data-invoice-report]').click();
    await expect.poll(() => invoicedFromReport).toBe(true);
  });

  test('5. Offer feed bulk selection bar save and hide', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const offersPage = {
      content: [
        {
          id: 601,
          title: 'Principal Java Architect',
          company: 'Acme Tech',
          city: 'Paris',
          rateMin: 700,
          rateMax: 800,
          skills: ['Java', 'Kafka'],
          matchedSkills: ['Java'],
          site: 'FREEWORK',
          publishedAt: '2027-01-01T08:00:00Z',
          datePrecision: 'EXACT',
          saved: false,
          hidden: false,
          seen: false
        },
        {
          id: 602,
          title: 'Staff Angular Lead',
          company: 'Beta Digital',
          city: 'Lyon',
          rateMin: 650,
          rateMax: 750,
          skills: ['Angular', 'TypeScript'],
          matchedSkills: ['Angular'],
          site: 'FREEWORK',
          publishedAt: '2027-01-01T07:00:00Z',
          datePrecision: 'EXACT',
          saved: false,
          hidden: false,
          seen: false
        }
      ],
      page: 0,
      size: 20,
      totalElements: 2,
      totalPages: 1,
      distanceAvailable: false,
      matchAvailable: true
    };
    const bulkCalls: Array<Record<string, unknown>> = [];

    await page.route('**/api/users/capabilities', route =>
      route.fulfill({ json: { admin: false, features: { SOCIAL_NETWORK: true, OFFER_FEED: true, PUBLIC_PROFILES: true } } })
    );
    await page.route(url => url.pathname.endsWith('/api/offers'), route => route.fulfill({ json: offersPage }));
    await page.route('**/api/offers/regions', route => route.fulfill({ json: [] }));
    await page.route('**/api/offers/sites*', route => route.fulfill({ json: [] }));
    await page.route('**/api/offers/saved-searches', route => route.fulfill({ json: [] }));
    await page.route('**/api/offers/block-suggestions', route => route.fulfill({ json: [] }));
    await page.route('**/api/offers/word-suggestions', route => route.fulfill({ json: [] }));
    await page.route('**/api/offers/states', async route => {
      const body = route.request().postDataJSON() as { offerIds: number[]; saved?: boolean; hidden?: boolean };
      bulkCalls.push(body as Record<string, unknown>);
      await route.fulfill({
        json: body.offerIds.map(offerId => ({ offerId, saved: !!body.saved, hidden: !!body.hidden, seen: true }))
      });
    });

    await page.goto('/offers');
    await page.waitForLoadState('networkidle');
    await expect(page.getByText('Principal Java Architect')).toBeVisible();

    // Select first offer -> selection bar appears -> select all page -> bulk save
    await page.locator('app-offer-card mat-checkbox input[type="checkbox"]').first().check({ force: true });
    await expect(page.locator('[data-selection-bar]')).toBeVisible();
    await page.locator('[data-select-page] input[type="checkbox"]').click({ force: true });
    await page.locator('[data-bulk-save]').click();
    await expect.poll(() => bulkCalls.length).toBe(1);
    expect(bulkCalls[0]['saved']).toBe(true);

    // Select again and bulk hide
    await page.locator('app-offer-card mat-checkbox input[type="checkbox"]').first().check({ force: true });
    await page.locator('[data-bulk-hide]').click();
    await expect.poll(() => bulkCalls.length).toBe(2);
    expect(bulkCalls[1]['hidden']).toBe(true);
  });

  test('6. Project attachment rename and journal exchange edit and confirmed delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const project = {
      id: 701,
      role: 'Staff Security Engineer',
      status: 'INTERVIEW',
      dailyRate: 750,
      clientId: 3,
      clientName: 'Acme Corp',
      freelanceId: 1,
      version: 1
    };
    let attachments = [
      { id: 71, projectId: 701, fileName: 'old-spec.pdf', contentType: 'application/pdf', size: 12000, createdAt: '2026-12-20T10:00:00Z', version: 1 }
    ];
    let exchanges = [
      {
        id: 81,
        contactId: 11,
        contactName: 'Alice Sponsor',
        projectId: 701,
        channel: 'CALL',
        direction: 'INCOMING',
        summary: 'Initial scoping call',
        occurredOn: '2026-12-21',
        version: 1
      }
    ];
    let renamedTo = '';
    let exchangeUpdated = '';
    let exchangeDeleted = false;

    await page.route('**/api/contacts/by-client/3', route =>
      route.fulfill({ json: [{ id: 11, firstName: 'Alice', lastName: 'Sponsor', email: 'alice@acme.fr', clientId: 3 }] })
    );
    await page.route('**/api/projects/701', route => route.fulfill({ json: project }));
    await page.route('**/api/projects/701/attachments', route => route.fulfill({ json: attachments }));
    await page.route('**/api/projects/attachments/71', async route => {
      if (route.request().method() === 'PATCH') {
        const body = route.request().postDataJSON() as { fileName: string };
        renamedTo = body.fileName;
        attachments = [{ ...attachments[0], fileName: body.fileName, version: 2 }];
        await route.fulfill({ json: attachments[0] });
      }
    });
    await page.route('**/api/projects/701/notes', route => route.fulfill({ json: [] }));
    await page.route('**/api/projects/701/interactions', route => route.fulfill({ json: exchanges }));
    await page.route('**/api/contacts/11/interactions/81', async route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as { summary: string };
        exchangeUpdated = body.summary;
        exchanges = [{ ...exchanges[0], summary: body.summary, version: 2 }];
        await route.fulfill({ json: exchanges[0] });
      } else if (route.request().method() === 'DELETE') {
        exchangeDeleted = true;
        exchanges = [];
        await route.fulfill({ status: 204, body: '' });
      }
    });

    await page.goto('/projects/701');
    await page.waitForLoadState('networkidle');

    // Rename attachment
    await page.locator('[data-attachment-rename]').first().click();
    await page.locator('[data-attachment-rename-input]').fill('final-spec.pdf');
    await page.locator('[data-attachment-rename-save]').click();
    await expect.poll(() => renamedTo).toBe('final-spec.pdf');

    // Edit journal exchange
    await page.locator('[data-journal-exchange="81"] [data-journal-exchange-edit]').click();
    const editBox = page.locator('app-project-journal textarea[formcontrolname="summary"]').first();
    await editBox.fill('Updated scoping call notes');
    await page.locator('app-project-journal button[type="submit"]').first().click();
    await expect.poll(() => exchangeUpdated).toBe('Updated scoping call notes');

    // Delete journal exchange with confirmation
    await page.locator('[data-journal-exchange="81"] [data-journal-exchange-delete]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();
    await expect.poll(() => exchangeDeleted).toBe(true);
  });

  test('7. Project form inline client and source creation', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let createdClientName = '';
    let createdSourceName = '';

    await page.route('**/api/clients', async route => {
      if (route.request().method() === 'POST') {
        const body = route.request().postDataJSON() as { companyName: string };
        createdClientName = body.companyName;
        await route.fulfill({ status: 201, json: { id: 99, companyName: body.companyName, city: 'Paris', isFinal: true, freelanceId: 1 } });
      } else {
        await route.fallback();
      }
    });
    await page.route('**/api/sources', async route => {
      if (route.request().method() === 'POST') {
        const body = route.request().postDataJSON() as { name: string };
        createdSourceName = body.name;
        await route.fulfill({ status: 201, json: { id: 88, name: body.name, type: 'JOB_BOARD', freelanceId: 1 } });
      } else {
        await route.fallback();
      }
    });

    await page.goto('/projects/new');
    await page.waitForLoadState('networkidle');

    // Inline client creation (verifying aria-expanded toggle from Batch DR)
    const addClientBtn = page.locator('[data-inline-add-client]');
    await expect(addClientBtn).toHaveAttribute('aria-expanded', 'false');
    await addClientBtn.click();
    await expect(addClientBtn).toHaveAttribute('aria-expanded', 'true');
    await page.locator('[data-inline-client-name]').fill('Inline Ventures');
    await page.locator('[data-inline-client-save]').click();
    await expect.poll(() => createdClientName).toBe('Inline Ventures');

    // Inline source creation
    await page.locator('[data-inline-add-source]').click();
    await page.locator('[data-inline-source-name]').fill('Direct Referral');
    await page.locator('[data-inline-source-save]').click();
    await expect.poll(() => createdSourceName).toBe('Direct Referral');
  });

  test('8. AI fit dialog analysis and note write-back', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const project = {
      id: 801,
      role: 'Principal Backend Engineer',
      status: 'IDENTIFIED',
      dailyRate: 720,
      clientId: 3,
      clientName: 'Acme Corp',
      freelanceId: 1,
      version: 1
    };
    let fitCalled = false;
    let noteAdded = '';

    await page.route('**/api/projects/801', route => route.fulfill({ json: project }));
    await page.route('**/api/ai/status', route =>
      route.fulfill({ json: { enabled: true, ownKey: false, used: 1, limit: 100, model: 'claude-sonnet' } })
    );
    await page.route('**/api/ai/fit', async route => {
      fitCalled = true;
      await route.fulfill({
        json: {
          score: 86,
          verdict: 'Strong technical alignment on Java and cloud architecture.',
          pros: ['Matches Java 25 stack', 'Above target rate'],
          cons: ['2 days on-site required'],
          softCriteria: [],
          questions: ['Confirm team topology and on-call expectations'],
          rateAdvice: '720 EUR is competitive for Paris.',
          suggestedRate: 720
        }
      });
    });
    await page.route('**/api/projects/801/notes', async route => {
      if (route.request().method() === 'POST') {
        const body = route.request().postDataJSON() as { content: string };
        noteAdded = body.content;
        await route.fulfill({ status: 201, json: { id: 901, projectId: 801, content: body.content, createdAt: '2027-01-01T10:00:00Z' } });
      } else {
        await route.fulfill({ json: [] });
      }
    });

    await page.goto('/projects/801');
    await page.waitForLoadState('networkidle');

    await page.locator('[data-ai-fit-open]').click();
    await expect(page.locator('mat-dialog-container')).toBeVisible();
    const runFitBtn = page.locator('mat-dialog-container button[color="primary"]').first();
    if (await runFitBtn.isVisible().catch(() => false)) {
      await runFitBtn.click();
    }
    await expect.poll(() => fitCalled).toBe(true);
    await expect(page.getByText('Strong technical alignment on Java and cloud architecture.')).toBeVisible();

    const saveNoteBtn = page.locator('mat-dialog-container button', { hasText: /note|journal/i }).first();
    if (await saveNoteBtn.isVisible().catch(() => false)) {
      await saveNoteBtn.click();
      await expect.poll(() => noteAdded.length).toBeGreaterThan(0);
    }
  });

  test('9. Network member mute, post repost and private community join-request decline', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let muted = false;
    let repostText = '';
    let declinedHandle = '';

    const memberPagePayload = () => ({
      card: PEER_CARD,
      followers: 12,
      following: 8,
      sharedSkills: ['Java'],
      followed: true,
      followsYou: true,
      own: false,
      muted,
      blocked: false,
      privateCard: false,
      requested: false,
      pinnedPostId: null,
      messageable: true
    });

    await page.route('**/api/network/members/claire_d/page', route => route.fulfill({ json: memberPagePayload() }));
    await page.route('**/api/network/members/claire_d/about', route =>
      route.fulfill({ json: { bio: 'Kotlin specialist', showMissions: false, missions: [] } })
    );
    await page.route('**/api/network/members/claire_d/mutual', route => route.fulfill({ json: { count: 0, members: [] } }));
    await page.route('**/api/network/members/claire_d/recommendations', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/members/claire_d/views', route => route.fulfill({ status: 204, body: '' }));
    await page.route('**/api/network/members/claire_d/posts*', route =>
      route.fulfill({
        json: {
          posts: [
            {
              id: 910,
              author: PEER_CARD,
              text: 'Sharing my latest Kafka architecture notes.',
              kind: 'POST',
              createdAt: '2027-01-01T09:00:00Z',
              own: false,
              likes: 3,
              liked: false,
              comments: 0,
              reposts: 0,
              bookmarked: false
            }
          ],
          page: 0,
          more: false
        }
      })
    );
    await page.route('**/api/network/members/claire_d/mute', async route => {
      muted = route.request().method() === 'PUT';
      await route.fulfill({ json: memberPagePayload() });
    });
    await page.route('**/api/network/posts/910/reposts', async route => {
      const body = route.request().postDataJSON() as { text: string };
      repostText = body.text;
      await route.fulfill({
        status: 201,
        json: { id: 911, author: ME_CARD, text: body.text, kind: 'POST', createdAt: '2027-01-01T10:00:00Z', own: true, likes: 0, comments: 0, reposts: 0 }
      });
    });
    await page.route('**/api/network/confidentiality', route => route.fulfill({ json: [] }));

    await page.goto('/m/claire_d');
    await page.waitForLoadState('networkidle');

    // Repost with comment
    await page.locator('[data-repost]').first().click();
    await page.locator('[data-repost-text]').fill('Great Kafka write-up!');
    await page.locator('[data-repost-send]').click();
    await expect.poll(() => repostText).toBe('Great Kafka write-up!');

    // Mute member
    await page.locator('app-member-page button[aria-haspopup="menu"]').first().click();
    await page.locator('[data-mute]').click();
    await expect.poll(() => muted).toBe(true);
    await expect(page.locator('[data-muted]')).toBeVisible();

    // Private community join-request decline
    await page.route('**/api/network/communities/java-guild', route =>
      route.fulfill({
        json: {
          community: {
            slug: 'java-guild',
            name: 'Java Guild',
            description: 'Private Java architects',
            members: 5,
            joined: true,
            moderator: true,
            privateCommunity: true,
            requested: false,
            version: 1
          },
          moderators: [ME_CARD],
          creator: true,
          pinnedPostId: null
        }
      })
    );
    await page.route('**/api/network/communities/java-guild/posts*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
    await page.route('**/api/network/communities/java-guild/members', route => route.fulfill({ json: [{ member: ME_CARD, moderator: true }] }));
    await page.route('**/api/network/communities/java-guild/banned', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/communities/java-guild/requests', route => route.fulfill({ json: [PEER_CARD] }));
    await page.route('**/api/network/communities/java-guild/requests/claire_d', async route => {
      if (route.request().method() === 'DELETE') {
        declinedHandle = 'claire_d';
        await route.fulfill({ json: [] });
      }
    });

    await page.goto('/network/communities/java-guild');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-community-tab-requests]').click();
    await page.locator('[data-community-decline="claire_d"]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();
    await expect.poll(() => declinedHandle).toBe('claire_d');
  });

  test('10. Company Reputation Hub search, helpful review vote and watchlist unwatch', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const summary = {
      companyKey: 'acme-corp',
      companyName: 'Acme Corp',
      siren: null,
      kind: 'CLIENT',
      reviewCount: 4,
      missionCount: 4,
      interviewCount: 0,
      missionOverall: 4.5,
      paymentAverage: 4.8,
      rateAverage: 4.4,
      interviewOverall: null,
      wouldWorkAgainPercent: 90,
      verifiedBillingCount: 2,
      paymentDays: 32,
      marginLow: null,
      marginHigh: null,
      offerRate: null,
      negativeSignalCount: 0,
      topRedFlags: [],
      inMyCrm: false,
      myClientId: null
    };
    let searched = false;
    let unwatched = false;
    let helpfulVoted = false;

    await page.route('**/api/network/companies/leaderboards', route =>
      route.fulfill({ json: { fastestPaying: [summary], topRatedClients: [summary], mostTransparentEsns: [], redFlagWatchlist: [] } })
    );
    await page.route('**/api/network/companies/watchlist', route =>
      route.fulfill({
        json: unwatched
          ? []
          : [{ companyKey: 'acme-corp', companyName: 'Acme Corp', siren: null, kind: 'CLIENT', watchedAt: '2026-12-01T10:00:00Z', summary }]
      })
    );
    await page.route(url => url.pathname.endsWith('/api/network/companies'), async route => {
      searched = true;
      await route.fulfill({ json: [summary] });
    });
    await page.route('**/api/network/companies/watchlist/acme-corp', async route => {
      if (route.request().method() === 'DELETE') {
        unwatched = true;
        await route.fulfill({ status: 204, body: '' });
      }
    });
    await page.route('**/api/network/companies/acme-corp', route =>
      route.fulfill({
        json: {
          summary,
          missionAverages: {
            paymentTimeliness: 4.8,
            rateFairness: 4.4,
            communication: 4.6,
            technicalEnvironment: 4.5,
            overall: 4.5
          },
          interviewAverages: {
            processSpeed: null,
            transparency: null,
            respect: null,
            overall: null
          },
          trend: null,
          tjmBrackets: [],
          reviews: [
            {
              id: 951,
              kind: 'CLIENT',
              reviewType: 'MISSION',
              companyName: 'Acme Corp',
              rating: 5,
              wouldWorkAgain: true,
              comment: 'Fast payment and clear technical roadmap.',
              createdAt: '2026-12-15T10:00:00Z',
              helpfulCount: helpfulVoted ? 2 : 1,
              helpfulVotedByMe: helpfulVoted
            }
          ],
          esnScorecard: null,
          openData: null,
          externalLinks: []
        }
      })
    );
    await page.route('**/api/network/reviews/951/helpful', async route => {
      helpfulVoted = true;
      await route.fulfill({ json: { helpfulCount: 2, votedByMe: true } });
    });

    await page.goto('/network/companies');
    await page.waitForLoadState('networkidle');

    // Search directory
    await page.locator('[data-hub-search]').fill('Acme');
    await page.locator('[data-hub-search-btn]').click();
    await expect.poll(() => searched).toBe(true);
    await expect(page.locator('[data-company-card="acme-corp"]')).toBeVisible();

    // Switch to Watchlist tab and unwatch (confirmed via dialog)
    await page.getByRole('tab', { name: /watch|suivi/i }).click();
    await page.locator('[data-watched-card="acme-corp"] [data-unwatch-card]').click();
    await page.getByRole('dialog').getByRole('button', { name: /Ne plus suivre|Unwatch/i }).click();
    await expect.poll(() => unwatched).toBe(true);

    // Navigate to company profile and vote helpful
    await page.goto('/network/companies/acme-corp');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-profile-review="951"] [data-profile-helpful]').click();
    await expect.poll(() => helpfulVoted).toBe(true);
  });

  test('11. Profile privacy messaging toggles and billing asset removals', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let messagingUpdated: Record<string, unknown> | null = null;
    let logoRemoved = false;
    let letterheadRemoved = false;
    let fontRemoved = false;

    const billingPayload = () => ({
      companyName: 'Swirl Studio SASU',
      siret: '12345678900012',
      vatExempt: false,
      vatRate: 20,
      complete: true,
      logoId: logoRemoved ? null : 1,
      letterheadId: letterheadRemoved ? null : 2,
      fontFileId: fontRemoved ? null : 3,
      font: fontRemoved ? 'SANS' : 'CUSTOM',
      fontFamily: fontRemoved ? null : 'Inter Custom',
      version: 3
    });

    await page.route('**/api/network/messages/settings', async route => {
      if (route.request().method() === 'PUT') {
        messagingUpdated = route.request().postDataJSON() as Record<string, unknown>;
        await route.fulfill({ json: messagingUpdated });
      } else {
        await route.fulfill({ json: { readReceipts: true, typing: true, presence: true, requests: 'EVERYONE' } });
      }
    });
    await page.route('**/api/network/page-views*', route =>
      route.fulfill({ json: { privateViewing: false, count: 0, viewers: [], page: 0, more: false } })
    );
    await page.route('**/api/users/billing', route => route.fulfill({ json: billingPayload() }));
    await page.route('**/api/users/billing/logos/*', route =>
      route.fulfill({ status: 200, contentType: 'image/png', body: ONE_PX_PNG })
    );
    await page.route('**/api/invoices/style-preview*', route =>
      route.fulfill({ status: 200, contentType: 'image/png', headers: { 'X-Preview-Pages': '1' }, body: ONE_PX_PNG })
    );
    await page.route('**/api/users/billing/logo*', async route => {
      if (route.request().method() === 'DELETE') {
        logoRemoved = true;
        await route.fulfill({ json: billingPayload() });
      }
    });
    await page.route('**/api/users/billing/letterhead*', async route => {
      if (route.request().method() === 'DELETE') {
        letterheadRemoved = true;
        await route.fulfill({ json: billingPayload() });
      }
    });
    await page.route('**/api/users/billing/font*', async route => {
      if (route.request().method() === 'DELETE') {
        fontRemoved = true;
        await route.fulfill({ json: billingPayload() });
      }
    });

    await page.goto('/profile?tab=privacy');
    await page.waitForLoadState('networkidle');
    const readReceiptToggle = page.locator('[data-privacy-switch="readReceipts"] button[role="switch"]');
    await readReceiptToggle.click();
    await expect.poll(() => messagingUpdated !== null).toBe(true);
    expect(messagingUpdated?.['readReceipts']).toBe(false);

    await page.goto('/profile?tab=billing');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-billing-logo-remove]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();
    await expect.poll(() => logoRemoved).toBe(true);

    await page.locator('[data-billing-letterhead-remove]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();
    await expect.poll(() => letterheadRemoved).toBe(true);

    await page.locator('[data-billing-font-remove]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();
    await expect.poll(() => fontRemoved).toBe(true);
  });

  test('12. Directory CSV and vCard exports on Clients and Contacts', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.goto('/clients');
    await page.waitForLoadState('networkidle');
    const clientsDownload = page.waitForEvent('download');
    await page.locator('[data-clients-export-csv]').click();
    expect((await clientsDownload).suggestedFilename()).toMatch(/\.csv$/i);

    await page.goto('/contacts');
    await page.waitForLoadState('networkidle');
    await page.getByRole('button', { name: /export/i }).first().click();
    const contactsCsv = page.waitForEvent('download');
    await page.locator('[data-contacts-export-csv]').click();
    expect((await contactsCsv).suggestedFilename()).toMatch(/\.csv$/i);

    await page.getByRole('button', { name: /export/i }).first().click();
    const contactsVcard = page.waitForEvent('download');
    await page.locator('[data-contacts-export-vcard]').click();
    expect((await contactsVcard).suggestedFilename()).toMatch(/\.vcf$/i);
  });
});
