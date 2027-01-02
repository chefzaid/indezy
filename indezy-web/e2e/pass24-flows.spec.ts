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

async function mockNetworkBaseline(page: Page, admin = false): Promise<void> {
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
  await page.route('**/api/network/messages/settings', route => route.fulfill({ json: { readReceipts: true, typing: true, presence: true, requests: true, version: 1 } }));
  await page.route('**/api/network/events*', route => route.fulfill({ status: 200, contentType: 'text/event-stream', body: '' }));
  await page.route('**/api/network/members/workspace/page', route =>
    route.fulfill({ json: { card: ME_CARD, followers: 12, following: 8, own: true, followed: false, requested: false, privateCard: false, muted: false, blocked: false, pinnedPostId: null } })
  );
  await page.route('**/api/network/page-views*', route => route.fulfill({ json: { viewers: 4, named: [], privateViewing: false, more: false, page: 0, version: 1 } }));
}

function buildForecast(balance: number, months = 12) {
  const timeline = Array.from({ length: months }, (_, i) => {
    const month = `2027-${String((i % 12) + 1).padStart(2, '0')}`;
    return {
      month,
      invoiceInflows: 11000,
      missionInflows: 11000,
      cashIn: 11000,
      taxesOut: 1500,
      contributionsOut: 2200,
      expensesOut: 600,
      remunerationDraw: 3500,
      netCashflow: 3200,
      endingBalance: balance + (i + 1) * 3200
    };
  });
  return {
    startingBalance: balance,
    months,
    netCashNext30d: 3200,
    netCashNext90d: 9600,
    runwayMonths: 14,
    minProjectedBalance: balance + 3200,
    minBalanceMonth: timeline[0].month,
    taxReserve: {
      safeToPayYourself: Math.max(0, balance - 4000),
      totalTaxReserve: 4000,
      netVatReserve: 1800,
      accruedContributions: 2200,
      upcomingTaxes90d: 3000
    },
    timeline
  };
}

