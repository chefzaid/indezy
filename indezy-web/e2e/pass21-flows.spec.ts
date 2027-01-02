import { Page } from '@playwright/test';
import { expect, test } from './fixtures';
import { emptyDashboardStats, mockWorkspaceSession } from './helpers/workspace';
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

async function confirmDialog(page: Page): Promise<void> {
  const dialog = page.locator('mat-dialog-container').last();
  await expect(dialog).toBeVisible();
  await dialog.locator('mat-dialog-actions button').last().click();
}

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
        contactSuggestions: true,
        version: 1
      }
    })
  );
  await page.route('**/api/network/notifications/unread', route => route.fulfill({ json: { unread: 0 } }));
  await page.route('**/api/network/conversations/unread', route => route.fulfill({ json: { conversations: 0 } }));
  await page.route('**/api/network/conversations/requests', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/conversations?*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/messages/settings', route =>
    route.fulfill({ json: { readReceipts: true, typing: true, presence: true, requests: 'EVERYONE', version: 1 } })
  );
  await page.route('**/api/network/tags/trending', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/tags', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/suggestions', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/communities?*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/events*', route => route.fulfill({ json: { meetups: [], page: 0, more: false } }));
  await page.route('**/api/network/feed/missions*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
  await page.route('**/api/network/stream*', route => route.abort());
  await page.route('**/api/network/esn-scorecards*', route => route.fulfill({ json: { companies: [], threshold: 5, sharing: true } }));
  await page.route('**/api/network/activity', route =>
    route.fulfill({ json: { postsThisWeek: 0, reachedThisWeek: 0, followersLast30Days: 0, missionsPassed: 0, missionsTaken: 0 } })
  );
}

test.describe('Pass 21 extended end-to-end flows', () => {
  test('1. Project List Advanced Filters filter by middleman, pricing model, lost reason & favorites and clear filters', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/projects/by-freelance/1*', route =>
      route.fulfill({
        json: [
          {
            id: 101,
            role: 'Principal Java Architect',
            status: 'INTERVIEW',
            pricingKind: 'REGIE',
            dailyRate: 850,
            workMode: 'REMOTE',
            clientId: 10,
            clientName: 'Acme Corp',
            middlemanName: 'Nova ESN',
            favorite: true,
            freelanceId: 1,
            version: 1
          },
          {
            id: 102,
            role: 'Fixed-Price Cloud Audit',
            status: 'LOST',
            pricingKind: 'FORFAIT',
            fixedBudget: 18000,
            dailyRate: 0,
            workMode: 'HYBRID',
            clientId: 11,
            clientName: 'Beta Bank',
            middlemanName: 'Orion Consulting',
            lostReason: 'RATE_TOO_HIGH',
            favorite: false,
            freelanceId: 1,
            version: 1
          }
        ]
      })
    );

    await page.goto('/projects');
    await expect(page.getByText('Principal Java Architect')).toBeVisible();
    await expect(page.getByText('Fixed-Price Cloud Audit')).toBeVisible();

    await page.locator('.advanced-filters mat-expansion-panel-header').click();

    await page.locator('[data-filter-middleman] input').fill('Orion');
    await expect(page.getByText('Fixed-Price Cloud Audit')).toBeVisible();
    await expect(page.getByText('Principal Java Architect')).toHaveCount(0);

    await page.locator('[data-filter-pricing] mat-select').click();
    await page.getByRole('option', { name: /Fixed price|Forfait/i }).click();
    await expect(page.getByText('Fixed-Price Cloud Audit')).toBeVisible();

    await page.locator('[data-filter-lost-reason] mat-select').click();
    await page.locator('mat-option').nth(1).click();
    await page.locator('[data-filter-lost-reason] mat-select').click();
    await page.getByRole('option', { name: /^All$/i }).click();
    await expect(page.getByText('Fixed-Price Cloud Audit')).toBeVisible();

    await page.locator('[data-filter-favorite] input').click();
    await expect(page.getByText('Fixed-Price Cloud Audit')).toHaveCount(0);

    await page.locator('.clear-filters-btn').click();
    await expect(page.getByText('Principal Java Architect')).toBeVisible();
    await expect(page.getByText('Fixed-Price Cloud Audit')).toBeVisible();
  });

  test('2. Project Detail AI Message Dialog drafts, edits, copies and hands off to Send from Indezy', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/contacts/emails/status', route =>
      route.fulfill({ json: { available: true, from: 'workspace@indezy.test', sentLast24Hours: 0, dailyLimit: 50 } })
    );
    await page.route('**/api/users/cv-profiles*', route => route.fulfill({ json: [] }));
    await page.route('**/api/users/cv/info', route => route.fulfill({ status: 204, body: '' }));
    await page.route('**/api/users/email-templates*', route => route.fulfill({ json: [] }));
    await page.route('**/api/contacts/by-client/*', route =>
      route.fulfill({
        json: [{ id: 301, firstName: 'Claire', lastName: 'Martin', email: 'claire@acme.test', clientId: 3, freelanceId: 1 }]
      })
    );

    let draftPayload: Record<string, unknown> | null = null;
    await page.route('**/api/ai/message', route => {
      draftPayload = route.request().postDataJSON() as Record<string, unknown>;
      return route.fulfill({
        json: {
          subject: 'Follow-up on Java Architect role',
          body: 'Hello Claire,\n\nChecking in after our technical interview.\n\nBest regards'
        }
      });
    });

    await page.goto('/projects/42');
    await page.locator('[data-ai-message]').click();
    await expect(page.locator('[data-ai-message-kind]')).toBeVisible();

    await page.locator('[data-ai-message-kind]').click();
    await page.locator('mat-option').nth(1).click();
    await page.locator('[data-ai-message-notes]').fill('Mention availability starting next Monday.');
    await page.locator('[data-ai-message-write]').click();

    await expect.poll(() => draftPayload).not.toBeNull();
    await expect(page.locator('[data-ai-message-subject]')).toHaveValue('Follow-up on Java Architect role');
    await page.locator('[data-ai-message-body]').fill('Hello Claire,\n\nFollowing up — available next Monday.');
    await page.locator('[data-ai-message-copy]').click();

    await page.locator('[data-ai-message-send]').click();
    const emailDialog = page.locator('mat-dialog-container').last();
    await expect(emailDialog.locator('input[formcontrolname="subject"]')).toHaveValue('Follow-up on Java Architect role');
    await expect(emailDialog.locator('textarea[formcontrolname="body"]')).toHaveValue('Hello Claire,\n\nFollowing up — available next Monday.');
  });

  test('3. Project Detail Activity Report Validator Dialog assigns inline secondary validator and clears validator', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/projects/42', route =>
      route.fulfill({
        json: {
          id: 42,
          role: 'Staff Java Consultant',
          status: 'WON',
          dailyRate: 780,
          workMode: 'HYBRID',
          clientId: 10,
          clientName: 'Acme Corp',
          freelanceId: 1,
          version: 7
        }
      })
    );
    const contacts = [
      { id: 301, firstName: 'Claire', lastName: 'Martin', email: 'claire@acme.test', clientId: 10, clientName: 'Acme Corp', freelanceId: 1 }
    ];
    await page.route('**/api/contacts/by-client/10*', route => route.fulfill({ json: contacts }));
    let createdSecondary = false;
    await page.route(/\/api\/contacts$/, route => {
      if (route.request().method() === 'POST') {
        createdSecondary = true;
        const body = route.request().postDataJSON() as Record<string, unknown>;
        const added = {
          id: 302,
          firstName: String(body['firstName'] ?? ''),
          lastName: String(body['lastName'] ?? ''),
          email: String(body['email'] ?? ''),
          clientId: 10,
          clientName: 'Acme Corp',
          freelanceId: 1
        };
        contacts.push(added);
        return route.fulfill({ status: 201, json: added });
      }
      return route.fulfill({ json: contacts });
    });

    let validatorState: { id?: number | null; name?: string | null; secondaryId?: number | null; secondaryName?: string | null } = {
      id: 301,
      name: 'Claire Martin',
      secondaryId: null,
      secondaryName: null
    };
    const buildReport = () => ({
      id: 55,
      projectId: 42,
      year: 2027,
      month: 1,
      status: 'DRAFT',
      workedDays: 18,
      days: [],
      publicHolidays: [],
      businessDays: 20,
      onsiteDays: 0,
      remoteDays: 18,
      absenceDays: 0,
      validatorContactId: validatorState.id,
      validatorContactName: validatorState.name,
      secondaryValidatorContactId: validatorState.secondaryId,
      secondaryValidatorContactName: validatorState.secondaryName,
      version: 2
    });
    await page.route('**/api/projects/42/activity-reports', route => route.fulfill({ json: [buildReport()] }));
    await page.route('**/api/projects/42/activity-reports/*/*/validator*', route => {
      const body = (route.request().postDataJSON() ?? {}) as { contactId?: number | null; secondaryContactId?: number | null };
      const primary = body.contactId ?? null;
      const secondary = body.secondaryContactId ?? null;
      if (!primary) {
        validatorState = { id: null, name: null, secondaryId: null, secondaryName: null };
      } else {
        validatorState = {
          id: Number(primary),
          name: 'Claire Martin',
          secondaryId: secondary ? Number(secondary) : null,
          secondaryName: secondary ? 'Lucas Bernard' : null
        };
      }
      return route.fulfill({ json: buildReport() });
    });
    await page.route('**/api/projects/42/activity-reports/*/*', route => route.fulfill({ json: buildReport() }));

    await page.goto('/projects/42');
    await expect(page.locator('[data-validator]')).toContainText('Claire Martin');
    await page.locator('[data-choose-validator]').click();
    await expect(page.locator('[data-validator-secondary]')).toBeVisible();

    await page.locator('[data-validator-secondary]').focus();
    await page.keyboard.press('Enter');
    await page.locator('[data-validator-secondary-new]').click();
    await page.locator('[data-validator-secondary-first-name]').fill('Lucas');
    await page.locator('[data-validator-secondary-email]').fill('lucas@acme.test');
    await page.locator('[data-validator-confirm]').click();

    await expect.poll(() => createdSecondary).toBe(true);
    await expect(page.locator('[data-validator]')).toContainText('Lucas Bernard');

    await page.locator('[data-choose-validator]').click();
    await page.locator('[data-validator-clear]').click();
    await expect(page.locator('[data-validator]')).not.toContainText('Claire Martin');
  });

  test('4. Project Detail CV Version Dossier downloads Named PDF and Anonymous DOCX', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/projects/42/cv-versions', route =>
      route.fulfill({
        json: [
          {
            id: 61,
            projectId: 42,
            label: 'Tailored Staff Java CV',
            language: 'EN',
            createdAt: '2027-01-02T09:00:00Z',
            wording: { headline: 'Staff Java Architect' },
            version: 1
          }
        ]
      })
    );
    await page.route('**/api/users/cv-shares*', route => route.fulfill({ json: [] }));

    const requested: string[] = [];
    await page.route('**/api/projects/42/cv-versions/61/dossier*', route => {
      const url = new URL(route.request().url());
      const layout = url.searchParams.get('layout') ?? 'NAMED';
      const format = url.searchParams.get('format') ?? 'PDF';
      requested.push(`${layout}-${format}`);
      const isDocx = format === 'DOCX';
      return route.fulfill({
        status: 200,
        contentType: isDocx
          ? 'application/vnd.openxmlformats-officedocument.wordprocessingml.document'
          : 'application/pdf',
        headers: {
          'Content-Disposition': `attachment; filename="cv.${isDocx ? 'docx' : 'pdf'}"`
        },
        body: Buffer.from(isDocx ? 'PK\x03\x04' : '%PDF-1.4\n%%EOF')
      });
    });

    await page.goto('/projects/42');
    await page.locator('[data-cv-version-menu="61"]').click();
    await page.locator('[data-cv-version-download="NAMED-PDF"]').click();
    await expect.poll(() => requested).toContain('NAMED-PDF');

    await page.locator('[data-cv-version-menu="61"]').click();
    await page.locator('[data-cv-version-download="ANONYMOUS-DOCX"]').click();
    await expect.poll(() => requested).toContain('ANONYMOUS-DOCX');
  });

  test('5. Kanban Quick Add creates inline client and adds FORFAIT fixed-price opportunity', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const clients = [{ id: 3, companyName: 'Acme', isFinal: true }];
    await page.route('**/api/clients/by-freelance/1*', route => route.fulfill({ json: clients }));
    let inlineClientCreated = false;
    await page.route(/\/api\/clients$/, route => {
      if (route.request().method() === 'POST') {
        inlineClientCreated = true;
        const body = route.request().postDataJSON() as Record<string, unknown>;
        const created = { id: 9, companyName: String(body['companyName']), isFinal: Boolean(body['isFinal']) };
        clients.push(created);
        return route.fulfill({ status: 201, json: created });
      }
      return route.fulfill({ json: clients });
    });

    const columnOrder = ['CONTACT', 'INTERVIEW', 'OFFER', 'LOST', 'WITHDRAWN', 'WON'];
    const cards: Record<string, unknown>[] = [];
    await page.route('**/api/projects/kanban/1*', route =>
      route.fulfill({
        json: {
          inactivityDays: 14,
          columnOrder,
          columns: Object.fromEntries(columnOrder.map(status => [status, cards.filter(card => card.status === status)]))
        }
      })
    );
    let createdProject: Record<string, unknown> | null = null;
    await page.route(/\/api\/projects$/, route => {
      if (route.request().method() === 'POST') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        createdProject = body;
        cards.push({
          projectId: 77,
          role: body['role'],
          status: body['status'],
          clientName: 'Zenith Labs',
          totalSteps: 0,
          completedSteps: 0,
          failedSteps: 0
        });
        return route.fulfill({ status: 201, json: { id: 77, ...body } });
      }
      return route.fulfill({ json: [] });
    });

    await page.goto('/dashboard');
    await page.getByRole('radio', { name: /Kanban/ }).click();
    await page.locator('.kanban-column', { has: page.locator('[data-column-title="CONTACT"]') }).locator('.quick-add-btn').click();

    const dialog = page.getByRole('dialog');
    await expect(dialog).toBeVisible();
    await dialog.getByRole('textbox', { name: 'Role' }).fill('Security Audit Forfait');
    await dialog.locator('[data-quick-add-new-client]').click();
    await dialog.locator('[data-quick-add-client-name]').fill('Zenith Labs');
    await dialog.locator('[data-quick-add-client-save]').click();
    await expect.poll(() => inlineClientCreated).toBe(true);

    await dialog.locator('[data-quick-add-pricing-kind]').click();
    await page.getByRole('option', { name: /Fixed price|Forfait/i }).click();
    await dialog.locator('[data-quick-add-fixed-budget]').fill('24000');

    await dialog.locator('[data-quick-add-work-mode]').click();
    await page.getByRole('option', { name: /Remote/i }).first().click();
    await dialog.locator('[data-quick-add-link]').fill('https://jobs.zenith.test/audit');

    await dialog.locator('mat-dialog-actions button[color="primary"]').click();
    await expect.poll(() => createdProject).toEqual(expect.objectContaining({
      role: 'Security Audit Forfait',
      clientId: 9,
      pricingKind: 'FORFAIT',
      fixedBudget: 24000,
      workMode: 'REMOTE',
      link: 'https://jobs.zenith.test/audit'
    }));
    await expect(page.locator('.kanban-column', { has: page.locator('[data-column-title="CONTACT"]') })).toContainText('Security Audit Forfait');
  });

  test('6. Calendar filters by status, copies live ICS feed, downloads step ICS and cancels booked call inline', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const now = new Date();
    const year = now.getFullYear();
    const month = String(now.getMonth() + 1).padStart(2, '0');
    const day = '15';
    const dayKey = `${year}-${month}-${day}`;

    await page.route('**/api/interview-steps/by-freelance/1*', route =>
      route.fulfill({
        json: [
          {
            id: 401,
            projectId: 42,
            projectRole: 'Staff Architect',
            title: 'Architecture Panel',
            status: 'PLANNED',
            date: `${dayKey}T10:30:00`,
            version: 1
          },
          {
            id: 402,
            projectId: 42,
            projectRole: 'Staff Architect',
            title: 'Intro Screening',
            status: 'VALIDATED',
            date: `${dayKey}T09:00:00`,
            version: 1
          }
        ]
      })
    );
    let cancelledBookingId: number | null = null;
    const booking = { id: 801, name: 'Sophie Laurent', email: 'sophie@client.test', company: 'Delta SA', startsAt: `${dayKey}T14:00:00`, durationMinutes: 30, version: 2 };
    await page.route(/\/api\/bookings(\/|$|\?)/, route => {
      if (route.request().url().includes('/cancel')) {
        cancelledBookingId = 801;
        return route.fulfill({ json: { ...booking, cancelledAt: '2027-01-02T10:00:00Z', version: 3 } });
      }
      return route.fulfill({
        json: cancelledBookingId ? [{ ...booking, cancelledAt: '2027-01-02T10:00:00Z', version: 3 }] : [booking]
      });
    });
    let feedTokenFetched = false;
    await page.route('**/api/calendar/feed-token', route => {
      feedTokenFetched = true;
      return route.fulfill({ json: { token: 'feed-tok-21', version: 4 } });
    });

    await page.goto('/calendar');
    await page.locator(`[data-calendar-day="${dayKey}"]`).click();
    await expect(page.locator('.day-detail')).toContainText('Architecture Panel');
    await expect(page.locator('.day-detail')).toContainText('Sophie Laurent');

    await page.locator('[data-calendar-status-filter]').click();
    await page.getByRole('option', { name: /Planned/i }).click();
    await expect(page.locator('mat-option')).toHaveCount(0);
    await expect(page.locator('.day-detail')).toContainText('Architecture Panel');
    await expect(page.locator('.day-detail')).not.toContainText('Intro Screening');

    await page.locator('[data-calendar-status-filter]').click();
    await page.getByRole('option', { name: /^All/i }).click();
    await expect(page.locator('mat-option')).toHaveCount(0);

    await page.locator('[data-calendar-ics-menu]').click();
    await page.locator('[data-calendar-copy-feed]').click();
    await expect.poll(() => feedTokenFetched).toBe(true);

    await page.locator('[data-step-ics]').first().click();

    await page.locator('[data-calendar-booking-cancel]').click();
    await confirmDialog(page);
    await expect.poll(() => cancelledBookingId).toBe(801);
    await expect(page.locator('[data-calendar-booking="801"]')).toHaveCount(0);
  });

  test('7. Dashboard Availability Emails searches recipients, selects none, applies template and picks CV profile', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/projects/stats/dashboard/1*', route =>
      route.fulfill({
        json: {
          ...emptyDashboardStats,
          benchPlan: {
            projectId: null,
            role: null,
            endDate: null,
            weeksLeft: 0,
            weeklyGoal: 5,
            addedThisWeek: 1,
            activeOpportunities: 2,
            advancedOpportunities: 1,
            daysSinceLastAdded: 2
          }
        }
      })
    );
    await page.route('**/api/contacts/emails/status', route =>
      route.fulfill({ json: { available: true, from: 'workspace@indezy.test', sentLast24Hours: 0, dailyLimit: 50 } })
    );
    await page.route('**/api/contacts/emails/availability-recipients', route =>
      route.fulfill({
        json: [
          { id: 11, name: 'Alice Moreau', company: 'Acme Corp', email: 'alice@acme.test', related: true, answers: 2 },
          { id: 12, name: 'Bruno Vidal', company: 'Orion ESN', email: 'bruno@orion.test', related: true, answers: 0 }
        ]
      })
    );
    await page.route('**/api/users/cv-profiles*', route =>
      route.fulfill({ json: [{ id: 71, name: 'Java Architect EN', language: 'EN', isDefault: true, archived: false }] })
    );
    await page.route('**/api/contacts/emails/cv-profiles', route =>
      route.fulfill({ json: [{ id: 71, name: 'Java Architect EN', language: 'EN', isDefault: true }] })
    );
    await page.route('**/api/email-templates*', route =>
      route.fulfill({
        json: [{ id: 9, name: 'Spring Availability', subject: 'Available next month', body: 'Hi {{firstName}}, I am available!', version: 1 }]
      })
    );
    await page.route('**/api/contacts/emails/scheduled*', route => route.fulfill({ json: [] }));

    await page.goto('/dashboard');
    await page.locator('[data-bench-prospect]').click();
    await expect(page.locator('[data-availability-recipient="11"]')).toBeVisible();
    await expect(page.locator('[data-availability-recipient="12"]')).toBeVisible();

    await page.locator('[data-availability-recipient-search]').fill('Bruno');
    await expect(page.locator('[data-availability-recipient="12"]')).toBeVisible();
    await expect(page.locator('[data-availability-recipient="11"]')).toHaveCount(0);

    await page.locator('[data-availability-select-all]').click();
    await expect(page.locator('[data-availability-select-none]')).toBeEnabled();
    await page.locator('[data-availability-select-none]').click();
    await expect(page.locator('[data-availability-select-none]')).toBeDisabled();
    await page.locator('[data-availability-recipient="12"] input').click();
    await expect(page.locator('[data-availability-select-none]')).toBeEnabled();

    await page.locator('[data-availability-email-template]').click();
    await page.getByRole('option', { name: 'Spring Availability' }).click();
    await expect(page.locator('[data-availability-emails-subject]')).toHaveValue('Available next month');

    await expect(page.locator('[data-availability-emails-cv-profile]')).toBeVisible();
    await page.locator('[data-availability-emails-dossier] input').click();
    await expect(page.locator('[data-availability-emails-cv-profile]')).toHaveCount(0);
    await page.locator('[data-availability-emails-dossier] input').click();
    await page.locator('[data-availability-emails-cv-profile]').click();
    await page.getByRole('option', { name: 'Java Architect EN' }).click();
    await expect(page.locator('[data-availability-emails-cv-profile]')).toContainText('Java Architect EN');
  });

  test('8. Invoices and Quotes search inputs filter lists and clear filters resets both views', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/invoices/by-freelance/1*', route =>
      route.fulfill({
        json: [
          { id: 1, kind: 'INVOICE', number: 'FAC-2027-001', status: 'ISSUED', overdue: false, clientId: 10, clientName: 'Acme Corp', issueDate: '2027-01-10', dueDate: '2027-02-09', totalHt: 10000, totalTtc: 12000, currency: 'EUR', version: 1 },
          { id: 2, kind: 'INVOICE', number: 'FAC-2027-002', status: 'PAID', overdue: false, clientId: 11, clientName: 'Beta Bank', issueDate: '2027-01-15', dueDate: '2027-02-14', totalHt: 8000, totalTtc: 9600, currency: 'EUR', version: 1 }
        ]
      })
    );
    await page.route('**/api/invoices/payment-delays', route => route.fulfill({ json: [] }));
    await page.route('**/api/invoices/ceilings', route => route.fulfill({ json: { micro: false, vatExempt: false } }));
    await page.route('**/api/invoices/contributions', route => route.fulfill({ json: { legalForm: 'SASU', items: [] } }));
    await page.route('**/api/invoices/invoiceable-reports', route => route.fulfill({ json: [] }));
    await page.route('**/api/invoices/tax-calendar', route => route.fulfill({ json: [] }));
    await page.route('**/api/quotes', route =>
      route.fulfill({
        json: [
          { id: 11, number: 'DEV-2027-001', status: 'SENT', expired: false, clientId: 10, clientName: 'Acme Corp', issueDate: '2027-01-05', validUntil: '2027-02-05', validityDays: 30, totalHt: 15000, totalTtc: 18000, currency: 'EUR', version: 1 },
          { id: 12, number: 'DEV-2027-002', status: 'ACCEPTED', expired: false, clientId: 12, clientName: 'Delta Labs', issueDate: '2027-01-12', validUntil: '2027-02-12', validityDays: 30, totalHt: 9000, totalTtc: 10800, currency: 'EUR', version: 1 }
        ]
      })
    );

    await page.goto('/invoices');
    await expect(page.getByText('FAC-2027-001')).toBeVisible();
    await expect(page.getByText('FAC-2027-002')).toBeVisible();

    await page.locator('[data-invoice-search]').fill('Beta Bank');
    await expect(page.getByText('FAC-2027-002')).toBeVisible();
    await expect(page.getByText('FAC-2027-001')).toHaveCount(0);

    await page.locator('[data-invoice-clear-filters]').click();
    await expect(page.getByText('FAC-2027-001')).toBeVisible();
    await expect(page.getByText('FAC-2027-002')).toBeVisible();

    await page.goto('/quotes');
    await expect(page.getByText('DEV-2027-001')).toBeVisible();
    await expect(page.getByText('DEV-2027-002')).toBeVisible();

    await page.locator('[data-quote-search]').fill('Delta Labs');
    await expect(page.getByText('DEV-2027-002')).toBeVisible();
    await expect(page.getByText('DEV-2027-001')).toHaveCount(0);

    await page.locator('[data-quote-clear-filters]').click();
    await expect(page.getByText('DEV-2027-001')).toBeVisible();
    await expect(page.getByText('DEV-2027-002')).toBeVisible();
  });

  test('9. Network Drafts edits a scheduled post, updates schedule and clears schedule back to unscheduled draft', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const memberPagePayload = {
      card: ME_CARD,
      own: true,
      followed: false,
      requested: false,
      privateCard: false,
      muted: false,
      blocked: false,
      followers: 5,
      following: 3,
      sharedSkills: [],
      pinnedPostId: null
    };
    await page.route('**/api/network/members/workspace/page', route => route.fulfill({ json: memberPagePayload }));
    await page.route('**/api/network/members/workspace', route => route.fulfill({ json: memberPagePayload }));
    await page.route('**/api/network/members/workspace/posts*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
    await page.route('**/api/network/members/workspace/about', route => route.fulfill({ json: { bio: null, missions: [] } }));
    await page.route('**/api/network/members/workspace/recommendations', route => route.fulfill({ json: [] }));

    let draft = {
      id: 31,
      text: 'Initial scheduled post #java',
      kind: 'POST',
      scheduledAt: '2027-02-10T09:30:00Z',
      updatedAt: '2027-01-02T09:00:00Z',
      version: 3
    };
    const updatePayloads: Record<string, unknown>[] = [];
    await page.route('**/api/network/drafts', route => route.fulfill({ json: [draft] }));
    await page.route('**/api/network/drafts/31', route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        updatePayloads.push(body);
        draft = {
          ...draft,
          text: String(body['text'] ?? draft.text),
          scheduledAt: (body['scheduledAt'] as string | null) ?? null,
          version: draft.version + 1
        };
        return route.fulfill({ json: draft });
      }
      return route.fulfill({ json: draft });
    });

    await page.goto('/network/drafts');
    await expect(page.locator('[data-draft="31"]')).toContainText('Initial scheduled post #java');

    await page.locator('[data-draft-edit]').click();
    await expect(page.locator('[data-draft-edit-form]')).toBeVisible();
    await page.locator('[data-draft-edit-text]').fill('Updated scheduled post #spring');
    await page.locator('[data-draft-edit-schedule]').fill('2027-02-15T14:00');
    await page.locator('[data-draft-edit-save]').click();

    await expect.poll(() => updatePayloads.length).toBe(1);
    expect(updatePayloads[0]['text']).toBe('Updated scheduled post #spring');
    expect(updatePayloads[0]['scheduledAt']).toBeTruthy();

    await page.locator('[data-draft-edit]').click();
    await page.locator('[data-draft-clear-schedule]').click();
    await page.locator('[data-draft-edit-save]').click();

    await expect.poll(() => updatePayloads.length).toBe(2);
    expect(updatePayloads[1]['scheduledAt']).toBeNull();
    await expect(page.locator('[data-draft="31"]')).toContainText('Updated scheduled post #spring');
  });

  test('10. Network Messenger Dock searches chats, finds a member, starts a new conversation and closes chat window', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const existingConv = {
      id: 90,
      with: { ...PEER_CARD, handle: 'marc_r', firstName: 'Marc', lastName: 'Roux' },
      last: { mine: false, text: 'See you tomorrow', deleted: false, sentAt: '2027-01-02T08:00:00Z' },
      lastMessageAt: '2027-01-02T08:00:00Z',
      unread: 0,
      muted: false,
      archived: false,
      version: 1
    };
    const newConv = {
      id: 91,
      with: PEER_CARD,
      last: null,
      lastMessageAt: '2027-01-02T10:00:00Z',
      unread: 0,
      muted: false,
      archived: false,
      version: 1
    };
    const convs = [existingConv];

    await page.route('**/api/network/conversations?*', route => route.fulfill({ json: convs }));
    await page.route('**/api/network/conversations', route => {
      if (route.request().method() === 'POST') {
        convs.unshift(newConv);
        return route.fulfill({ json: newConv });
      }
      return route.fulfill({ json: convs });
    });
    await page.route('**/api/network/conversations/91', route =>
      route.fulfill({ json: { conversation: newConv, messages: [], more: false } })
    );
    await page.route('**/api/network/conversations/91/read', route => route.fulfill({ json: newConv }));
    await page.route('**/api/network/search/members*', route =>
      route.fulfill({ json: { members: [PEER_CARD], page: 0, more: false } })
    );

    await page.goto('/network');
    await page.locator('[data-dock-toggle]').click();
    await expect(page.locator('[data-dock-list]')).toBeVisible();
    await expect(page.locator('[data-dock-list]')).toContainText('Marc Roux');

    await page.locator('[data-dock-search]').fill('zzzz-none');
    await expect(page.locator('[data-dock-list]')).not.toContainText('Marc Roux');
    await page.locator('[data-dock-search]').fill('');

    await page.locator('[data-dock-new]').click();
    await page.locator('[data-dock-member-query]').fill('Claire');
    await expect(page.locator('[data-dock-start="claire_d"]')).toBeVisible();
    await page.locator('[data-dock-start="claire_d"]').click();

    await expect(page.locator('[data-dock-chat="91"]')).toBeVisible();
    await page.locator('[data-dock-chat="91"] [data-dock-close]').click();
    await expect(page.locator('[data-dock-chat="91"]')).toHaveCount(0);
  });

  test('11. Network Events switches scope filters, searches events and clears active tag filter', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const requests: { scope: string | null; q: string | null; tag: string | null }[] = [];
    await page.route('**/api/network/events*', route => {
      const url = new URL(route.request().url());
      const scope = url.searchParams.get('scope');
      const q = url.searchParams.get('q');
      const tag = url.searchParams.get('tag');
      requests.push({ scope, q, tag });
      return route.fulfill({
        json: {
          meetups: [
            {
              id: 601,
              title: 'Lyon Java Architects Meetup',
              summary: 'Sharing microservices war stories.',
              startsAt: '2027-02-20T18:30:00Z',
              endsAt: '2027-02-20T21:00:00Z',
              city: 'Lyon',
              online: false,
              tags: ['java'],
              host: ME_CARD,
              going: scope === 'GOING',
              hosting: scope === 'HOSTING',
              attendees: 14,
              version: 1
            }
          ],
          page: 0,
          more: false
        }
      });
    });

    await page.goto('/network/events?tag=java');
    await expect(page.locator('[data-events-tag]')).toContainText('#java');
    await expect(page.getByText('Lyon Java Architects Meetup')).toBeVisible();

    await page.locator('[data-events-scope="ATTENDING"]').click();
    await expect.poll(() => requests.some(r => r.scope === 'ATTENDING')).toBe(true);

    await page.locator('[data-events-scope="ORGANIZED"]').click();
    await expect.poll(() => requests.some(r => r.scope === 'ORGANIZED')).toBe(true);

    await page.locator('[data-events-filter]').fill('Architects');
    await expect.poll(() => requests.some(r => r.q === 'Architects')).toBe(true);

    await page.locator('[data-events-tag-clear]').click();
    await expect(page.locator('[data-events-tag]')).toHaveCount(0);
    await expect.poll(() => requests.some(r => r.tag === null && r.scope === 'ORGANIZED')).toBe(true);
  });

  test('12. Auth Login restores an SSO account on hold and navigates to dashboard', async ({ page }) => {
    await page.addInitScript(() => localStorage.setItem('indezy_language', 'en'));
    await mockWorkspaceData(page, 'en');
    await page.route('**/api/auth/sso/config', route => route.fulfill({ json: { enabled: true } }));

    let restored = false;
    const payload = Buffer.from(JSON.stringify({ sub: '1', exp: Math.floor(Date.now() / 1000) + 3600 })).toString('base64url');
    const restoredJwt = `eyJhbGciOiJIUzI1NiJ9.${payload}.sig`;
    await page.route('**/api/auth/sso/restore', route => {
      restored = true;
      return route.fulfill({
        json: {
          token: restoredJwt,
          user: {
            id: 1,
            email: 'workspace@indezy.test',
            firstName: 'Workspace',
            lastName: 'Test',
            onboardingPending: false
          }
        }
      });
    });

    await page.goto('/login?onHold=2027-02-01&sso=1');
    await expect(page.locator('[data-account-on-hold]')).toBeVisible();
    await expect(page.locator('[data-restore-account]')).toBeEnabled();

    await page.locator('[data-restore-account]').click();
    await expect.poll(() => restored).toBe(true);
    await expect(page).toHaveURL(/\/dashboard/);
  });
});
