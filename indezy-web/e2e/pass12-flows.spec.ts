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
  verified: false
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

async function mockNetworkBaseline(page: Page, admin = false, verified = false): Promise<void> {
  await page.route('**/api/users/capabilities', route =>
    route.fulfill({ json: { admin, features: { SOCIAL_NETWORK: true, OFFER_FEED: true, PUBLIC_PROFILES: true } } })
  );
  await page.route('**/api/network/membership', route =>
    route.fulfill({
      json: {
        joined: true,
        handle: ME_CARD.handle,
        fields: { photo: true, headline: true, stack: true, location: true, availability: true, languages: true, remote: true },
        availability: { mode: 'AUTO', date: null },
        card: { ...ME_CARD, verified },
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
  await page.route('**/api/network/messages/settings', route => route.fulfill({ json: { readReceipts: true, typing: true } }));
  await page.route('**/api/network/tags/trending', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/tags/followed', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/suggestions*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/communities?*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/events?*', route => route.fulfill({ json: { items: [], more: false } }));
  await page.route('**/api/network/feed/missions*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
  await page.route('**/api/network/stream*', route => route.abort());
}

test.describe('Pass 12 extended end-to-end flows', () => {
  test('1. Admin Support moderation: answer, close and reopen with @Version', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page, true);

    await page.route('**/api/admin/overview', route =>
      route.fulfill({
        json: {
          accounts: 12,
          activeAccounts: 10,
          projects: 30,
          offers: 100,
          openSupportRequests: 1,
          featureWorkspaces: {}
        }
      })
    );
    await page.route('**/api/admin/help-feedback', route => route.fulfill({ json: [] }));
    await page.route('**/api/admin/accounts*', route => route.fulfill({ json: [] }));
    await page.route('**/api/admin/offer-sites', route => route.fulfill({ json: { sites: [], leftOut: [], refreshEnabled: false } }));
    await page.route('**/api/admin/ai-spend', route => route.fulfill({ json: { totalUsd: 0, monthUsd: 0, byUser: [] } }));
    await page.route('**/api/admin/network/moderation', route => route.fulfill({ json: { reports: [], held: [] } }));
    await page.route('**/api/admin/features', route => route.fulfill({ json: [] }));

    let reqState = {
      userId: 1,
      email: 'alex@example.com',
      request: {
        id: 42,
        kind: 'BUG',
        subject: 'Invoice PDF alignment issue',
        description: 'Footer overlaps line 12',
        context: '/invoices',
        status: 'OPEN',
        answer: null as string | null,
        messages: [] as { authorRole: string; body: string; sentAt: string }[],
        attachments: [],
        createdAt: '2026-06-01T10:00:00Z',
        answeredAt: null as string | null,
        version: 2
      }
    };
    let answerPayload: Record<string, unknown> | null = null;
    let reopenQuery = '';

    await page.route('**/api/admin/support/requests', route => route.fulfill({ json: [reqState] }));
    await page.route('**/api/admin/support/requests/42', async route => {
      if (route.request().method() === 'PUT') {
        answerPayload = route.request().postDataJSON() as Record<string, unknown>;
        reqState = {
          ...reqState,
          request: {
            ...reqState.request,
            status: answerPayload['close'] ? 'CLOSED' : 'ANSWERED',
            answer: String(answerPayload['answer']),
            messages: [{ authorRole: 'ADMIN', body: String(answerPayload['answer']), sentAt: '2026-06-01T11:00:00Z' }],
            version: 3
          }
        };
        await route.fulfill({ json: reqState.request });
      }
    });
    await page.route('**/api/admin/support/requests/42/reopen*', async route => {
      reopenQuery = new URL(route.request().url()).search;
      reqState = { ...reqState, request: { ...reqState.request, status: 'OPEN', version: 4 } };
      await route.fulfill({ json: reqState.request });
    });

    await page.goto('/admin');
    await page.waitForLoadState('networkidle');
    await page.getByRole('tab', { name: /support/i }).click();
    await expect(page.locator('[data-admin-support="42"]')).toBeVisible();

    await page.locator('[data-admin-support="42"] [data-admin-support-answer]').fill('Fixed in release 1.44.');
    await page.locator('[data-admin-support="42"] [data-admin-support-close]').click();

    await expect.poll(() => answerPayload).not.toBeNull();
    expect(answerPayload!['answer']).toBe('Fixed in release 1.44.');
    expect(answerPayload!['close']).toBe(true);
    expect(answerPayload!['version']).toBe(2);

    await expect(page.locator('[data-admin-support="42"] [data-admin-support-reopen]')).toBeVisible();
    await page.locator('[data-admin-support="42"] [data-admin-support-reopen]').click();
    await expect.poll(() => reopenQuery).toBe('?version=3');
    await expect(page.locator('[data-admin-support="42"] [data-admin-support-answer]')).toBeVisible();
  });

  test('2. Activity Report validator assignment and reopen workflow', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const wonProject = {
      id: 1,
      role: 'Senior Java Architect',
      clientId: 10,
      clientName: 'Acme Corp',
      status: 'WON',
      dailyRate: 700,
      pricingKind: 'REGIE',
      startDate: '2026-01-01',
      durationInMonths: 12,
      workMode: 'HYBRID',
      version: 1
    };
    let report = {
      id: 501,
      projectId: 1,
      year: 2026,
      month: 5,
      status: 'VALIDATED',
      days: [],
      workedDays: 20,
      onsiteDays: 8,
      remoteDays: 12,
      absenceDays: 0,
      businessDays: 20,
      publicHolidays: [],
      validatorContactId: 201,
      validatorName: 'Claire Martin',
      decidedAt: '2026-05-31T17:00:00Z',
      version: 2
    };
    let validatorUpdated = false;
    let reopened = false;

    await page.route('**/api/projects/1', route => route.fulfill({ json: wonProject }));
    await page.route(/\/api\/projects\/1\/activity-reports\/\d{4}\/\d{1,2}$/, route => route.fulfill({ json: report }));
    await page.route(/\/api\/projects\/1\/activity-reports\/\d{4}\/\d{1,2}\/reopen(\?.*)?$/, async route => {
      expect(new URL(route.request().url()).searchParams.get('version')).toBe('2');
      reopened = true;
      report = { ...report, status: 'DRAFT', version: 3 };
      await route.fulfill({ json: report });
    });
    await page.route(/\/api\/projects\/1\/activity-reports\/\d{4}\/\d{1,2}\/validator$/, async route => {
      validatorUpdated = true;
      report = { ...report, validatorContactId: 202, validatorName: 'Marc Leroy' };
      await route.fulfill({ json: report });
    });
    await page.route('**/api/contacts/by-client/10', route =>
      route.fulfill({
        json: [
          { id: 201, firstName: 'Claire', lastName: 'Martin', email: 'claire@acme.test', clientId: 10 },
          { id: 202, firstName: 'Marc', lastName: 'Leroy', email: 'marc@acme.test', clientId: 10 }
        ]
      })
    );

    await page.goto('/projects/1');
    await page.waitForLoadState('networkidle');
    const card = page.locator('app-activity-report-card');
    await expect(card.locator('[data-report-status]')).toBeVisible();

    await card.locator('[data-choose-validator]').click();
    await page.locator('[data-validator-contact="202"]').click();
    await page.locator('mat-dialog-container button[type="submit"], mat-dialog-container button[mat-flat-button]').last().click();
    await expect.poll(() => validatorUpdated).toBe(true);

    await card.getByRole('button', { name: /reopen/i }).click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => reopened).toBe(true);
  });

  test('3. CV Profile make-default (@Version) and history compare/restore (@Version)', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let profiles = [
      {
        id: 10, name: 'Java Backend', isDefault: true, language: 'FR', headline: 'Lead Java',
        summary: 'Backend expert', skills: ['Java', 'Spring'], missions: null, positions: null,
        archived: false, style: 'CLASSIC', accent: null, photo: false, changes: [], version: 2
      },
      {
        id: 11, name: 'Cloud Architect', isDefault: false, language: 'EN', headline: 'Cloud Arch',
        summary: 'K8s & Cloud', skills: ['Kubernetes'], missions: null, positions: null,
        archived: false, style: 'MODERN', accent: null, photo: false, changes: [], version: 5
      }
    ];
    let defaultQuery = '';
    let restoreQuery = '';

    await page.route('**/api/users/cv-profiles', route => route.fulfill({ json: profiles }));
    await page.route('**/api/users/cv-profiles/sources', route =>
      route.fulfill({ json: { headline: 'Lead', summary: 'Summary', skills: ['Java'], missions: [], positions: [] } })
    );
    await page.route('**/api/users/cv-profiles/11/default*', async route => {
      defaultQuery = new URL(route.request().url()).search;
      profiles = profiles.map(p => ({ ...p, isDefault: p.id === 11, version: p.id === 11 ? 6 : p.version }));
      await route.fulfill({ json: profiles[1] });
    });
    await page.route('**/api/users/cv-profiles/11/history', route =>
      route.fulfill({
        json: [
          {
            id: 91,
            kind: 'EDIT',
            createdAt: '2026-05-01T09:00:00Z',
            details: {
              name: 'Cloud Architect v1', language: 'EN', headline: 'Old Cloud Arch',
              summary: 'Previous summary', skills: ['Docker'], missions: null, positions: null,
              style: 'CLASSIC', accent: null, photo: false
            }
          }
        ]
      })
    );
    await page.route('**/api/users/cv-profiles/11/history/91/restore*', async route => {
      restoreQuery = new URL(route.request().url()).search;
      profiles = profiles.map(p => p.id === 11 ? { ...p, name: 'Cloud Architect v1', version: 7 } : p);
      await route.fulfill({ json: profiles[1] });
    });

    await page.goto('/profile?tab=personal');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-cv-profile="11"]')).toBeVisible();

    await page.locator('[data-cv-profile-menu="11"]').click();
    await page.locator('[data-cv-profile-default]').click();
    await expect.poll(() => defaultQuery).toBe('?version=5');

    await page.locator('[data-cv-profile-menu="11"]').click();
    await page.locator('[data-cv-profile-history]').click();
    await expect(page.locator('[data-cv-revision="91"]')).toBeVisible();
    await page.locator('[data-cv-revision-compare="91"]').click();
    await expect(page.locator('[data-cv-revision-row="headline"]')).toBeVisible();

    await page.locator('[data-cv-revision-restore="91"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').last().click();
    await expect.poll(() => restoreQuery).toBe('?version=6');
  });

  test('4. Project CV versions rename, mark-reviewed and confirmed delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let versions = [
      {
        id: 71,
        projectId: 1,
        label: 'Initial tailored CV',
        language: 'FR',
        createdAt: '2026-05-10T10:00:00Z',
        wording: { headline: 'Staff Java', summary: 'Summary', skills: ['Java'], missions: [], positions: [] },
        changes: [{ kind: 'SKILL_ADDED', label: 'Kubernetes', fields: [] }],
        version: 1
      }
    ];
    let renamedLabel: string | null = null;
    let reviewed = false;
    let deleted = false;

    await page.route('**/api/projects/1', route =>
      route.fulfill({
        json: {
          id: 1, role: 'Senior Java Architect', status: 'INTERVIEW', clientId: 3, clientName: 'Acme',
          dailyRate: 650, workMode: 'HYBRID', startDate: '2026-11-02', durationInMonths: 6,
          techStack: 'Java, Kafka', freelanceId: 1, version: 1
        }
      })
    );
    await page.route('**/api/projects/1/cv-versions', route => route.fulfill({ json: versions }));
    await page.route('**/api/users/cv-shares*', route => route.fulfill({ json: [] }));
    await page.route('**/api/projects/1/cv-versions/71/label', async route => {
      const body = route.request().postDataJSON() as { label: string };
      renamedLabel = body.label;
      versions = [{ ...versions[0], label: body.label }];
      await route.fulfill({ json: versions[0] });
    });
    await page.route('**/api/projects/1/cv-versions/71', async route => {
      if (route.request().method() === 'DELETE') {
        deleted = true;
        versions = [];
        await route.fulfill({ status: 204, body: '' });
      }
    });
    await page.route('**/api/projects/1/cv-versions/71/reviewed*', async route => {
      expect(new URL(route.request().url()).searchParams.get('version')).toBe('1');
      reviewed = true;
      versions = [{ ...versions[0], changes: [], version: 2 }];
      await route.fulfill({ json: versions[0] });
    });

    await page.goto('/projects/1');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-cv-version="71"]')).toBeVisible();

    await page.locator('[data-cv-version-reviewed="71"]').click();
    await expect.poll(() => reviewed).toBe(true);
    await expect(page.locator('[data-cv-version-review="71"]')).toHaveCount(0);

    await page.locator('[data-cv-version-menu="71"]').click();
    await page.locator('[data-cv-version-rename]').click();
    await page.locator('[data-cv-version-label-input]').fill('Final ESN Submission');
    await page.locator('[data-cv-version-label-save]').click();
    await expect.poll(() => renamedLabel).toBe('Final ESN Submission');
    await expect(page.locator('[data-cv-version="71"]')).toContainText('Final ESN Submission');

    await page.locator('[data-cv-version-menu="71"]').click();
    await page.locator('[data-cv-version-delete]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deleted).toBe(true);
  });

  test('5. Simulators Lab auto-optimize and scenario PDF/CSV exports', async ({ page }) => {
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
    const scenario = {
      id: 33,
      name: 'SASU 2026 Base',
      description: 'Baseline comparison',
      taxYear: 2026,
      favorite: false,
      version: 1,
      input: {
        taxYear: 2026, status: 'SASU_IS', tjm: 650, billedDays: 210, vatOptIn: true,
        remuneration: { salaryShare: 0.5, acreEligible: false, hasEmployee: false },
        household: { married: false, children: 0, microVersementLiberatoire: false },
        expenses: {}, optimizations: {}
      }
    };
    let optimized = false;
    let pdfExported = false;
    let csvExported = false;

    await page.route('**/api/simulators/compare', route =>
      route.fulfill({ json: { taxYear: 2026, results: [simResult], bestByCash: 'SASU_IS', bestByWealth: 'SASU_IS' } })
    );
    await page.route('**/api/simulators/simulate', route => route.fulfill({ json: simResult }));
    await page.route('**/api/simulators/levers', route => route.fulfill({ json: { activeLeverDeltas: [], recommendedLevers: [] } }));
    await page.route('**/api/simulators/sweep', route =>
      route.fulfill({ json: { status: 'SASU_IS', points: [], markers: [], optimalWealthSharePercent: 50, optimalSafeSharePercent: 50 } })
    );
    await page.route('**/api/simulators/optimize', async route => {
      optimized = true;
      await route.fulfill({
        json: {
          objective: 'MAX_TOTAL_WEALTH',
          optimalSalaryShare: 0.45,
          optimalBaremeDividends: false,
          wealthGainAnnual: 2500,
          result: { ...simResult, totalNetWealthAnnual: 84200 },
          rationale: 'Balanced salary and dividends maximize wealth.'
        }
      });
    });
    await page.route('**/api/simulators/scenarios', route => route.fulfill({ json: [scenario] }));
    await page.route('**/api/simulators/scenarios/33/export/pdf*', async route => {
      pdfExported = true;
      await route.fulfill({ status: 200, contentType: 'application/pdf', body: '%PDF-1.4\n%%EOF\n' });
    });
    await page.route('**/api/simulators/scenarios/33/export/csv*', async route => {
      csvExported = true;
      await route.fulfill({ status: 200, contentType: 'text/csv', body: 'Metric,Value\nNet,5500\n' });
    });

    await page.goto('/simulators?view=lab');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-sim-auto-optimize]').click();
    await expect.poll(() => optimized).toBe(true);

    await page.goto('/simulators?view=scenarios');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-sim-scenarios-list]')).toContainText('SASU 2026 Base');
    await page.locator('[data-sim-export-pdf]').click();
    await expect.poll(() => pdfExported).toBe(true);
    await page.locator('[data-sim-scenarios-list]').getByRole('button', { name: /csv/i }).click();
    await expect.poll(() => csvExported).toBe(true);
  });

  test('6. Profile Career experience & education edit (@Version) and confirmed delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let experiences = [
      { id: 1, employer: 'Bank Corp', title: 'Java Engineer', startsOn: '2020-01-01', endsOn: '2024-01-01', stack: 'Java', shownPublicly: true, version: 2 }
    ];
    let educations = [
      { id: 2, school: 'INSA Lyon', degree: 'MSc CS', startYear: 2015, endYear: 2020, shownPublicly: true, version: 3 }
    ];
    let updatedExpPayload: Record<string, unknown> | null = null;
    let deletedEdu = false;

    await page.route('**/api/users/experiences', route => route.fulfill({ json: experiences }));
    await page.route('**/api/users/experiences/1', async route => {
      if (route.request().method() === 'PUT') {
        updatedExpPayload = route.request().postDataJSON() as Record<string, unknown>;
        experiences = [{ ...experiences[0], title: String(updatedExpPayload['title']), version: 3 }];
        await route.fulfill({ json: experiences[0] });
      }
    });
    await page.route('**/api/users/educations', route => route.fulfill({ json: educations }));
    await page.route('**/api/users/educations/2', async route => {
      if (route.request().method() === 'DELETE') {
        deletedEdu = true;
        educations = [];
        await route.fulfill({ status: 204, body: '' });
      }
    });

    await page.goto('/profile?tab=personal');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-experience="1"]')).toBeVisible();
    await expect(page.locator('[data-education="2"]')).toBeVisible();

    await page.locator('[data-experience="1"] button[mat-icon-button]').click();
    await page.getByRole('menuitem', { name: /edit/i }).click();
    await page.locator('[data-experience-title]').fill('Principal Java Engineer');
    await page.locator('[data-experience-save]').click();

    await expect.poll(() => updatedExpPayload).not.toBeNull();
    expect(updatedExpPayload!['title']).toBe('Principal Java Engineer');
    expect(updatedExpPayload!['version']).toBe(2);

    await page.locator('[data-education="2"] button[mat-icon-button]').click();
    await page.getByRole('menuitem', { name: /delete/i }).click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => deletedEdu).toBe(true);
    await expect(page.locator('[data-education="2"]')).toHaveCount(0);
  });

  test('7. Kanban board favorite toggle with aria-pressed and card status move', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let favoriteToggled = false;
    let movedToStatus: string | null = null;

    await page.route('**/api/projects/*/favorite*', async route => {
      favoriteToggled = true;
      await route.fulfill({ json: { id: 43, role: 'Data engineer', status: 'CONTACT', isFavorite: true, version: 2 } });
    });
    await page.route('**/api/projects/*/status*', async route => {
      movedToStatus = new URL(route.request().url()).searchParams.get('status');
      await route.fulfill({ json: { id: 43, role: 'Data engineer', status: movedToStatus, version: 3 } });
    });

    await page.goto('/dashboard?view=kanban');
    await page.waitForLoadState('networkidle');
    const favBtn = page.locator('.favorite-btn').first();
    await expect(favBtn).toBeVisible();
    await favBtn.click();
    await expect.poll(() => favoriteToggled).toBe(true);
    await expect(favBtn).toHaveAttribute('aria-pressed', 'true');

    await page.locator('[data-card-move-menu]').first().click();
    await page.locator('.cdk-overlay-pane button[mat-menu-item]:not([disabled])').first().click();
    await expect.poll(() => movedToStatus).not.toBeNull();
  });

  test('8. Mission Portal link rotate & Recurring Expenses address rotate and forwarded draft dismiss', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const wonProject = { id: 1, role: 'Cloud Lead', clientId: 10, clientName: 'Acme', status: 'WON', dailyRate: 700, pricingKind: 'REGIE' };
    let portalRotated = false;
    await page.route('**/api/projects/1', route => route.fulfill({ json: wonProject }));
    await page.route('**/api/projects/1/portal-links', route =>
      route.fulfill({
        json: [
          {
            id: 55, label: 'Acme Sponsor', active: true, openCount: 3, lastOpenedAt: null,
            showCras: true, showInvoices: true, showPurchaseOrders: false, showCompliancePack: false, allowTestimonial: false, version: 1
          }
        ]
      })
    );
    await page.route('**/api/projects/1/portal-links/55/rotate*', async route => {
      portalRotated = true;
      await route.fulfill({
        json: {
          link: { id: 55, projectId: 1, label: 'Acme Sponsor', active: true, openCount: 3, showCras: true, showInvoices: true, showPurchaseOrders: false, showCompliancePack: false, allowTestimonial: false, createdAt: '2026-05-01T10:00:00Z', version: 2 },
          token: 'new-rotated-token-xyz'
        }
      });
    });

    await page.goto('/projects/1');
    await page.waitForLoadState('networkidle');
    const portalCard = page.locator('[data-mission-portal-card]');
    await portalCard.getByRole('button', { name: /rotate|new link/i }).click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => portalRotated).toBe(true);
    await expect(page.locator('[data-portal-revealed-url]')).toContainText('new-rotated-token-xyz');

    let addressRotated = false;
    let draftDismissed = false;
    await page.route('**/api/expenses/recurring', route => route.fulfill({ json: [] }));
    await page.route('**/api/expenses/forwarding-address', route =>
      route.fulfill({ json: { address: 'receipts+abc@inbound.indezy.test' } })
    );
    await page.route('**/api/expenses/forwarding-address/rotate', async route => {
      addressRotated = true;
      await route.fulfill({ json: { address: 'receipts+xyz@inbound.indezy.test' } });
    });
    await page.route('**/api/expenses/forwarded', route =>
      route.fulfill({
        json: draftDismissed ? [] : [
          { id: 901, label: 'SNCF Ticket', subject: 'Receipt', spentOn: '2026-05-12', amountTtc: 89.5, category: 'TRAVEL' }
        ]
      })
    );
    await page.route('**/api/expenses/forwarded/901/dismiss', async route => {
      draftDismissed = true;
      await route.fulfill({ status: 204, body: '' });
    });

    await page.goto('/expenses');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-forwarded-receipts-banner]')).toBeVisible();
    await page.locator('[data-forwarded-receipts-banner]').getByRole('button', { name: /dismiss|ignore/i }).click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => draftDismissed).toBe(true);

    await page.locator('[data-toggle-recurring]').click();
    await page.locator('[data-recurring-expenses-panel]').getByRole('button', { name: /rotate|new address/i }).click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => addressRotated).toBe(true);
    await expect(page.locator('[data-recurring-expenses-panel]')).toContainText('receipts+xyz@inbound.indezy.test');
  });

  test('9. Subcontracting entry delete & Forfait time-entry delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const forfaitProject = {
      id: 1, role: 'Fixed-Price Portal', clientId: 10, clientName: 'Acme', status: 'WON',
      pricingKind: 'FORFAIT', fixedBudget: 40000, dailyRate: null
    };
    let subEntryDeleted = false;
    let timeEntryDeleted = false;

    await page.route('**/api/projects/1', route => route.fulfill({ json: forfaitProject }));
    await page.route('**/api/projects/1/subcontractors', route =>
      route.fulfill({
        json: {
          missionRevenueHt: 40000,
          totalSubcontractedCostHt: subEntryDeleted ? 0 : 2500,
          netMarginHt: subEntryDeleted ? 40000 : 37500,
          netMarginPct: subEntryDeleted ? 100 : 93.8,
          subcontractors: [
            {
              id: 301, partnerName: 'Studio Design', role: 'UX', dailyCostHt: 500, totalDays: subEntryDeleted ? 0 : 5,
              totalCostHt: subEntryDeleted ? 0 : 2500,
              entries: subEntryDeleted ? [] : [{ id: 401, month: '2026-05', days: 5, costHt: 2500, expenseId: null }]
            }
          ]
        }
      })
    );
    await page.route('**/api/projects/1/subcontractors/301/entries/401', async route => {
      if (route.request().method() === 'DELETE') {
        subEntryDeleted = true;
        await route.fulfill({ status: 204, body: '' });
      }
    });
    await page.route('**/api/projects/1/milestones', route =>
      route.fulfill({ json: { fixedBudget: 40000, invoicedHt: 0, milestones: [] } })
    );
    await page.route('**/api/projects/1/time-entries', route =>
      route.fulfill({
        json: {
          fixedBudget: 40000,
          totalLoggedDays: timeEntryDeleted ? 0 : 1,
          effectiveDailyRate: timeEntryDeleted ? null : 40000,
          targetDailyRate: 650,
          health: 'HEALTHY',
          entries: timeEntryDeleted ? [] : [{ id: 601, workedOn: '2026-05-14', days: 1, note: 'Architecture workshop' }]
        }
      })
    );
    await page.route('**/api/projects/1/time-entries/601', async route => {
      if (route.request().method() === 'DELETE') {
        timeEntryDeleted = true;
        await route.fulfill({ status: 204, body: '' });
      }
    });

    await page.goto('/projects/1');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-subcontracting-card] .sub-entries li')).toHaveCount(1);
    await page.locator('[data-subcontracting-card] .sub-entries li button').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => subEntryDeleted).toBe(true);

    await expect(page.locator('[data-forfait-tracking-card] .ft-time-list li')).toHaveCount(1);
    await page.locator('[data-forfait-tracking-card] .ft-time-list li button').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => timeEntryDeleted).toBe(true);
  });

  test('10. Contact network relation unlink and Contact interactions load', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let unlinked = false;
    await page.route('**/api/contacts/1', route =>
      route.fulfill({
        json: {
          id: 1, firstName: 'Claire', lastName: 'Martin', email: 'claire@acme.test',
          clientId: 10, clientName: 'Acme Corp', version: 1
        }
      })
    );
    await page.route('**/api/contacts/1/relations', route =>
      route.fulfill({
        json: unlinked ? [] : [
          { contactId: 1, otherId: 2, otherName: 'Marc Leroy', otherCompanyName: 'Beta ESN', note: 'Co-recruiter' }
        ]
      })
    );
    await page.route('**/api/contacts/1/relations/2', async route => {
      if (route.request().method() === 'DELETE') {
        unlinked = true;
        await route.fulfill({ status: 204, body: '' });
      }
    });
    await page.route('**/api/contacts/1/interactions', route =>
      route.fulfill({ json: { lastContactedOn: null, total: 0, replyRate: null, bestChannel: null, interactions: [] } })
    );

    await page.goto('/contacts/1');
    await page.waitForLoadState('networkidle');
    const netCard = page.locator('app-contact-network');
    await expect(netCard).toContainText('Marc Leroy');
    await netCard.locator('button[mat-icon-button]').first().click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => unlinked).toBe(true);
  });

  test('11. Offer block suggestion dismiss & Availability waiting queue retry and cancel', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let suggestionDismissed = false;
    await page.route('**/api/offers/blocked-publishers/suggestions', route =>
      route.fulfill({ json: [{ name: 'SpamESN', hidden: 6 }] })
    );
    await page.route('**/api/offers/blocked-publishers/suggestions/dismiss*', async route => {
      suggestionDismissed = true;
      await route.fulfill({ status: 204, body: '' });
    });
    await page.route('**/api/offers?*', route =>
      route.fulfill({ json: { content: [], totalElements: 0, totalPages: 0, number: 0, size: 20 } })
    );
    await page.route('**/api/offers/searches', route => route.fulfill({ json: [] }));
    await page.route('**/api/offers/facets*', route => route.fulfill({ json: { regions: [], sites: [] } }));

    await page.goto('/offers');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-block-suggestion="SpamESN"]')).toBeVisible();
    await page.locator('[data-block-suggestion-decline]').click();
    await expect.poll(() => suggestionDismissed).toBe(true);
    await expect(page.locator('[data-block-suggestion="SpamESN"]')).toHaveCount(0);

    // Availability waiting queue retry & cancel on Dashboard bench/availability dialog
    let retried = false;
    let cancelled = false;
    let waiting = [
      { id: 801, contactId: 1, name: 'Alice Martin', company: 'Acme', subject: 'Available', sendAt: '2026-06-01T09:00:00Z', failedAt: '2026-06-01T09:05:00Z', lastError: 'SMTP timeout' },
      { id: 802, contactId: 2, name: 'Bob Leroy', company: 'Beta', subject: 'Available', sendAt: '2026-06-02T09:00:00Z', failedAt: null }
    ];
    await page.route('**/api/projects/stats/dashboard/1*', route =>
      route.fulfill({
        json: {
          ...emptyDashboardStats,
          totalProjects: 2, activeProjects: 1, averageDailyRate: 650,
          benchPlan: {
            projectId: 42, role: 'Java developer', endDate: '2026-07-01', weeksLeft: 4,
            weeklyGoal: 5, addedThisWeek: 2, activeOpportunities: 1, advancedOpportunities: 0, daysSinceLastAdded: 2
          }
        }
      })
    );
    await page.route('**/api/contacts/emails/availability-recipients', route => route.fulfill({ json: [] }));
    await page.route('**/api/contacts/emails/status', route => route.fulfill({ json: { available: true, sentToday: 2, dailyMax: 50 } }));
    await page.route('**/api/contacts/emails/scheduled', route => route.fulfill({ json: waiting }));
    await page.route('**/api/contacts/emails/campaigns', route => route.fulfill({ json: [] }));
    await page.route('**/api/contacts/emails/scheduled/801/retry', async route => {
      retried = true;
      waiting = waiting.map(w => w.id === 801 ? { ...w, failedAt: null, lastError: null } : w);
      await route.fulfill({ json: waiting[0] });
    });
    await page.route('**/api/contacts/emails/scheduled/802', async route => {
      if (route.request().method() === 'DELETE') {
        cancelled = true;
        waiting = waiting.filter(w => w.id !== 802);
        await route.fulfill({ status: 204, body: '' });
      }
    });

    await page.goto('/dashboard');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-bench-prospect]').click();
    await expect(page.locator('[data-scheduled-email="801"]')).toBeVisible();
    await page.locator('[data-scheduled-email="801"] [data-scheduled-email-retry]').click();
    await expect.poll(() => retried).toBe(true);
    await page.locator('[data-scheduled-email="802"] [data-scheduled-email-cancel]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').last().click();
    await expect.poll(() => cancelled).toBe(true);
  });

  test('12. Network SIRET verify, For-You reset & Login verification resend', async ({ page, context }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page, false, false);

    let verifiedCalled = false;
    let forYouReset = false;

    await page.route('**/api/network/membership/about', route =>
      route.fulfill({ json: { about: 'Java consultant', showMissions: true, version: 1 } })
    );
    await page.route('**/api/network/notifications/settings', route => route.fulfill({ json: { off: [], emailed: [] } }));
    await page.route('**/api/network/restrictions', route => route.fulfill({ json: { muted: [], blocked: [] } }));
    await page.route('**/api/network/invitations', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/membership/verification*', async route => {
      verifiedCalled = true;
      await route.fulfill({
        json: {
          joined: true, handle: ME_CARD.handle,
          fields: { photo: true, headline: true, stack: true, location: true, availability: true, languages: true, remote: true },
          availability: { mode: 'AUTO', date: null },
          card: { ...ME_CARD, verified: true },
          privateCard: false, esnSuggestions: false, contactSuggestions: true
        }
      });
    });

    await page.goto('/profile?tab=network');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-network-verify]').click();
    await expect.poll(() => verifiedCalled).toBe(true);

    await page.route('**/api/network/feed?*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
    await page.route('**/api/network/feed/for-you?*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
    await page.route('**/api/network/feed/for-you/dismissals', async route => {
      if (route.request().method() === 'DELETE') {
        forYouReset = true;
        await route.fulfill({ status: 204, body: '' });
      }
    });

    await page.goto('/network?tab=forYou');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-for-you-reset]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => forYouReset).toBe(true);

    // Login unverified resend verification email (fresh page without mockWorkspaceSession init script)
    let resendEmail: string | null = null;
    const loginPage = await context.newPage();
    await loginPage.addInitScript(() => {
      localStorage.clear();
      localStorage.setItem('indezy-lang', 'en');
    });
    await loginPage.route('**/api/auth/login', route =>
      route.fulfill({ status: 403, json: { emailVerificationRequired: true, message: 'Email not verified' } })
    );
    await loginPage.route('**/api/auth/verify-email/resend', async route => {
      resendEmail = (route.request().postDataJSON() as { email: string }).email;
      await route.fulfill({ status: 200, json: {} });
    });
    await loginPage.goto('/login');
    await loginPage.waitForLoadState('networkidle');
    await loginPage.locator('input[type="email"]').fill('new@example.com');
    await loginPage.locator('input[type="password"]').fill('SecretPass123!');
    await loginPage.locator('button[type="submit"]').click();
    await expect(loginPage.locator('[data-login-resend]')).toBeVisible();
    await loginPage.locator('[data-login-resend]').click();
    await expect.poll(() => resendEmail).toBe('new@example.com');
    await loginPage.close();
  });
});
