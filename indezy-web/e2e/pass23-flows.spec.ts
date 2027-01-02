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

const SECOND_CARD = {
  handle: 'leo_b',
  firstName: 'Léo',
  lastName: 'Bernard',
  avatar: null,
  headline: 'Cloud Architect',
  stack: ['AWS', 'Terraform'],
  city: 'Lyon',
  remote: false,
  availability: 'ON_MISSION',
  availabilityDate: null,
  languages: ['French'],
  verified: false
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
  await page.route('**/api/network/messages/settings', route => route.fulfill({ json: { readReceipts: true, typing: true, version: 1 } }));
  await page.route('**/api/network/events*', route => route.fulfill({ status: 200, contentType: 'text/event-stream', body: '' }));
  await page.route('**/api/network/members/workspace/page', route =>
    route.fulfill({ json: { card: ME_CARD, followers: 12, following: 8, own: true, followed: false, requested: false, privateCard: false, muted: false, blocked: false, pinnedPostId: null } })
  );
  await page.route('**/api/network/page-views*', route => route.fulfill({ json: { viewers: 4, named: [], privateViewing: false, more: false, page: 0, version: 1 } }));
}

test.describe('Pass 23 — 12 Zero-E2E Interactive Workflows', () => {
  test('1. Auth Register: awaiting email verification screen & resend verification email', async ({ page }) => {
    await page.addInitScript(() => localStorage.setItem('indezy-lang', 'en'));
    await page.route('**/api/auth/sso', route => route.fulfill({ json: { enabled: false } }));
    await page.route('**/api/auth/register', route =>
      route.fulfill({
        status: 201,
        json: { emailVerificationRequired: true, email: 'new.freelance@example.test' }
      })
    );
    let resentEmail: string | null = null;
    await page.route('**/api/auth/verify-email/resend', async route => {
      const body = route.request().postDataJSON() as { email?: string };
      resentEmail = body?.email ?? null;
      await route.fulfill({ status: 204, body: '' });
    });

    await page.goto('/register');
    await page.locator('input[formControlName="firstName"]').fill('Alice');
    await page.locator('input[formControlName="lastName"]').fill('Martin');
    await page.locator('input[formControlName="email"]').fill('new.freelance@example.test');
    await page.locator('input[formControlName="password"]').fill('StrongPass123!');
    await page.locator('input[formControlName="confirmPassword"]').fill('StrongPass123!');
    await page.locator('button[type="submit"]').click();

    await expect(page.locator('[data-register-awaiting-email]')).toBeVisible();
    await expect(page.locator('[data-register-awaiting-email]')).toContainText('new.freelance@example.test');
    await page.locator('[data-register-resend]').click();
    await expect.poll(() => resentEmail).toBe('new.freelance@example.test');
  });

  test('2. Source List: listing-type filter, sort order & empty-state clear filters', async ({ page }) => {
    await mockWorkspaceSession(page, { language: 'en' });
    await mockWorkspaceData(page, 'en');
    await page.route('**/api/sources/by-freelance/1', route =>
      route.fulfill({
        json: [
          { id: 1, name: 'Free-Work', type: 'JOB_BOARD', isListing: true, popularityRating: 4, usefulnessRating: 5, totalProjects: 10, averageDailyRate: 650, conversionRate: 30, freelanceId: 1 },
          { id: 2, name: 'Warm Referral', type: 'REFERRAL', isListing: false, popularityRating: 5, usefulnessRating: 5, totalProjects: 4, averageDailyRate: 780, conversionRate: 75, freelanceId: 1 }
        ]
      })
    );

    await page.goto('/sources');
    await expect(page.locator('tbody tr')).toHaveCount(2);

    // Listing filter -> direct only
    await page.locator('[data-sources-listing-filter]').click();
    await page.locator('mat-option').nth(2).click();
    await expect(page.locator('tbody tr')).toHaveCount(1);
    await expect(page.locator('tbody tr').first()).toContainText('Warm Referral');

    // Reset listing filter -> all, then sort by rate descending
    await page.locator('[data-sources-listing-filter]').click();
    await page.locator('mat-option').nth(0).click();
    await expect(page.locator('tbody tr')).toHaveCount(2);

    await page.locator('[data-sources-sort]').click();
    await page.locator('mat-option').nth(4).click();
    await expect(page.locator('tbody tr').first()).toContainText('Warm Referral');

    // Search unmatched string -> empty state -> click clear empty
    await page.locator('.search-field input').fill('NoSuchSourceXYZ');
    await expect(page.locator('[data-sources-clear-empty]')).toBeVisible();
    await page.locator('[data-sources-clear-empty]').click();
    await expect(page.locator('tbody tr')).toHaveCount(2);
  });

  test('3. Activity Report Card: CLEAR brush decrements worked total & include-mission-log PDF download', async ({ page }) => {
    await mockWorkspaceSession(page, { language: 'en' });
    await mockWorkspaceData(page, 'en');
    const now = new Date();
    const year = now.getFullYear();
    const month = now.getMonth() + 1;
    const monthStr = String(month).padStart(2, '0');
    const dayDate = `${year}-${monthStr}-10`;

    await page.route('**/api/projects/101', route =>
      route.fulfill({
        json: {
          id: 101, role: 'Java Mission', status: 'WON', dailyRate: 700, workMode: 'HYBRID',
          clientId: 3, clientName: 'Acme', startDate: `${year}-01-01`, freelanceId: 1, version: 1
        }
      })
    );
    await page.route('**/api/interview-steps/by-project/101/ordered', route => route.fulfill({ json: [] }));
    await page.route('**/api/projects/101/notes', route => route.fulfill({ json: [] }));
    await page.route('**/api/projects/101/cv-versions', route => route.fulfill({ json: [] }));
    await page.route('**/api/projects/101/match', route => route.fulfill({ json: null }));

    const report = {
      id: 50, projectId: 101, year, month, status: 'DRAFT', workedDays: 1, onsiteDays: 1, remoteDays: 0, absenceDays: 0,
      days: [{ date: dayDate, type: 'ONSITE', halfDay: false }], publicHolidays: [], missionStart: `${year}-01-01`, missionEnd: null,
      notes: '', validatorName: null, validatorEmail: null, version: 1
    };
    let pdfUrl: string | null = null;

    await page.route(`**/api/projects/101/activity-reports/${year}/${month}`, async route => {
      if (route.request().method() === 'PUT') {
        await route.fulfill({ json: { ...report, workedDays: 0, onsiteDays: 0, days: [], version: 2 } });
      } else {
        await route.fulfill({ json: report });
      }
    });
    await page.route(`**/api/projects/101/activity-reports/${year}/${month}/pdf*`, async route => {
      pdfUrl = route.request().url();
      await route.fulfill({ status: 200, contentType: 'application/pdf', body: '%PDF-1.4\n%%EOF' });
    });

    await page.goto('/projects/101');
    await expect(page.locator('[data-total="worked"]')).toHaveText('1');

    await page.locator('[data-brush="CLEAR"]').click();
    await page.locator(`[data-date="${dayDate}"]`).click();
    await expect(page.locator('[data-total="worked"]')).toHaveText('0');

    // Toggle include-mission-log checkbox and trigger PDF download
    await page.locator('[data-cra-include-log] input[type="checkbox"]').click();
    await page.locator('app-activity-report-card button', { hasText: /PDF/i }).first().click();
    await expect.poll(() => pdfUrl).toContain('includeMissionLog=true');
  });

  test('4. Invoice Draft Dialog: EU VAT treatment, add line, attach rebillable expense & save', async ({ page }) => {
    await mockWorkspaceSession(page, { language: 'en' });
    await mockWorkspaceData(page, 'en');
    await page.route('**/api/clients/by-freelance/1', route =>
      route.fulfill({ json: [{ id: 1, companyName: 'EuroClient GmbH', isFinal: true, freelanceId: 1 }] })
    );
    await page.route('**/api/users/billing', route =>
      route.fulfill({
        json: {
          legalForm: 'SASU', legalName: 'Studio SASU', address: '10 rue de la Paix, Paris', siret: '12345678901234',
          vatNumber: 'FR12123456789', iban: 'FR7630006000011234567890189', complete: true, version: 1
        }
      })
    );
    await page.route('**/api/invoices/invoiceable-reports', route => route.fulfill({ json: [] }));
    await page.route('**/api/invoices/summary*', route => route.fulfill({ json: { draftCount: 0, issuedCount: 0, paidCount: 0, overdueCount: 0, totalExcludingVat: 0, totalPaid: 0 } }));
    await page.route('**/api/expenses*', route =>
      route.fulfill({
        json: [{
          id: 9, spentOn: '2027-01-01', category: 'TRAVEL', label: 'TGV Paris-Lyon',
          amount: 120, vat: 0, rebillable: true, invoiceId: null, projectRole: 'Java Mission'
        }]
      })
    );

    let createdPayload: Record<string, unknown> | null = null;
    await page.route('**/api/invoices', async route => {
      if (route.request().method() === 'POST') {
        createdPayload = route.request().postDataJSON() as Record<string, unknown>;
        await route.fulfill({
          status: 201,
          json: { id: 77, status: 'DRAFT', clientId: 1, clientName: 'EuroClient GmbH', currency: 'EUR', lines: createdPayload['lines'], totalExcludingVat: 1320, totalVat: 0, total: 1320, version: 1 }
        });
      } else {
        await route.fulfill({ json: [] });
      }
    });

    await page.goto('/invoices');
    await page.locator('[data-new-invoice]').click();
    const dialog = page.locator('mat-dialog-container').last();
    await expect(dialog).toBeVisible();

    // Select client
    await dialog.locator('mat-select[formControlName="clientId"]').click();
    await page.locator('mat-option', { hasText: 'EuroClient GmbH' }).click();

    // Select EU reverse-charge VAT treatment
    await dialog.locator('[data-vat-treatment] mat-select').click();
    await page.locator('mat-option').nth(2).click();

    // Fill first line
    await dialog.locator('[data-line="0"] textarea[formControlName="description"]').fill('Architecture audit');
    await dialog.locator('[data-line="0"] input[formControlName="unitPrice"]').fill('1000');

    // Add a second line and attach rebillable expense
    await dialog.locator('[data-add-line]').click();
    await expect(dialog.locator('[data-line]')).toHaveCount(2);
    await dialog.locator('[data-line="1"] textarea[formControlName="description"]').fill('Workshop');
    await dialog.locator('[data-line="1"] input[formControlName="unitPrice"]').fill('200');

    await dialog.locator('[data-attach-rebillable] mat-select').click();
    await page.locator('mat-option', { hasText: 'TGV Paris-Lyon' }).click();
    await expect(dialog.locator('[data-line]')).toHaveCount(3);
    await expect(dialog.locator('[data-draft-totals]')).toBeVisible();

    await dialog.locator('[data-save-draft]').click();
    await expect.poll(() => createdPayload).not.toBeNull();
    expect((createdPayload!['lines'] as unknown[]).length).toBe(3);
  });

  test('5. Client Detail: CRA template badge, non-solicitation card & direct email launch', async ({ page }) => {
    await mockWorkspaceSession(page, { language: 'en' });
    await mockWorkspaceData(page, 'en');
    await page.route('**/api/clients/10', route =>
      route.fulfill({
        json: {
          id: 10, companyName: 'BigBank SA', isFinal: true, city: 'Paris', freelanceId: 1,
          activityReportTitle: 'Monthly Bank Timesheet', activityReportLayout: 'COMPACT', version: 1
        }
      })
    );
    await page.route('**/api/contacts/by-client/10', route =>
      route.fulfill({
        json: [{
          id: 21, firstName: 'Sophie', lastName: 'Laurent', email: 'sophie@bigbank.test',
          clientId: 10, clientName: 'BigBank SA', freelanceId: 1
        }]
      })
    );
    await page.route('**/api/projects/by-client/10', route =>
      route.fulfill({
        json: [{
          id: 31, role: 'Core Banking Java', status: 'WON', dailyRate: 800, workMode: 'HYBRID',
          clientId: 10, clientName: 'BigBank SA', freelanceId: 1, nonSolicitationMonths: 12,
          endDate: '2027-12-31'
        }]
      })
    );
    await page.route('**/api/projects/by-freelance/*/non-solicitations', route =>
      route.fulfill({
        json: [{ projectId: 31, role: 'Core Banking Java', clientId: 10, counterparty: 'BigBank SA', months: 12, endsOn: '2028-12-31' }]
      })
    );
    await page.route('**/api/contacts/emails/status', route =>
      route.fulfill({ json: { enabled: true, configured: true, from: 'me@example.test', remainingToday: 50, dailyLimit: 50 } })
    );
    await page.route('**/api/clients/10/health', route => route.fulfill({ json: null }));
    await page.route('**/api/clients/10/external-benchmarks', route => route.fulfill({ json: null }));

    await page.goto('/clients/10');
    await expect(page.locator('[data-client-cra-template]')).toBeVisible();
    await expect(page.locator('[data-client-cra-template]')).toContainText('Monthly Bank Timesheet');
    await expect(page.locator('[data-client-non-solicitation]')).toBeVisible();
    await expect(page.locator('[data-client-send-email]')).toBeVisible();

    await page.locator('[data-client-send-email]').click();
    await expect(page.locator('mat-dialog-container').last()).toBeVisible();
  });

  test('6. Simulators: monthly cadence toggle, activity year, tax zone & recompute payload', async ({ page }) => {
    await mockWorkspaceSession(page, { language: 'en' });
    await mockWorkspaceData(page, 'en');

    const comparePayloads: Record<string, unknown>[] = [];
    const compareResponse = {
      taxYear: 2026,
      bestByCash: 'MICRO_BNC',
      bestByWealth: 'EURL_IS',
      results: [{
        status: 'SASU_IS', taxYear: 2026, annualRevenueHt: 117000, operatingExpenses: 7200, socialContributions: 25000,
        corporateTax: 6000, incomeTax: 9000, flatTaxAndPs: 5000, pumaTax: 0, netImmediateCashAnnual: 76000,
        netImmediateCashMonthly: 6333, taxFreePerksAnnual: 2400, retirementAndSavingsAnnual: 3000, retainedCompanyCashAnnual: 0,
        totalNetWealthAnnual: 81400, effectiveRetentionPercent: 59.6, cdiEquivalentGrossAnnual: 125000, salaryGross: 45000,
        salaryNetBeforeIr: 35000, dividendsGross: 30000, dividendsNet: 20580,
        socialProtection: { retirementQuarters: 4, estimatedAnnualPensionPoints: 88, unemploymentCovered: false, dailyAllowancesCovered: true, pumaTriggered: false, pumaAmount: 0 },
        pasSummary: { effectiveIrRatePercent: 12.8, appliedPasRatePercent: 12.8, pasWithheldAnnual: 9000, actualIrAnnual: 9000, estimatedPasRegularization: 0, customPasMode: false },
        formulaTrail: [], alerts: [], optimizationDeltas: []
      }]
    };
    await page.route('**/api/simulators/compare', async route => {
      comparePayloads.push(route.request().postDataJSON() as Record<string, unknown>);
      await route.fulfill({ json: compareResponse });
    });

    await page.goto('/simulators');
    await expect(page.locator('[data-sim-ca-preview]')).toBeVisible();

    // Toggle rhythm to monthly mode
    await page.locator('[data-sim-rhythm-toggle] mat-button-toggle').nth(1).click();
    await page.locator('[data-sim-days-month]').fill('18');
    await page.locator('[data-sim-months-year]').fill('10');

    // Change activity year & tax zone
    await page.locator('[data-sim-activity-year]').click();
    await page.locator('mat-option').nth(0).click();
    await page.locator('[data-sim-tax-zone]').click();
    await page.locator('mat-option').nth(1).click();

    await page.locator('[data-sim-recompute]').click();
    await expect.poll(() => comparePayloads.some(p => (p['input'] as { billedDays?: number } | undefined)?.billedDays === 180)).toBe(true);
  });

  test('7. Profile Notifications: Web Push unavailable state, test push & registered device revocation', async ({ page }) => {
    await mockWorkspaceSession(page, { language: 'en' });
    await mockWorkspaceData(page, 'en');
    await page.route('**/api/users/notifications', route =>
      route.fulfill({
        json: {
          weeklyReports: true, weeklyDigestSections: ['PIPELINE', 'INVOICES'], bookingEmails: true,
          newOffersBadge: true, emailsAvailable: true, version: 2
        }
      })
    );
    await page.route('**/api/push/key', route => route.fulfill({ json: { publicKey: null } }));
    await page.route('**/api/users/push/subscriptions', route =>
      route.fulfill({
        json: [{ id: 12, host: 'fcm.googleapis.com', createdAt: '2027-01-01T10:00:00Z' }]
      })
    );
    let sentTest = false;
    await page.route('**/api/users/push/test', async route => {
      sentTest = true;
      await route.fulfill({ status: 204, body: '' });
    });
    let revokedId: number | null = null;
    await page.route('**/api/users/push/subscriptions/12', async route => {
      revokedId = 12;
      await route.fulfill({ status: 204, body: '' });
    });

    await page.goto('/profile?tab=notifications');
    await expect(page.locator('[data-push]')).toBeVisible();
    await expect(page.locator('[data-push-unavailable]')).toBeVisible();
    await expect(page.locator('[data-push-toggle] button[role="switch"]')).toBeDisabled();
    await expect(page.locator('[data-push-device="12"]')).toBeVisible();

    await page.locator('[data-push-test]').click();
    await expect.poll(() => sentTest).toBe(true);

    await page.locator('[data-push-device-remove="12"]').click();
    await confirmDialog(page);
    await expect.poll(() => revokedId).toBe(12);
    await expect(page.locator('[data-push-device="12"]')).toHaveCount(0);
  });

  test('8. Profile Billing: micro-entreprise contributions/discharge/frequency & SASU accident rate', async ({ page }) => {
    await mockWorkspaceSession(page, { language: 'en' });
    await mockWorkspaceData(page, 'en');

    let savedBilling: Record<string, unknown> | null = null;
    await page.route('**/api/users/billing', async route => {
      if (route.request().method() === 'PUT') {
        savedBilling = route.request().postDataJSON() as Record<string, unknown>;
        await route.fulfill({ json: { ...savedBilling, complete: true, version: 3 } });
      } else {
        await route.fulfill({
          json: {
            legalForm: 'MICRO_ENTREPRISE', legalName: 'Alice Martin EI', address: '12 rue Victor Hugo, Lyon',
            siret: '12345678901234', vatExempt: true, microActivity: 'BNC_SSI', declarationFrequency: 'MONTHLY',
            incomeTaxDischarge: false, incomeTaxFrequency: 'MONTHLY', complete: true, version: 2
          }
        });
      }
    });
    await page.route('**/api/users/billing/templates*', route => route.fulfill({ json: [] }));

    await page.goto('/profile?tab=billing');
    await expect(page.locator('[data-billing-contributions]')).toBeVisible();

    await page.locator('[data-billing-declaration-frequency]').click();
    await page.locator('mat-option').nth(1).click();
    await page.locator('[data-billing-income-tax-discharge] input[type="checkbox"]').click();

    await page.locator('app-profile-billing button[type="submit"]').click();
    await expect.poll(() => savedBilling).not.toBeNull();
    expect(savedBilling!['declarationFrequency']).toBe('QUARTERLY');
    expect(savedBilling!['incomeTaxDischarge']).toBe(true);

    // Switch to SASU -> accident rate field appears
    await expect(page.locator('[data-billing-status]')).toBeVisible();
    await page.locator('mat-select[formControlName="legalForm"]').click();
    await page.locator('mat-option', { hasText: /SASU/i }).click();
    await expect(page.locator('[data-billing-accident-rate]')).toBeVisible();
  });

  test('9. Profile Personal Info: skills reorder up/down, cancel inline rename & workspace tag rename', async ({ page }) => {
    await mockWorkspaceSession(page, { language: 'en' });
    await mockWorkspaceData(page, 'en');
    await page.route('**/api/users/profile', async route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        await route.fulfill({ json: { ...body, version: 2 } });
      } else {
        await route.fulfill({
          json: {
            id: 1, firstName: 'Workspace', lastName: 'Test', email: 'workspace@example.test',
            skills: ['Java', 'Angular', 'Docker'], skillDetails: {}, languages: ['French'], version: 1
          }
        });
      }
    });

    let renamedTagBody: Record<string, unknown> | null = null;
    await page.route('**/api/projects/by-freelance/*/tags/rename', async route => {
      renamedTagBody = route.request().postDataJSON() as Record<string, unknown>;
      await route.fulfill({ json: { projectsUpdated: 2 } });
    });

    await page.goto('/profile');
    await expect(page.locator('.skill-name').nth(0)).toHaveText('Java');
    await expect(page.locator('.skill-name').nth(1)).toHaveText('Angular');

    // Reorder first skill down
    await page.locator('[data-move-down]').first().click();
    await expect(page.locator('.skill-name').nth(0)).toHaveText('Angular');
    await expect(page.locator('.skill-name').nth(1)).toHaveText('Java');

    // Reorder second skill back up
    await page.locator('[data-move-up]').nth(1).click();
    await expect(page.locator('.skill-name').nth(0)).toHaveText('Java');

    // Start inline rename then cancel
    await page.locator('[data-edit-skill]').first().click();
    await page.locator('[data-inline-rename-input]').fill('Java 25');
    await page.locator('[data-cancel-inline-rename]').click();
    await expect(page.locator('.skill-name').first()).toHaveText('Java');

    // Open workspace tag rename dialog and submit
    await page.locator('[data-rename-workspace-tag]').click();
    const dialog = page.locator('mat-dialog-container').last();
    await expect(dialog).toBeVisible();
    await dialog.locator('mat-select').click();
    await page.locator('mat-option', { hasText: 'Java' }).first().click();
    await dialog.locator('input').last().fill('Java 25');
    await dialog.locator('mat-dialog-actions button').last().click();
    await expect.poll(() => renamedTagBody).not.toBeNull();
    expect(renamedTagBody!['from']).toBe('Java');
    expect(renamedTagBody!['to']).toBe('Java 25');
  });

  test('10. Network Member Directory: query/city/remote filters & tab switching', async ({ page }) => {
    await mockWorkspaceSession(page, { language: 'en' });
    await mockNetworkBaseline(page);

    const searchUrls: string[] = [];
    const directoryPage = (members: unknown[]) => ({
      members, total: members.length, page: 0, size: 20, followed: [], requested: [], privateCards: []
    });
    await page.route('**/api/network/members?*', route => route.fulfill({ json: directoryPage([PEER_CARD, SECOND_CARD]) }));
    await page.route('**/api/network/members', route => route.fulfill({ json: directoryPage([PEER_CARD, SECOND_CARD]) }));
    await page.route('**/api/network/search/members*', async route => {
      searchUrls.push(route.request().url());
      await route.fulfill({ json: directoryPage([PEER_CARD]) });
    });
    await page.route('**/api/network/members/workspace/following', route => route.fulfill({ json: [PEER_CARD] }));
    await page.route('**/api/network/members/workspace/followers', route => route.fulfill({ json: [SECOND_CARD] }));
    await page.route('**/api/network/follow-requests*', route => route.fulfill({ json: [] }));

    await page.goto('/network/members');
    await expect(page.locator('[data-directory-count]')).toContainText('2');

    await page.locator('[data-directory-query]').fill('Claire');
    await page.locator('[data-directory-city]').fill('Paris');
    await page.locator('[data-directory-remote-option="true"]').click();
    await page.locator('[data-directory-search]').click();
    await expect.poll(() => searchUrls.some(u => u.includes('q=Claire') && u.includes('city=Paris') && u.includes('remote=true'))).toBe(true);
    await expect(page.locator('[data-directory-count]')).toContainText('1');

    // Switch to Following and Followers tabs
    await page.locator('[data-members-tab="following"]').click();
    await expect(page.locator('[data-members-list="following"]')).toContainText('Claire');
    await page.locator('[data-members-tab="followers"]').click();
    await expect(page.locator('[data-members-list="followers"]')).toContainText('Léo');
  });

  test('11. Network Feed Missions tab: city/rate/start-before filters & load-more pagination', async ({ page }) => {
    await mockWorkspaceSession(page, { language: 'en' });
    await mockNetworkBaseline(page);
    await page.route('**/api/network/feed?*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
    await page.route('**/api/network/tags/followed', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/tags/trending', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/suggestions', route => route.fulfill({ json: [] }));
    await page.route('**/api/offers*', route => route.fulfill({ json: { content: [], totalElements: 0, number: 0, size: 10 } }));
    await page.route('**/api/network/feed/missions/matches*', route => route.fulfill({ json: {} }));

    const missionUrls: string[] = [];
    const makeMission = (id: number, role: string, city: string, rate: number): Record<string, unknown> => ({
      id, author: PEER_CARD, kind: 'MISSION', text: `Passing on ${role}`, createdAt: '2027-01-02T10:00:00Z',
      own: false, reactions: [], myReaction: null, comments: 0, reposts: 0, reposted: false, bookmarked: false,
      details: { role, city, rate, remoteDays: 3, startDate: '2027-02-01', stack: ['Java'] }
    });

    await page.route('**/api/network/feed/missions?*', async route => {
      const url = route.request().url();
      missionUrls.push(url);
      if (url.includes('page=1')) {
        await route.fulfill({ json: { posts: [makeMission(202, 'Staff Spring Lead', 'Paris', 820)], page: 1, more: false } });
      } else {
        await route.fulfill({ json: { posts: [makeMission(201, 'Senior Java Architect', 'Paris', 750)], page: 0, more: true } });
      }
    });

    await page.goto('/network');
    await page.locator('[data-feed-tab-missions]').click();
    await expect(page.locator('[data-mission-filters]')).toBeVisible();

    await page.locator('[data-mission-filter-city]').fill('Paris');
    await page.locator('[data-mission-filter-city]').dispatchEvent('change');
    await page.locator('[data-mission-filter-rate]').fill('700');
    await page.locator('[data-mission-filter-rate]').dispatchEvent('change');
    await page.locator('[data-mission-filter-before]').fill('2027-03-01');
    await page.locator('[data-mission-filter-before]').dispatchEvent('change');

    await expect.poll(() => missionUrls.some(u => u.includes('city=Paris') && u.includes('rate=700') && u.includes('before=2027-03-01'))).toBe(true);

    // Trigger load-more pagination (either appInView auto-load on scroll or clicking [data-feed-more])
    await page.locator('[data-feed-more]').scrollIntoViewIfNeeded().catch(() => undefined);
    await expect(page.locator('[data-post="202"]')).toBeVisible();
  });

  test('12. Help Article: TOC jump, negative feedback POST, prev/next navigation & unknown-slug not-found', async ({ page }) => {
    await page.addInitScript(() => localStorage.setItem('indezy-lang', 'en'));
    let feedbackBody: Record<string, unknown> | null = null;
    await page.route('**/api/public/help/*/feedback', async route => {
      feedbackBody = route.request().postDataJSON() as Record<string, unknown>;
      await route.fulfill({ status: 204, body: '' });
    });

    await page.setViewportSize({ width: 1440, height: 900 });
    await page.goto('/help/pipeline');
    await expect(page.locator('[data-help-read="pipeline"]')).toBeVisible();
    await expect(page.locator('[data-help-toc]')).toBeVisible();

    // Negative feedback
    await page.locator('[data-help-helpful-no]').click();
    await expect.poll(() => feedbackBody).toEqual({ helpful: false });

    // Prev/next navigation
    await expect(page.locator('[data-help-next]')).toBeVisible();
    await page.locator('[data-help-next]').click();
    await expect(page.locator('[data-help-previous]')).toBeVisible();
    await page.locator('[data-help-previous]').click();
    await expect(page.locator('[data-help-read="pipeline"]')).toBeVisible();

    // Unknown slug -> not-found card
    await page.goto('/help/does-not-exist');
    await expect(page.locator('[data-help-not-found]')).toBeVisible();
  });
});