test.describe('Pass 24 — 12 Zero-E2E Interactive Workflows', () => {
  test('1. Auth Verify Email: expired link failure alert and inline verification resend', async ({ page }) => {
    await page.addInitScript(() => localStorage.setItem('indezy-lang', 'en'));
    await page.route('**/api/auth/sso', route => route.fulfill({ json: { enabled: false } }));
    await page.route('**/api/auth/verify-email', route =>
      route.fulfill({ status: 400, json: { message: 'Link expired' } })
    );
    let resentEmail: string | null = null;
    await page.route('**/api/auth/verify-email/resend', async route => {
      const body = route.request().postDataJSON() as { email?: string };
      resentEmail = body.email ?? null;
      await route.fulfill({ status: 204, body: '' });
    });

    await page.goto('/verify-email?token=expired-token-123');
    await expect(page.locator('[data-verify-confirm]')).toBeVisible();
    await page.locator('[data-verify-confirm]').click();

    await expect(page.locator('[data-verify-failed]')).toBeVisible();
    await expect(page.locator('[data-verify-resend-form]')).toBeVisible();
    await page.locator('[data-verify-resend-email]').fill('freelance@example.test');
    await page.locator('[data-verify-resend-submit]').click();

    await expect.poll(() => resentEmail).toBe('freelance@example.test');
    await expect(page.locator('[data-verify-resent]')).toBeVisible();
  });

  test('2. Network Sidebar: follow suggested member and navigate via trending tag and all-members links', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let followedHandle: string | null = null;
    await page.route('**/api/network/tags/mine', route => route.fulfill({ json: ['java'] }));
    await page.route('**/api/network/suggestions', route =>
      route.fulfill({
        json: [
          { card: PEER_CARD, sharedSkills: ['Java'], sameCity: false, sameEsn: null, fromContacts: false, followedBy: [] }
        ]
      })
    );
    await page.route('**/api/network/tags/trending', route =>
      route.fulfill({ json: [{ tag: 'kubernetes', posts: 9 }, { tag: 'spring', posts: 4 }] })
    );
    await page.route('**/api/network/feed*', route => route.fulfill({ json: { posts: [], more: false } }));
    await page.route('**/api/network/rate-benchmark', route => route.fulfill({ status: 204, body: '' }));
    await page.route('**/api/network/esn-scorecards', route => route.fulfill({ status: 204, body: '' }));
    await page.route('**/api/network/members/claire_d/follow', async route => {
      followedHandle = 'claire_d';
      await route.fulfill({ json: { card: PEER_CARD, followed: true, requested: false, privateCard: false } });
    });
    await page.route('**/api/network/tags/kubernetes*', route =>
      route.fulfill({ json: { tag: 'kubernetes', followed: false, posts: { posts: [], page: 0, more: false }, members: [], meetups: [], followers: 12 } })
    );
    await page.route('**/api/network/events*', route => route.fulfill({ json: { meetups: [], more: false } }));
    await page.route('**/api/offers*', route => route.fulfill({ json: { content: [], totalElements: 0, totalPages: 0, page: 0, size: 20 } }));

    await page.route('**/api/network/members?*', route =>
      route.fulfill({ json: { members: [], total: 0, page: 0, size: 20, followed: [], requested: [], privateCards: [] } })
    );
    await page.route('**/api/network/follow-requests*', route => route.fulfill({ json: [] }));

    await page.goto('/network/members');
    const suggestions = page.locator('[data-side-suggestions]').first();
    await expect(suggestions).toBeVisible();
    const row = suggestions.locator('[data-side-suggestion="claire_d"]');
    await expect(row).toBeVisible();

    await row.locator('[data-side-follow]').click();
    await expect.poll(() => followedHandle).toBe('claire_d');

    const trending = page.locator('[data-side-trending]').first();
    await expect(trending.locator('[data-side-tag="kubernetes"]')).toBeVisible();
    await trending.locator('[data-side-tag="kubernetes"]').click();
    await expect(page).toHaveURL(/\/network\/tags\/kubernetes/);
  });

  test('3. Project Form: inline ESN middleman & source creation plus unlinking a prefilled offer', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let createdClientPayload: Record<string, unknown> | null = null;
    let createdSourcePayload: Record<string, unknown> | null = null;

    await page.route('**/api/offers/link', route =>
      route.fulfill({
        json: {
          status: 'FOUND',
          siteName: 'Free-Work',
          url: 'https://www.free-work.com/fr/tech-it/java/42',
          offer: {
            id: 77,
            siteName: 'Free-Work',
            title: 'Staff Java Consultant',
            company: 'Nova ESN',
            city: 'Paris',
            rateMin: 680,
            rateMax: 740,
            skills: ['Java', 'Kafka']
          },
          draft: {
            project: {
              role: 'Staff Java Consultant',
              dailyRate: 700,
              techStack: 'Java, Kafka',
              workMode: 'HYBRID',
              link: 'https://www.free-work.com/fr/tech-it/java/42'
            },
            clientName: 'Nova ESN',
            clientIsFinal: false,
            sourceName: 'Free-Work'
          }
        }
      })
    );
    await page.route('**/api/clients', async route => {
      if (route.request().method() === 'POST') {
        createdClientPayload = route.request().postDataJSON() as Record<string, unknown>;
        await route.fulfill({
          status: 201,
          json: { id: 501, companyName: createdClientPayload['companyName'], city: createdClientPayload['city'], isFinal: false }
        });
        return;
      }
      await route.continue();
    });
    await page.route('**/api/sources', async route => {
      if (route.request().method() === 'POST') {
        createdSourcePayload = route.request().postDataJSON() as Record<string, unknown>;
        await route.fulfill({
          status: 201,
          json: { id: 601, name: createdSourcePayload['name'], type: createdSourcePayload['type'] ?? 'JOB_BOARD' }
        });
        return;
      }
      await route.continue();
    });

    await page.goto('/projects/new?from=link&url=https://www.free-work.com/fr/tech-it/java/42');
    await expect(page.locator('[data-from-offer]')).toBeVisible();

    await page.locator('[data-inline-add-middleman]').click();
    await expect(page.locator('[data-inline-client-panel]')).toBeVisible();
    await page.locator('[data-inline-client-name]').fill('Apex ESN');
    await page.locator('[data-inline-client-city]').fill('Lyon');
    await page.locator('[data-inline-client-save]').click();
    await expect.poll(() => createdClientPayload?.['companyName']).toBe('Apex ESN');
    expect(createdClientPayload?.['isFinal']).toBe(false);
    await expect(page.locator('[data-inline-client-panel]')).toHaveCount(0);

    await page.locator('[data-inline-add-source]').click();
    await expect(page.locator('[data-inline-source-panel]')).toBeVisible();
    await page.locator('[data-inline-source-name]').fill('Direct Referral Board');
    await page.locator('[data-inline-source-save]').click();
    await expect.poll(() => createdSourcePayload?.['name']).toBe('Direct Referral Board');
    await expect(page.locator('[data-inline-source-panel]')).toHaveCount(0);

    await page.locator('[data-unlink-offer]').click();
    await expect(page.locator('[data-from-offer]')).toHaveCount(0);
  });

  test('4. Simulators: workspace prefill, inline expenses strip (monthly/annual), and custom PAS mode', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const comparePayloads: Array<Record<string, unknown>> = [];
    const simResult = {
      status: 'SASU_IS',
      taxYear: 2027,
      annualRevenueHt: 145000,
      operatingExpenses: 9200,
      socialContributions: 18500,
      corporateTax: 9400,
      incomeTax: 14200,
      flatTaxAndPs: 11200,
      pumaTax: 0,
      netImmediateCashAnnual: 82500,
      netImmediateCashMonthly: 6875,
      taxFreePerksAnnual: 2400,
      retirementAndSavingsAnnual: 4000,
      retainedCompanyCashAnnual: 0,
      totalNetWealthAnnual: 88900,
      effectiveRetentionPercent: 61.3,
      cdiEquivalentGrossAnnual: 118000,
      salaryGross: 36000,
      salaryNetBeforeIr: 28000,
      dividendsGross: 42000,
      dividendsNet: 30800,
      socialProtection: { retirementQuarters: 4, dailySicknessBenefit: 55, unemploymentCovered: false, healthcareCovered: true, pumaTriggered: false, pumaAmount: 0 },
      pasSummary: { effectiveIrRatePercent: 14.5, personalPasRate: 16, customPasMode: true, estimatedPasRegularization: 0, quarterlyAdvance: 0 },
      expensesBreakdown: { totalDeductibleHt: 9200, taxFreeReimbursementsTotal: 2400, estimatedTaxSavingsAnnual: 3800, realNetPersonalCostAnnual: 3000, items: [] },
      formulaTrail: [],
      alerts: [],
      optimizationDeltas: []
    };

    await page.route('**/api/simulators/parameters*', route =>
      route.fulfill({ json: { year: 2027, years: [2026, 2027], defaultStatus: 'SASU_IS' } })
    );
    await page.route('**/api/simulators/prefill', route =>
      route.fulfill({
        json: {
          tjm: 720,
          billedDays: 205,
          vatExempt: false,
          legalForm: 'SASU',
          annualExpenses: 6400,
          kmPerYear: 4500,
          vehicleHorsepower: 6,
          vehicleElectric: true,
          accidentWorkRate: 1.2
        }
      })
    );
    await page.route('**/api/simulators/compare', async route => {
      comparePayloads.push(route.request().postDataJSON() as Record<string, unknown>);
      await route.fulfill({ json: { results: [simResult], bestCashStatus: 'SASU_IS', bestWealthStatus: 'SASU_IS' } });
    });

    await page.goto('/simulators');
    await expect(page.locator('[data-sim-prefill]')).toBeVisible();
    await page.locator('[data-sim-prefill]').click();

    await page.locator('[data-sim-toggle-inline-expenses]').click();
    await expect(page.locator('[data-sim-inline-expenses-panel]')).toBeVisible();
    await page.locator('[data-sim-inline-exp-period] button').nth(1).click();
    await page.locator('[data-sim-inline-meal-days]').fill('140');
    await page.locator('[data-sim-inline-km]').fill('6000');

    await page.locator('[data-sim-toggle-pas]').click();
    await expect(page.locator('[data-sim-pas-panel]')).toBeVisible();
    await page.locator('[data-sim-custom-pas-toggle] input').click();

    await expect.poll(() =>
      comparePayloads.some(p => {
        const input = p['input'] as { household?: { useCustomPasRate?: boolean }; expenses?: { mealAloneDays?: number; kmPerYear?: number } } | undefined;
        return input?.household?.useCustomPasRate === true && input?.expenses?.mealAloneDays === 140 && input?.expenses?.kmPerYear === 6000;
      })
    ).toBe(true);
  });

  test('5. Network Feed: schedule a post for later from the feed composer', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let scheduledPayload: Record<string, unknown> | null = null;
    await page.route('**/api/network/tags/mine', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/suggestions', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/tags/trending', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/feed*', route => route.fulfill({ json: { posts: [], more: false } }));
    await page.route('**/api/network/rate-benchmark', route => route.fulfill({ status: 204, body: '' }));
    await page.route('**/api/network/esn-scorecards', route => route.fulfill({ status: 204, body: '' }));
    await page.route('**/api/network/drafts', async route => {
      if (route.request().method() === 'POST') {
        scheduledPayload = route.request().postDataJSON() as Record<string, unknown>;
        await route.fulfill({
          status: 201,
          json: { id: 91, text: scheduledPayload['text'], scheduledAt: scheduledPayload['scheduledAt'], kind: 'POST', files: [] }
        });
        return;
      }
      await route.fulfill({ json: [] });
    });

    await page.goto('/network');
    await page.locator('[data-composer-text]').fill('Sharing our Q3 TJM lessons learned with #java peers.');
    await page.locator('[data-schedule-toggle]').click();
    await expect(page.locator('[data-schedule-at]')).toBeVisible();
    await page.locator('[data-schedule-at]').fill('2027-06-15T09:30');
    await expect(page.locator('[data-publish]')).toBeDisabled();
    await page.locator('[data-keep-draft]').click();

    await expect.poll(() => Boolean(scheduledPayload?.['scheduledAt'])).toBe(true);
    expect(scheduledPayload?.['text']).toContain('Q3 TJM lessons');
    await expect(page.locator('[data-composer-text]')).toHaveValue('');
  });

  test('6. Network Ideas: inline edit as author, admin status/note answer, and duplicate merge', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page, true);

    const idea1 = {
      id: 101,
      title: 'Dark mode PDF export',
      description: 'Allow choosing a dark accent palette.',
      category: 'BILLING',
      status: 'OPEN',
      statusNote: null as string | null,
      votes: 12,
      voted: true,
      own: true,
      author: ME_CARD,
      createdAt: '2027-01-01T10:00:00Z',
      mergedIntoId: null as number | null,
      mergedIntoTitle: null as string | null,
      version: 1
    };
    const idea2 = {
      id: 102,
      title: 'Custom invoice color palettes',
      description: 'Support custom brand accents.',
      category: 'BILLING',
      status: 'PLANNED',
      statusNote: 'On Q2 roadmap',
      votes: 28,
      voted: false,
      own: false,
      author: PEER_CARD,
      createdAt: '2027-01-01T08:00:00Z',
      mergedIntoId: null,
      mergedIntoTitle: null,
      version: 1
    };
    let ideas = [idea1, idea2];
    let mergedTarget: string | null = null;

    await page.route('**/api/network/ideas?*', route =>
      route.fulfill({ json: { ideas, page: 0, more: false, administrator: true } })
    );
    await page.route('**/api/network/ideas/101', async route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as { title: string; description: string };
        idea1.title = body.title;
        idea1.description = body.description;
        idea1.version += 1;
        await route.fulfill({ json: idea1 });
        return;
      }
      await route.continue();
    });
    await page.route('**/api/network/ideas/101/status', async route => {
      const body = route.request().postDataJSON() as { status: string; note: string };
      idea1.status = body.status;
      idea1.statusNote = body.note;
      idea1.version += 1;
      await route.fulfill({ json: idea1 });
    });
    await page.route('**/api/network/ideas/101/merge*', async route => {
      mergedTarget = new URL(route.request().url()).searchParams.get('into');
      idea1.status = 'MERGED';
      idea1.mergedIntoId = 102;
      idea1.mergedIntoTitle = idea2.title;
      ideas = [idea1, idea2];
      await route.fulfill({ json: idea1 });
    });
    await page.route('**/api/network/suggestions', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/tags/trending', route => route.fulfill({ json: [] }));

    await page.goto('/network/ideas');
    const card = page.locator('[data-idea="101"]');
    await expect(card).toBeVisible();

    await card.locator('[data-idea-actions]').click();
    await page.locator('[data-idea-edit]').click();
    await expect(card.locator('[data-idea-edit-form]')).toBeVisible();
    await card.locator('[data-idea-edit-title]').fill('Dark accent PDF templates');
    await card.locator('[data-idea-edit-description]').fill('Updated description for dark accents.');
    await card.locator('[data-idea-edit-save]').click();
    await expect(card).toContainText('Dark accent PDF templates');

    await card.locator('[data-idea-actions]').click();
    await page.locator('[data-idea-answer]').click();
    await expect(card.locator('[data-idea-answer-form]')).toBeVisible();
    await card.locator('[data-idea-answer-status]').click();
    await page.getByRole('option', { name: 'Planned', exact: true }).click();
    await card.locator('[data-idea-answer-note]').fill('Scheduled for next release.');
    await card.locator('[data-idea-answer-save]').click();
    await expect(card.locator('[data-idea-note]')).toContainText('Scheduled for next release.');

    await card.locator('[data-idea-actions]').click();
    await page.locator('[data-idea-merge]').click();
    await expect(card.locator('[data-idea-merge-form]')).toBeVisible();
    await card.locator('[data-idea-merge-search]').fill('palettes');
    await card.locator('[data-idea-merge-into]').click();
    await page.locator('mat-option').filter({ hasText: '#102' }).click();
    await card.locator('[data-idea-merge-save]').click();
    await expect.poll(() => mergedTarget).toBe('102');
    await expect(card).toHaveCount(0);
  });

  test('7. Activity Validator Dialog: inline create new validator contact and submit CRA without email', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const wonProject = {
      id: 42,
      role: 'Lead Java Architect',
      dailyRate: 700,
      status: 'WON',
      clientId: 3,
      clientName: 'Acme',
      startDate: '2027-01-01',
      durationInMonths: 6,
      freelanceId: 1,
      version: 2
    };
    const now = new Date();
    const draftReport = {
      id: 55,
      projectId: 42,
      year: now.getFullYear(),
      month: now.getMonth() + 1,
      status: 'DRAFT',
      days: [{ date: `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-04`, kind: 'WORKED' }],
      workedDays: 1,
      onsiteDays: 0,
      remoteDays: 0,
      absenceDays: 0,
      businessDays: 20,
      publicHolidays: [],
      comment: '',
      version: 1
    };
    let createdValidatorContact: Record<string, unknown> | null = null;
    let submittedWithoutEmail = false;

    await page.route('**/api/projects/42', async route => {
      if (route.request().method() === 'GET') {
        await route.fulfill({ json: wonProject });
        return;
      }
      if (route.request().method() === 'PUT') {
        await route.fulfill({ json: { ...wonProject, activityValidatorId: 901, version: 3 } });
        return;
      }
      await route.continue();
    });
    await page.route('**/api/projects/42/activity-reports', route => route.fulfill({ json: [draftReport] }));
    await page.route('**/api/projects/42/activity-reports/*/*/submit', async route => {
      const body = route.request().postDataJSON() as { validatorContactId?: number } | null;
      if (!body?.validatorContactId) {
        submittedWithoutEmail = true;
      }
      await route.fulfill({
        json: {
          report: { ...draftReport, status: 'SUBMITTED', version: 2 },
          validationUrl: 'https://indezy.local/activity-report#tok',
          emailSent: Boolean(body?.validatorContactId)
        }
      });
    });
    await page.route('**/api/projects/42/activity-reports/*/*', route => route.fulfill({ json: draftReport }));
    await page.route('**/api/contacts', async route => {
      if (route.request().method() === 'POST') {
        createdValidatorContact = route.request().postDataJSON() as Record<string, unknown>;
        await route.fulfill({
          status: 201,
          json: { id: 901, firstName: createdValidatorContact['firstName'], lastName: '', email: createdValidatorContact['email'], clientId: 3, clientName: 'Acme' }
        });
        return;
      }
      await route.fulfill({ json: [] });
    });
    await page.route('**/api/contacts/by-client/*', route => route.fulfill({ json: [] }));

    await page.goto('/projects/42');
    const submitBtn = page.locator('app-activity-report-card button').filter({ hasText: /Send for approval/i });
    await expect(submitBtn).toBeVisible();
    await submitBtn.click();

    await expect(page.locator('[data-validator-new]')).toBeVisible();
    await page.locator('[data-validator-new]').click();
    await page.locator('[data-validator-first-name]').fill('Sophie');
    await page.locator('[data-validator-email]').fill('sophie.cra@acme.test');
    await page.locator('[data-validator-confirm]').click();
    await expect.poll(() => createdValidatorContact?.['email']).toBe('sophie.cra@acme.test');

    // Reopen validator chooser via send-without-email flow on a fresh draft load
    await page.goto('/projects/42');
    await expect(submitBtn).toBeVisible();
    await submitBtn.click();
    await expect(page.locator('[data-validator-without]')).toBeVisible();
    await page.locator('[data-validator-without]').click();
    await expect.poll(() => submittedWithoutEmail).toBe(true);
  });

  test('8. Dashboard Availability Emails: show-all >20 recipients, copy personalized message, and prospect again from past campaign', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const recipients = Array.from({ length: 24 }, (_, idx) => ({
      id: idx + 1,
      name: `Recruiter ${idx + 1}`,
      firstName: `Recruiter${idx + 1}`,
      email: `rec${idx + 1}@esn.test`,
      company: `ESN ${idx + 1}`,
      contactedRecently: false,
      emailBounced: false
    }));
    const pastCampaign = {
      id: 401,
      name: 'Spring Outreach',
      startedAt: '2027-01-01T09:00:00Z',
      sent: 20,
      answered: 4,
      interested: 2,
      opportunities: 1,
      interviews: 1,
      won: 0,
      waiting: 0,
      recipientContactIds: Array.from({ length: 20 }, (_, i) => i + 1)
    };

    await page.route(/\/api\/projects\/stats\/dashboard\/1/, route =>
      route.fulfill({
        json: {
          ...emptyDashboardStats,
          totalProjects: 3,
          activeProjects: 1,
          averageDailyRate: 680,
          benchPlan: {
            projectId: 42,
            role: 'Java Lead',
            endDate: '2027-02-01',
            weeksLeft: 5,
            activeOpportunities: 1,
            advancedOpportunities: 0,
            addedThisWeek: 1,
            daysSinceLastAdded: 3,
            weeklyGoal: 3
          }
        }
      })
    );
    await page.route('**/api/ai/availability**', route =>
      route.fulfill({ json: { linkedin: 'Available soon.', network: 'Free next month.', availableFrom: '2027-02-01' } })
    );
    await page.route('**/api/contacts/emails/availability-recipients*', route => route.fulfill({ json: recipients }));
    await page.route('**/api/contacts/emails/campaigns*', route => route.fulfill({ json: [pastCampaign] }));
    await page.route('**/api/contacts/emails/status*', route => route.fulfill({ json: { sentToday: 0, dailyMax: 50, emailsAvailable: true } }));
    await page.route('**/api/contacts/emails/scheduled*', route => route.fulfill({ json: [] }));
    await page.route('**/api/email-templates*', route => route.fulfill({ json: [] }));
    await page.route('**/api/users/cv-profiles*', route => route.fulfill({ json: [] }));
    await page.route('**/api/sequences*', route => route.fulfill({ json: [] }));

    await page.goto('/dashboard');
    await expect(page.locator('[data-bench-announce]')).toBeVisible();
    await page.locator('[data-bench-announce]').click();
    const dialog = page.locator('mat-dialog-container').last();
    await expect(dialog).toBeVisible();
    const summaryToggle = dialog.locator('app-availability-emails details > summary').first();
    await expect(summaryToggle).toBeVisible();
    await summaryToggle.click();

    await expect(dialog.locator('[data-availability-emails-show-all]')).toBeVisible();
    await dialog.locator('[data-availability-emails-show-all]').click();
    await expect(dialog.locator('[data-availability-emails-show-all]')).toHaveCount(0);

    await expect(dialog.locator('[data-availability-campaigns]')).toBeVisible();
    await expect(dialog.locator('[data-campaign-again="401"]')).toBeVisible();
    await dialog.locator('[data-campaign-again="401"]').click();
    // Only the 4 unreached contacts (21..24) remain selected for prospecting again
    await expect(dialog.locator('[data-availability-emails-send]')).toContainText('4');
    await expect(dialog.locator('[data-recipient-copy="21"]')).toBeVisible();
    await dialog.locator('[data-recipient-copy="21"]').click();
  });

  test('9. Profile Network: edit About-Me bio, toggle show won missions, and lift restriction', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let savedAbout: { about?: string; showMissions?: boolean } | null = null;
    let unmutedHandle: string | null = null;
    let restrictions = { muted: [PEER_CARD], blocked: [] };

    await page.route('**/api/network/membership/about', async route => {
      if (route.request().method() === 'PUT') {
        savedAbout = route.request().postDataJSON() as { about?: string; showMissions?: boolean };
        await route.fulfill({ json: { about: savedAbout.about, showMissions: savedAbout.showMissions, version: 2 } });
        return;
      }
      await route.fulfill({ json: { about: 'Initial bio', showMissions: false, version: 1 } });
    });
    await page.route('**/api/network/restrictions', route => route.fulfill({ json: restrictions }));
    await page.route('**/api/network/members/claire_d/mute', async route => {
      if (route.request().method() === 'DELETE') {
        unmutedHandle = 'claire_d';
        restrictions = { muted: [], blocked: [] };
        await route.fulfill({ status: 204, body: '' });
        return;
      }
      await route.continue();
    });
    await page.route('**/api/network/notifications/settings', route => route.fulfill({ json: { off: [], emailed: [], version: 1 } }));
    await page.route('**/api/network/invitations', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/follow-requests*', route => route.fulfill({ json: [] }));

    await page.goto('/profile?tab=network');
    await expect(page.locator('[data-network-about]')).toBeVisible();
    await page.locator('[data-network-about-text]').fill('Principal Java & Cloud architect focused on distributed fintech systems.');
    await page.locator('[data-network-show-missions] button').click();
    await page.locator('[data-network-about-save]').click();

    await expect.poll(() => savedAbout?.showMissions).toBe(true);
    expect(savedAbout?.about).toContain('distributed fintech');

    const restrictionsSection = page.locator('[data-network-restrictions]');
    await expect(restrictionsSection).toBeVisible();
    await restrictionsSection.locator('[data-lift="muted:claire_d"]').click();
    await expect.poll(() => unmutedHandle).toBe('claire_d');
  });

  test('10. Network Search Results: short-query guard, member filters, load-more pagination, and empty tab state', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const post1 = {
      id: 301,
      text: 'Hiring a Java / Kafka architect for a remote bank project.',
      kind: 'POST',
      author: PEER_CARD,
      createdAt: '2027-01-01T10:00:00Z',
      likes: 2,
      liked: false,
      comments: 0,
      reposts: 0,
      reposted: false,
      saved: false,
      own: false,
      version: 1
    };
    const post2 = { ...post1, id: 302, text: 'Second page Java search hit.' };
    let memberPageRequested = -1;
    let postPageRequested = -1;

    await page.route('**/api/network/suggestions', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/tags/trending', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/search/members*', async route => {
      const url = new URL(route.request().url());
      const pg = Number(url.searchParams.get('page') ?? '0');
      const remote = url.searchParams.get('remote') === 'true';
      memberPageRequested = pg;
      if (remote && pg === 0) {
        await route.fulfill({
          json: { members: [PEER_CARD], total: 2, page: 0, more: true, followed: [], requested: [], privateCards: [], mutual: {} }
        });
        return;
      }
      if (pg === 1) {
        await route.fulfill({
          json: { members: [SECOND_CARD], total: 2, page: 1, more: false, followed: [], requested: [], privateCards: [], mutual: {} }
        });
        return;
      }
      await route.fulfill({
        json: { members: [PEER_CARD], total: 2, page: 0, more: true, followed: [], requested: [], privateCards: [], mutual: {} }
      });
    });
    await page.route('**/api/network/search/posts*', async route => {
      const pg = Number(new URL(route.request().url()).searchParams.get('page') ?? '0');
      postPageRequested = pg;
      await route.fulfill({ json: { posts: [pg === 0 ? post1 : post2], page: pg, more: pg === 0 } });
    });
    await page.route('**/api/network/tags/search*', route => route.fulfill({ json: [] }));

    await page.goto('/network/search?q=a');
    await expect(page.locator('[data-search-short]')).toBeVisible();

    await page.goto('/network/search?q=java&tab=members');
    await expect(page.locator('[data-search-member-filters]')).toBeVisible();
    await page.locator('[data-filter-remote]').click();
    await expect(page.locator('[data-search-more-members]')).toBeVisible();
    await page.locator('[data-search-more-members]').click();
    await expect.poll(() => memberPageRequested).toBe(1);
    await expect(page.locator('[data-search-result-member="leo_b"]')).toBeVisible();

    await page.locator('[data-search-tab="posts"]').click();
    await expect(page.locator('[data-search-more-posts]')).toBeVisible();
    await page.locator('[data-search-more-posts]').click();
    await expect.poll(() => postPageRequested).toBe(1);

    await page.locator('[data-search-tab="tags"]').click();
    await expect(page.locator('[data-search-tab-none]')).toBeVisible();
  });

  test('11. Cashflow Forecast: starting balance refresh and what-if draw, bench & planned large expense simulation', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const requestedBalances: string[] = [];
    let simPayload: Record<string, unknown> | null = null;

    await page.route('**/api/finance/cashflow/simulate', async route => {
      simPayload = route.request().postDataJSON() as Record<string, unknown>;
      await route.fulfill({
        json: {
          baseline: buildForecast(30000),
          simulated: buildForecast(22000),
          endBalanceDelta: -8000,
          runwayDeltaMonths: -2
        }
      });
    });
    await page.route('**/api/finance/cashflow?*', async route => {
      const bal = new URL(route.request().url()).searchParams.get('startingBalance') ?? '0';
      requestedBalances.push(bal);
      await route.fulfill({ json: buildForecast(Number(bal) || 15000) });
    });

    await page.goto('/cashflow');
    await expect(page.locator('[data-cashflow-kpis]')).toBeVisible();

    await page.locator('[data-cashflow-balance]').fill('30000');
    await page.locator('[data-cashflow-refresh]').click();
    await expect.poll(() => requestedBalances.includes('30000')).toBe(true);

    const whatIf = page.locator('[data-cashflow-whatif]');
    await whatIf.locator('[data-cashflow-draw]').fill('4500');
    await whatIf.locator('[data-cashflow-bench]').fill('4');
    await whatIf.locator('input[step="500"]').fill('6000');
    await expect(whatIf.locator('[data-cashflow-expense-month]')).toBeVisible();
    await whatIf.locator('[data-cashflow-expense-month]').click();
    await page.locator('mat-option').nth(2).click();

    await whatIf.locator('[data-cashflow-run-sim]').click();
    await expect.poll(() => simPayload?.['monthlyRemunerationDraw']).toBe(4500);
    expect(simPayload?.['benchWeeks']).toBe(4);
    expect(simPayload?.['plannedLargeExpense']).toBe(6000);
    await expect(page.locator('[data-cashflow-sim-delta]')).toBeVisible();
    await expect(page.locator('[data-cashflow-sim-delta]')).toContainText('8');
  });

  test('12. Project Detail: CV Version side-by-side diff compare dialog and identical-version state', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const v1 = {
      id: 801,
      label: 'Backend Focus',
      language: 'EN',
      createdAt: '2027-01-01T10:00:00Z',
      wording: { headline: 'Senior Java Engineer' },
      changes: []
    };
    const v2 = {
      id: 802,
      label: 'Cloud Architect Focus',
      language: 'EN',
      createdAt: '2027-01-02T10:00:00Z',
      wording: { headline: 'Principal Cloud & Java Architect' },
      changes: []
    };
    const review1 = {
      headline: { before: 'Java Dev', after: 'Senior Java Engineer' },
      summary: { before: 'Summary', after: 'Focused on backend microservices.' },
      skills: ['Java', 'Spring'],
      missions: [],
      positions: []
    };
    const review2 = {
      headline: { before: 'Java Dev', after: 'Principal Cloud & Java Architect' },
      summary: { before: 'Summary', after: 'Focused on backend microservices.' },
      skills: ['Java', 'Spring', 'Kubernetes'],
      missions: [],
      positions: []
    };

    await page.route('**/api/projects/42/cv-versions', route => route.fulfill({ json: [v2, v1] }));
    await page.route('**/api/projects/42/cv-versions/801/review', route => route.fulfill({ json: review1 }));
    await page.route('**/api/projects/42/cv-versions/802/review', route => route.fulfill({ json: review2 }));
    await page.route('**/api/cv-shares*', route => route.fulfill({ json: [] }));

    await page.goto('/projects/42');
    await expect(page.locator('[data-cv-versions]')).toBeVisible();
    await page.locator('[data-cv-version-menu="802"]').click();
    await page.locator('[data-cv-version-compare]').click();

    await expect(page.locator('[data-cv-compare-row="headline"]')).toBeVisible();
    await expect(page.locator('[data-cv-compare-row="skills"]')).toBeVisible();
    await expect(page.locator('[data-cv-compare-unchanged]')).toBeVisible();

    // Select the same version on right as left to verify identical-version message
    await page.locator('[data-cv-compare-right]').click();
    await page.locator('mat-option').filter({ hasText: 'Backend Focus' }).click();
    await expect(page.locator('mat-option')).toHaveCount(0);
    await expect(page.locator('[data-cv-compare-same]')).toBeVisible();

    // Switch back to Cloud Architect Focus to verify diff rows return
    await page.locator('[data-cv-compare-right]').click();
    await page.locator('mat-option').filter({ hasText: 'Cloud Architect Focus' }).click();
    await expect(page.locator('[data-cv-compare-row="headline"]')).toBeVisible();
  });
});
