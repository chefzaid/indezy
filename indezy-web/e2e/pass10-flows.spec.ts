import { expect, test } from './fixtures';
import { emptyDashboardStats, mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';

test.describe('Pass 10 extended end-to-end flows', () => {
  test('PostingDossierDialog tailors a CV to a pasted job posting via AI', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/users/cv-profiles', route => route.fulfill({ json: [] }));
    await page.route('**/api/users/cv-file', route => route.fulfill({ status: 404, body: '' }));
    let postingPayload: Record<string, unknown> | null = null;
    await page.route(/\/api\/ai\/dossier\/posting\/review(\?|$)/, async route => {
      postingPayload = route.request().postDataJSON() as Record<string, unknown>;
      await route.fulfill({
        json: {
          headline: { before: 'Java Developer', after: 'Principal Kafka & Spring Architect' },
          summary: { before: 'Backend dev', after: '10 years architecting high-throughput Kafka systems.' },
          skills: { before: ['Java'], after: ['Java 25', 'Kafka', 'Spring Boot'] },
          missions: [],
          positions: []
        }
      });
    });

    await page.goto('/profile');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-dossier="profile"]').click();
    await page.locator('[data-dossier-posting]').click();

    await expect(page.locator('[data-posting-dossier-text]')).toBeVisible();
    await page.locator('[data-posting-dossier-text]').fill('Seeking Principal Kafka & Spring Boot Architect for FinTech platform in Paris.');
    await page.locator('[data-posting-dossier-make]').click();

    await expect.poll(() => postingPayload).not.toBeNull();
    expect(String(postingPayload!['text'])).toContain('Principal Kafka');
  });

  test('MissionLogCard logs a weekly entry and runs AI synthesis on a WON project', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const entries: Record<string, unknown>[] = [];
    let synthesized = false;
    await page.route('**/api/projects/1', route => route.fulfill({
      json: {
        id: 1, role: 'Staff Java Engineer', dailyRate: 750, status: 'WON',
        clientId: 3, clientName: 'Acme', freelanceId: 1, startDate: '2026-01-05', techStack: 'Java, Angular', version: 1
      }
    }));
    await page.route('**/api/projects/1/mission-log', async route => {
      if (route.request().method() === 'POST') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        const created = { id: 10, projectId: 1, weekStart: body['weekStart'], summary: body['summary'], impactTags: ['perf'], includeInCra: true };
        entries.unshift(created);
        await route.fulfill({ status: 201, json: created });
      } else {
        await route.fulfill({ json: entries });
      }
    });
    await page.route('**/api/projects/1/mission-log/synthesize', async route => {
      synthesized = true;
      await route.fulfill({
        json: {
          bullets: ['Cut p99 API latency by 42% via connection pool tuning', 'Delivered zero-downtime PostgreSQL upgrade'],
          renewalPitch: 'Strong momentum for Q2 architecture phase.'
        }
      });
    });

    await page.goto('/projects/1');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-mission-log-card]')).toBeVisible();
    await page.locator('[data-ml-summary]').fill('Reduced p99 latency by 42% and led zero-downtime PostgreSQL upgrade.');
    await page.locator('[data-ml-add]').click();
    await expect(page.locator('[data-ml-synthesize]')).toBeVisible();

    await page.locator('[data-ml-synthesize]').click();
    await expect.poll(() => synthesized).toBe(true);
    await expect(page.locator('[data-ml-synthesis-box]')).toContainText('Cut p99 API latency by 42%');
    await expect(page.locator('[data-ml-synthesis-box]')).toContainText('Strong momentum for Q2');
  });

  test('Simulators AI Fiscal Review evaluates a saved scenario and displays recommendations', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const scenario = {
      id: 44,
      name: 'SASU 2026 Baseline',
      description: 'Compare SASU vs EURL',
      taxYear: 2026,
      favorite: true,
      version: 1,
      updatedAt: '2026-12-01T10:00:00',
      input: {
        taxYear: 2026, status: 'SASU_IS', tjm: 700, billedDays: 210, forfaitRevenue: 0,
        activityYear: 1, taxZone: 'STANDARD', acreEligible: false, vatOptIn: true,
        expenses: { accountant: 2400, bankAndInsurance: 600, cfe: 800, saasAndHardware: 1500, travelAndMeals: 1200, otherDeductible: 0, kmPerYear: 0, vehicleHorsepower: 5, vehicleElectric: false },
        remuneration: { salaryGrossAnnual: 36000, dividendsAnnual: 20000, accidentWorkRate: 1.0, hasEmployee: false, employeeAnnualGross: 0, areDailyAmount: 0, areRemainingDays: 0 },
        household: { married: false, children: 0, otherTaxableIncome: 0 },
        optimizations: { peeAnnual: 0, perAnnual: 0, madelinAnnual: 0, mealVouchersEnabled: false, cesuAnnual: 0, holidayVouchersAnnual: 0, mayCseEnabled: false, mayBudgetAnnual: 0, companyCarEnabled: false, homeOfficePercent: 0 }
      }
    };
    let aiReviewCalled = false;
    await page.route('**/api/simulators/compare', route => route.fulfill({ json: { results: [], bestByCash: 'SASU_IS', bestByWealth: 'SASU_IS' } }));
    await page.route('**/api/simulators/scenarios', route => route.fulfill({ json: [scenario] }));
    await page.route('**/api/simulators/scenarios/44/ai-review', async route => {
      aiReviewCalled = true;
      await route.fulfill({
        json: {
          summary: 'Switching to EURL IS increases net immediate cash by 6,400 €/year.',
          traps: ['Higher SASU employer charges'],
          cpaQuestions: ['Confirm EURL dividend threshold'],
          nextActions: ['Evaluate EURL remuneration split', 'Open PER before Dec 31']
        }
      });
    });

    await page.goto('/simulators?view=scenarios');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-sim-scenarios-list]')).toContainText('SASU 2026 Baseline');
    await page.locator('[data-sim-ai-review]').click();

    await expect.poll(() => aiReviewCalled).toBe(true);
    await expect(page.locator('[data-sim-ai-result]')).toContainText('6,400 €/year');
  });

  test('InvoiceDraftDialog switches to USD currency and fetches ECB exchange rate', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let ecbRequestedUrl = '';
    await page.route('**/api/invoices', route => route.fulfill({ json: [] }));
    await page.route('**/api/users/billing', route => route.fulfill({
      json: { complete: true, legalName: 'Indezy SASU', legalForm: 'SASU', vatExempt: false, vatRate: 20, paymentTermDays: 30, invoicePrefix: 'F' }
    }));
    await page.route(/\/api\/invoices\/exchange-rate(\?|$)/, async route => {
      ecbRequestedUrl = route.request().url();
      await route.fulfill({ json: { currency: 'USD', rateToEur: 0.9234, date: '2026-12-29', source: 'ECB' } });
    });

    await page.goto('/invoices');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-new-invoice]').click();
    await expect(page.locator('[data-invoice-currency]')).toBeVisible();

    await page.locator('[data-invoice-currency] mat-select').click();
    await page.locator('mat-option').filter({ hasText: 'US dollar' }).click();
    await expect(page.locator('[data-fetch-ecb-rate]')).toBeVisible();
    await page.locator('[data-fetch-ecb-rate]').click();

    await expect.poll(() => ecbRequestedUrl).toContain('currency=USD');
    await expect(page.locator('[data-exchange-rate] input')).toHaveValue('0.9234');
  });

  test('Network post author moderation toggles comments-closed, reposts-off and views mission takers', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const post: Record<string, unknown> = {
      id: 77,
      author: { handle: 'alice', firstName: 'Alice', lastName: 'Dev', avatar: null, headline: 'Staff Java', stack: ['Java'], city: 'Paris', remote: true, availability: 'AVAILABLE', availabilityDate: null, languages: [], verified: true },
      text: 'Passing on a Staff Java mission in Paris #Java',
      tags: ['java'],
      createdAt: new Date().toISOString(),
      own: true,
      likes: 2,
      liked: false,
      comments: 0,
      commentsClosed: false,
      edited: false,
      bookmarked: false,
      repostOf: null,
      reposts: 0,
      repostsOff: false,
      kind: 'MISSION',
      details: { role: 'Staff Java Engineer', rateMin: 700, rateMax: 800, city: 'Paris', remoteDays: 3, start: null, client: 'FinTech', stack: ['Java'] },
      answerCommentId: null,
      poll: null,
      taken: { count: 2, mine: false },
      reactions: [],
      myReaction: null,
      preview: null,
      version: 1
    };
    let closedCalled = false;
    let repostsOffCalled = false;
    let takersCalled = false;

    await page.route('**/api/network/posts/77', route => route.fulfill({ json: post }));
    await page.route('**/api/network/posts/77/comments', route => route.fulfill({ json: [] }));
    await page.route(/\/api\/network\/posts\/77\/comments-closed(\?|$)/, async route => {
      closedCalled = true;
      post['commentsClosed'] = true;
      post['version'] = Number(post['version']) + 1;
      await route.fulfill({ status: 204, body: '' });
    });
    await page.route(/\/api\/network\/posts\/77\/reposts-off(\?|$)/, async route => {
      repostsOffCalled = true;
      post['repostsOff'] = true;
      post['version'] = Number(post['version']) + 1;
      await route.fulfill({ json: post });
    });
    await page.route('**/api/network/posts/77/takers', async route => {
      takersCalled = true;
      await route.fulfill({
        json: [{ handle: 'bob_dev', firstName: 'Bob', lastName: 'Martin', avatar: null, headline: 'Java Lead', stack: ['Java'], city: 'Lyon', remote: true, availability: null, availabilityDate: null, languages: [], verified: false }]
      });
    });

    await page.goto('/network/posts/77');
    await page.waitForLoadState('networkidle');

    // View mission takers
    await page.locator('[data-mission-takers]').click();
    await expect.poll(() => takersCalled).toBe(true);
    await expect(page.locator('[data-mission-takers-list]')).toContainText('Bob Martin');

    // Toggle reposts off & close comments via author menu
    await page.locator('[data-post-actions]').click();
    await page.locator('[data-post-reposts-off]').click();
    await expect.poll(() => repostsOffCalled).toBe(true);

    await page.locator('[data-post-actions]').click();
    await page.locator('[data-post-close-comments]').click();
    await expect.poll(() => closedCalled).toBe(true);
  });

  test('CV Profiles run AI twin translation and archive/restore lifecycle', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const profiles: Record<string, unknown>[] = [
      { id: 5, name: 'Architecte Java', isDefault: true, language: 'FR', headline: 'Architecte', summary: 'Expert Java', skills: ['Java'], missions: null, positions: null, updatedAt: '2026-12-01T10:00:00', twinId: null, archived: false, style: 'CLASSIC', accent: null, photo: false, changes: [], version: 1 }
    ];
    let translated = false;
    let archivedCalls = 0;
    await page.route('**/api/users/cv-profiles', route => route.fulfill({ json: profiles }));
    await page.route('**/api/users/cv-profiles/5/translate', async route => {
      translated = true;
      const twin = { id: 6, name: 'Architecte Java (EN)', isDefault: false, language: 'EN', headline: 'Architect', summary: 'Java Expert', skills: ['Java'], missions: null, positions: null, updatedAt: '2026-12-30T10:00:00', twinId: 5, archived: false, style: 'CLASSIC', accent: null, photo: false, changes: [], version: 1 };
      profiles[0]['twinId'] = 6;
      profiles.push(twin);
      await route.fulfill({ json: twin });
    });
    await page.route(/\/api\/users\/cv-profiles\/6\/archived(\?|$)/, async route => {
      archivedCalls++;
      const body = route.request().postDataJSON() as Record<string, unknown>;
      profiles[1]['archived'] = Boolean(body['archived']);
      await route.fulfill({ json: profiles[1] });
    });

    await page.goto('/profile');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-cv-profile-menu="5"]').click();
    await page.locator('[data-cv-profile-translate]').click();
    await expect.poll(() => translated).toBe(true);
    await expect(page.locator('[data-cv-profile-menu="6"]')).toBeVisible();

    // Archive twin then restore it
    await page.locator('[data-cv-profile-menu="6"]').click();
    await page.locator('[data-cv-profile-archive]').click();
    await expect.poll(() => archivedCalls).toBe(1);
    await page.locator('[data-cv-profiles-archived-toggle]').click();
    await expect(page.locator('[data-cv-profile-restore="6"]')).toBeVisible();
    await page.locator('[data-cv-profile-restore="6"]').click();
    await expect.poll(() => archivedCalls).toBe(2);
    await expect(page.locator('[data-cv-profile-menu="6"]')).toBeVisible();
  });

  test('Calendar rotates live .ics feed token after confirmation and downloads calendar .ics', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let renewed = false;
    let exported = false;
    await page.route('**/api/calendar/feed-token/renew', async route => {
      renewed = true;
      await route.fulfill({ json: { token: 'new-secret-feed-token' } });
    });
    await page.route('**/api/calendar/export.ics', async route => {
      exported = true;
      await route.fulfill({ contentType: 'text/calendar', body: 'BEGIN:VCALENDAR\r\nVERSION:2.0\r\nEND:VCALENDAR\r\n' });
    });

    await page.goto('/calendar');
    await page.waitForLoadState('networkidle');

    // Renew feed token requires confirmation dialog (Batch CN safety guard)
    await page.locator('[data-calendar-ics-menu]').click();
    await page.locator('[data-calendar-renew-feed]').click();
    await expect(page.locator('mat-dialog-container')).toBeVisible();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => renewed).toBe(true);

    // Download .ics export
    await page.locator('[data-calendar-ics-menu]').click();
    await page.locator('[data-calendar-export-ics]').click();
    await expect.poll(() => exported).toBe(true);
  });

  test('Billing assets uploads and removes Quote Terms PDF', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let uploaded = false;
    let removed = false;
    await page.route('**/api/users/billing', route => route.fulfill({
      json: {
        complete: true,
        legalName: 'Indezy SASU',
        legalForm: 'SASU',
        vatExempt: false,
        vatRate: 20,
        paymentTermDays: 30,
        invoicePrefix: 'F',
        quoteTermsFileId: uploaded && !removed ? 88 : null,
        version: removed ? 4 : uploaded ? 3 : 2
      }
    }));
    await page.route('**/api/users/billing/quote-terms-file*', async route => {
      if (route.request().method() === 'POST') {
        uploaded = true;
        await route.fulfill({ json: { complete: true, legalName: 'Indezy SASU', legalForm: 'SASU', vatExempt: false, vatRate: 20, paymentTermDays: 30, invoicePrefix: 'F', quoteTermsFileId: 88, version: 3 } });
      } else if (route.request().method() === 'DELETE') {
        removed = true;
        await route.fulfill({ json: { complete: true, legalName: 'Indezy SASU', legalForm: 'SASU', vatExempt: false, vatRate: 20, paymentTermDays: 30, invoicePrefix: 'F', quoteTermsFileId: null, version: 4 } });
      } else {
        await route.fulfill({ status: 404, body: '' });
      }
    });

    await page.goto('/profile?tab=billing');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-billing-terms-file]')).toBeVisible();

    await page.locator('[data-billing-terms-file-input]').setInputFiles({
      name: 'cgv.pdf',
      mimeType: 'application/pdf',
      buffer: Buffer.from('%PDF-1.4\n%%EOF\n')
    });
    await expect.poll(() => uploaded).toBe(true);
    await expect(page.locator('[data-billing-terms-file-remove]')).toBeVisible();

    await page.locator('[data-billing-terms-file-remove]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => removed).toBe(true);
  });

  test('AvailabilityEmails schedules non-responder follow-up reminders alongside outreach', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let remindersPayload: Record<string, unknown> | null = null;
    await page.route(/\/api\/projects\/stats\/dashboard\/1/, route => route.fulfill({
      json: {
        ...emptyDashboardStats,
        totalProjects: 3,
        benchPlan: {
          projectId: 42, role: 'Java developer', endDate: '2027-01-04', weeksLeft: 7,
          activeOpportunities: 2, advancedOpportunities: 1, addedThisWeek: 1, daysSinceLastAdded: 9, weeklyGoal: 3
        }
      }
    }));
    await page.route('**/api/ai/availability**', route => route.fulfill({
      json: { linkedin: 'Available from February.', network: 'Free on 1 February.', availableFrom: '2027-02-01' }
    }));
    await page.route('**/api/contacts/emails/availability-recipients', route => route.fulfill({
      json: [{ id: 101, firstName: 'Claire', name: 'Claire Dupont', email: 'claire@esn.example', company: 'Alpha ESN', answers: 1, lastContactedOn: '2026-08-01', postings: 1, mission: 'Java', silentCampaigns: 0, campaignOpportunities: 0 }]
    }));
    await page.route('**/api/contacts/emails/campaigns', async route => {
      if (route.request().method() === 'POST') {
        await route.fulfill({ status: 201, json: { id: 9, name: 'Available soon', startedAt: '2026-12-30T10:00:00', sent: 1, waiting: 0, answered: 0, opportunities: 0, won: 0 } });
      } else {
        await route.fulfill({ json: [] });
      }
    });
    await page.route('**/api/contacts/101/emails', route => route.fulfill({ status: 201, json: { id: 501, channel: 'EMAIL', direction: 'OUTGOING' } }));
    await page.route('**/api/contacts/emails/reminders', async route => {
      remindersPayload = route.request().postDataJSON() as Record<string, unknown>;
      await route.fulfill({ status: 201, json: [{ id: 701, contactId: 101, name: 'Claire Dupont', company: 'Alpha ESN', subject: 'Follow-up', sendAt: '2027-01-06T09:00:00Z' }] });
    });

    await page.goto('/dashboard');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-bench-announce]').click();
    const dialog = page.getByRole('dialog');
    await dialog.locator('[data-ai-availability-write]').click();
    await dialog.locator('[data-availability-emails] > summary').click();
    await dialog.locator('[data-availability-recipient="101"] input').check();
    await expect(dialog.locator('[data-availability-emails-remind]')).toBeVisible();
    await dialog.locator('[data-availability-emails-remind] input').check();
    await expect(dialog.locator('[data-availability-emails-reminder-body]')).toBeVisible();
    await dialog.locator('[data-availability-emails-send]').click();

    await expect.poll(() => remindersPayload).not.toBeNull();
    expect(remindersPayload!['campaignId']).toBe(9);
  });

  test('ClientReviews displays contextual review nudge and opens review form', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/clients/3', route => route.fulfill({
      json: { id: 3, companyName: 'Acme Corp', isFinal: true, city: 'Paris', freelanceId: 1, version: 1 }
    }));
    await page.route(/\/api\/network\/reviews\/client\/3(\?|$)/, route => route.fulfill({
      json: {
        companyName: 'Acme Corp', kind: 'CLIENT', count: 0, paymentAverage: null, processAverage: null, rateAverage: null,
        reviews: [], mine: null, canReview: true, canReviewInterview: false, mineInterview: null
      }
    }));

    await page.goto('/clients/3');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-review-nudge]')).toBeVisible();
    await page.locator('[data-nudge-write]').click();
    await expect(page.locator('[data-review-form]')).toBeVisible();
  });

  test('Profile cross-tab Public Page save refreshes @Version so Personal Info saves without 409', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let serverVersion = 1;
    let putStatus = 0;
    await page.route('**/api/users/profile', async route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        if (body['version'] !== serverVersion) {
          putStatus = 409;
          await route.fulfill({ status: 409, json: { message: 'Version mismatch' } });
          return;
        }
        serverVersion++;
        putStatus = 200;
        await route.fulfill({ json: { id: 1, firstName: body['firstName'], lastName: body['lastName'], email: 'alice@example.com', version: serverVersion } });
      } else {
        await route.fulfill({ json: { id: 1, firstName: 'Alice', lastName: 'Martin', email: 'alice@example.com', city: 'Paris', version: serverVersion } });
      }
    });
    await page.route('**/api/users/public-profile', async route => {
      if (route.request().method() === 'PUT') {
        serverVersion++;
        const body = route.request().postDataJSON() as Record<string, unknown>;
        await route.fulfill({ json: { enabled: body['enabled'], slug: body['slug'], cvProfileId: null, useKeptCv: false } });
      } else {
        await route.fulfill({ json: { enabled: false, slug: 'alice-martin', cvProfileId: null, useKeptCv: false } });
      }
    });

    await page.goto('/profile');
    await page.waitForLoadState('networkidle');

    // Mutate User row from Public Profile tab
    await page.getByRole('tab', { name: /Public profile/i }).click();
    await expect(page.locator('[data-public-save]')).toBeVisible();
    await page.locator('[data-public-save]').click();
    await expect.poll(() => serverVersion).toBe(2);

    // Return to Personal Info tab and save -> must send version=2 and succeed with 200 (not 409!)
    await page.getByRole('tab', { name: /Personal/i }).click();
    await page.locator('app-profile-personal-info input[formcontrolname="firstName"]').fill('Alicia');
    await page.locator('app-profile-personal-info button[type="submit"]').click();
    await expect.poll(() => putStatus).toBe(200);
    expect(serverVersion).toBe(3);
  });
});
