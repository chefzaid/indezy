import { expect, test } from './fixtures';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';

test.describe('Wave 1–5 end-to-end flows', () => {
  test('Simulators page supports PAS rate, synced rhythm, expenses simulator, crossover, sweep, and 1-click levers', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await page.goto('/simulators');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('h1').first()).toBeVisible();
    await expect(page.locator('mat-spinner')).toHaveCount(0);

    // Social protection scorecard & PAS live badges visible
    await expect(page.locator('[data-sim-protection-scorecard]')).toBeVisible();
    await expect(page.locator('[data-sim-pas-badges]')).toBeVisible();

    // Open Household Tax & PAS panel
    await page.locator('[data-sim-toggle-pas]').click();
    await expect(page.locator('[data-sim-pas-panel]')).toBeVisible();
    await page.locator('[data-sim-pas-rate]').fill('12');

    // Toggle Revenue Crossover Curve
    await page.locator('[data-sim-toggle-crossover]').click();
    await expect(page.locator('[data-sim-crossover-card]')).toBeVisible();

    // Switch to Expenses Simulator tab & run IK vs EV Company Car comparator
    await page.locator('[role="tab"]').nth(1).click();
    await expect(page.locator('[data-sim-tab-expenses]')).toBeVisible();
    await expect(page.locator('[data-sim-expenses-summary]')).toBeVisible();
    await page.locator('[data-sim-compare-vehicle]').click();
    await expect(page.locator('[data-sim-vehicle-result]')).toBeVisible();

    // Switch to Optimization Lab tab -> Sweep Curve + 1-click Recommended Lever
    await page.locator('[role="tab"]').nth(2).click();
    await expect(page.locator('[data-sim-tab-lab]')).toBeVisible();
    await expect(page.locator('[data-sim-sweep-card]')).toBeVisible();
    await expect(page.locator('[data-sim-recommended-levers]')).toBeVisible();
    await page.locator('[data-sim-apply-lever="CESU"]').click();
  });

  test('Cashflow page supports What-If simulation, table/chart toggle, and keyboard-accessible ledger rows', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    const baseline = {
      startingBalance: 15000,
      months: 12,
      netCashNext30d: 8000,
      netCashNext90d: 22000,
      minProjectedBalance: 14000,
      minBalanceMonth: '2026-11',
      runwayMonths: 12,
      taxReserve: { safeToPayYourself: 10000, totalTaxReserve: 5000, netVatReserve: 2000, accruedContributions: 1500, upcomingTaxes90d: 1500 },
      timeline: [
        { month: '2026-11', invoicesIn: 12000, projectedBillingIn: 0, cashIn: 12000, taxOut: 1000, contributionsOut: 1500,
          expensesOut: 500, remunerationOut: 0, netCashflow: 9000, endingBalance: 24000,
          items: [{ expectedOn: '2026-11-15', label: 'Invoice F2026-0001', reference: 'F2026-0001', amount: 12000, inflow: true }] }
      ]
    };
    await page.route('**/api/finance/cashflow/simulate', route => route.fulfill({ json: {
      baseline,
      simulated: { ...baseline, runwayMonths: 10, minProjectedBalance: 10000 },
      endBalanceDelta: -4000,
      runwayDeltaMonths: -2
    } }));
    await page.goto('/cashflow');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-cashflow-safe]')).toBeVisible();
    await expect(page.locator('[data-cashflow-runway]')).toBeVisible();

    // Run What-If simulation
    await page.locator('[data-cashflow-bench]').fill('4');
    await page.locator('[data-cashflow-run-sim]').click();
    await expect(page.locator('[data-cashflow-sim-delta]')).toBeVisible();

    // Expand first ledger row via keyboard
    const firstRow = page.locator('[data-cashflow-ledger] tbody tr.clickable').first();
    await firstRow.focus();
    await page.keyboard.press('Enter');
    await expect(firstRow).toHaveAttribute('aria-expanded', 'true');
  });

  test('Company Reputation Hub searches directory, adds to CRM, watches company, and loads AI consensus brief', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await page.route('**/api/users/capabilities', route => route.fulfill({ json: { admin: false, features: { SOCIAL_NETWORK: true } } }));

    const acme = {
      companyKey: 'siren:552100554', companyName: 'Acme Tech', siren: '552100554', kind: 'CLIENT',
      reviewCount: 4, missionCount: 4, interviewCount: 0, missionOverall: 4.6, paymentAverage: 4.8,
      rateAverage: 4.5, interviewOverall: null, wouldWorkAgainPercent: 100, verifiedBillingCount: 3,
      paymentDays: 28, marginLow: null, marginHigh: null, offerRate: null, negativeSignalCount: 0,
      topRedFlags: [], inMyCrm: false, myClientId: null
    };
    let watched = false;
    await page.route('**/api/network/companies', route => route.fulfill({ json: [acme] }));
    await page.route('**/api/network/companies?*', route => route.fulfill({ json: [acme] }));
    await page.route('**/api/network/companies/leaderboards', route => route.fulfill({ json: {
      fastestPaying: [acme], topRatedClients: [acme], mostTransparentEsns: [], redFlagWatchlist: []
    } }));
    await page.route('**/api/network/companies/watchlist', async route => {
      if (route.request().method() === 'POST') {
        watched = true;
        await route.fulfill({ json: { companyKey: acme.companyKey, companyName: acme.companyName, siren: acme.siren,
          kind: acme.kind, watchedAt: '2026-12-29T10:00:00', summary: acme } });
      } else {
        await route.fulfill({ json: [] });
      }
    });
    await page.route('**/api/network/companies/add-to-crm', route => route.fulfill({ json: {
      clientId: 77, companyName: 'Acme Tech', created: true
    } }));
    await page.route('**/api/network/companies/siren%3A552100554', route => route.fulfill({ json: {
      summary: { ...acme, inMyCrm: true, myClientId: 77 },
      missionAverages: { payment: 4.8, process: 4.5, rate: 4.5, wouldWorkAgainPercent: 100, engineeringCulture: 4.7,
        techStackAutonomy: 4.6, remoteReality: 4.5, renewalFriendliness: 4.5, marginTransparency: null,
        adminSmoothness: null, accountManager: null, contractFairness: null },
      interviewAverages: { processSpeed: null, communication: null, rateTransparency: null, technicalRelevance: null, tagCounts: {} },
      trend: { direction: 'IMPROVING', recentAverage: 4.8, olderAverage: 4.2, recentCount: 2, olderCount: 2 },
      tjmBrackets: [{ bracket: '650-750', count: 5 }],
      reviews: [],
      esnScorecard: null,
      openData: null,
      externalLinks: []
    } }));
    await page.route('**/api/network/companies/siren%3A552100554/ai-summary', route => route.fulfill({ json: {
      eligible: true, aiGenerated: true, reviewCount: 4,
      strengths: ['Fast 28-day payouts'], watchOuts: ['Long procurement'], cdiVsFreelanceTakeaway: null,
      interviewQuestions: ['What is the remote policy?']
    } }));

    await page.goto('/network/companies');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-company-card="siren:552100554"]')).toBeVisible();
    await page.locator('[data-card-add-crm]').first().click();

    await page.goto('/network/companies/siren:552100554');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-profile-trend]')).toBeVisible();
    await expect(page.locator('[data-profile-tjm-brackets]')).toBeVisible();
    await page.locator('[data-watch-company]').click();
    await expect.poll(() => watched).toBe(true);
    await page.locator('[data-generate-brief]').click();
    await expect(page.locator('[data-ai-reputation-brief]')).toContainText('Fast 28-day payouts');
  });

  test('Interview Cheat Sheet renders composite brief, linked CVs, and saves live notes', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    let savedNotes: string | null = null;
    await page.route('**/api/interview-steps/1/notes', async route => {
      const body = route.request().postDataJSON() as { notes: string };
      savedNotes = body.notes;
      await route.fulfill({ json: { id: 1, title: 'Technical interview', date: '2026-11-03T10:00:00', status: 'PLANNED',
        notes: body.notes, checklist: [], version: 1 } });
    });

    await page.goto('/projects/42/interview-prep/1');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-interview-cheat-sheet]')).toBeVisible();
    await expect(page.locator('[data-brief-cvs]')).toContainText('Backend Java');
    const textarea = page.locator('textarea').first();
    await textarea.fill('Great discussion on Kafka partitioning');
    await page.locator('[data-brief-save], button:has-text("Save"), button:has-text("Enregistrer")').first().click();
    await expect.poll(() => savedNotes).toBe('Great discussion on Kafka partitioning');
  });

  test('Public Mission Portal loads sections and submits CRA validation', async ({ page }) => {
    let decided = false;
    await page.route('**/api/public/mission-portal/tok-e2e', route => route.fulfill({ json: {
      label: 'Q4 Portal',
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
    await page.route('**/api/public/mission-portal/tok-e2e/cras/1/decision', async route => {
      decided = true;
      await route.fulfill({ json: { id: 1, year: 2026, month: 11, status: 'VALIDATED', workedDays: 20, validatorName: 'Claire' } });
    });

    await page.goto('/mission-portal/tok-e2e');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-public-mission-portal]')).toContainText('Lead Architect');
    await page.locator('[data-portal-decide-cra]').click();
    await page.locator('input[autocomplete="name"]').fill('Claire');
    await page.locator('button[color="primary"]').last().click();
    await expect.poll(() => decided).toBe(true);
  });

  test('Public TJM Calculator computes forward comparison', async ({ page }) => {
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

    await page.goto('/calculateur-tjm');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-tjm-comparison-table]')).toBeVisible();
  });

  test('Public Factur-X Checker uploads a PDF and renders the compliance report', async ({ page }) => {
    await page.route('**/api/public/tools/facturx-check', route => route.fulfill({ json: {
      overallStatus: 'PASS',
      pdfA3: true,
      hasFacturXml: true,
      detectedProfile: 'EN 16931',
      pageCount: 1,
      extracted: {
        invoiceNumber: 'F2026-0042',
        issueDate: '2026-11-30',
        dueDate: '2026-12-30',
        currency: 'EUR',
        sellerName: 'Swirl SASU',
        sellerSiretOrVat: 'FR12345678901',
        buyerName: 'Acme Corp',
        totalHt: '12000.00',
        totalVat: '2400.00',
        totalTtc: '14400.00'
      },
      checks: [
        { code: 'PDF_A3', status: 'PASS', detail: 'PDF/A-3 XMP metadata present' },
        { code: 'FACTURX_XML', status: 'PASS', detail: 'Embedded Factur-X XML found' }
      ]
    } }));

    await page.goto('/verificateur-facturx');
    await page.waitForLoadState('networkidle');
    await page.locator('input[type="file"]').setInputFiles({
      name: 'invoice.pdf',
      mimeType: 'application/pdf',
      buffer: Buffer.from('%PDF-1.7\n%%EOF')
    });
    await expect(page.locator('[data-facturx-report]')).toBeVisible();
    await expect(page.locator('[data-facturx-report]')).toContainText('F2026-0042');
  });

  test('Client list forwards Glassdoor extension query params to client detail external benchmarks', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await page.goto('/clients?gdRating=4.3&gdRecommend=82&gdCeo=88&gdCount=145&gdUrl=https%3A%2F%2Fwww.glassdoor.fr%2FAvis%2FAcme');
    await page.waitForLoadState('networkidle');
    await expect(page.getByText('Acme').first()).toBeVisible();
    await page.getByText('Acme').first().click();
    await expect(page).toHaveURL(/\/clients\/3\?.*gdRating=4\.3/);
    await expect(page.locator('[data-snapshot-form]')).toBeVisible();
    await expect(page.locator('[data-snapshot-overall]')).toHaveValue('4.3');
  });

  test('Profile Security supports 2FA setup with recovery codes and scoped API token creation', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    let verifiedCode: string | null = null;
    let createdScopes: string[] = [];
    await page.route('**/api/users/security/2fa/enable', route => route.fulfill({ json: {
      secret: 'JBSWY3DPEHPK3PXP',
      otpauthUri: 'otpauth://totp/Indezy:workspace%40example.test?secret=JBSWY3DPEHPK3PXP&issuer=Indezy',
      recoveryCodes: ['ABCD-1234', 'EFGH-5678', 'IJKL-9012', 'MNOP-3456']
    } }));
    await page.route('**/api/users/security/2fa/verify', async route => {
      verifiedCode = (route.request().postDataJSON() as { code: string }).code;
      await route.fulfill({ json: true });
    });
    await page.route('**/api/users/api-tokens', async route => {
      if (route.request().method() === 'POST') {
        const body = route.request().postDataJSON() as { name: string; scopes: string[] };
        createdScopes = body.scopes ?? [];
        await route.fulfill({ status: 201, json: {
          token: { id: 91, name: body.name, tokenStart: 'ind_abc', scopes: createdScopes, createdAt: '2026-12-30T09:00:00Z', lastUsedAt: null, expiresAt: null },
          secret: 'ind_abc_full_secret_token_value'
        } });
      } else {
        await route.fulfill({ json: [] });
      }
    });

    await page.goto('/profile?tab=security');
    await page.waitForLoadState('networkidle');

    // Start 2FA setup -> QR + recovery codes rendered -> verify with 6-digit TOTP
    await page.getByRole('button', { name: /Enable|Activer/ }).first().click();
    await expect(page.locator('[data-two-factor-qr] svg')).toBeVisible();
    await expect(page.locator('[data-two-factor-recovery]')).toContainText('ABCD-1234');
    await page.locator('input[autocomplete="one-time-code"]').fill('123456');
    await page.getByRole('button', { name: /Verify|Vérifier/ }).click();
    await expect.poll(() => verifiedCode).toBe('123456');

    // Create scoped API token (untick "everything" to expose all 10 scopes, then pick EXTENSION)
    const tokenCard = page.locator('[data-api-tokens]');
    await expect(tokenCard).toBeVisible();
    await tokenCard.locator('input[formControlName="name"]').fill('Extension Sync');
    await tokenCard.locator('[data-scope-everything] input[type="checkbox"]').click();
    await expect(tokenCard.locator('[data-scope]')).toHaveCount(10);
    await tokenCard.locator('[data-scope="EXTENSION"] input[type="checkbox"]').click();
    await tokenCard.locator('button[type="submit"]').click();
    await expect(page.locator('[data-token-secret]')).toContainText('ind_abc_full_secret_token_value');
    expect(createdScopes).toContain('EXTENSION');
  });

  test('Profile Account renders Storage Quota usage breakdown and near-limit warning', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await page.route('**/api/users/storage', route => route.fulfill({ json: {
      usedBytes: 440 * 1024 * 1024,
      quotaBytes: 500 * 1024 * 1024,
      percentUsed: 88,
      breakdown: {
        projectAttachments: 250 * 1024 * 1024,
        complianceDocuments: 100 * 1024 * 1024,
        expenseReceipts: 90 * 1024 * 1024,
        profileCv: 0,
        billingDocuments: 0,
        networkFiles: 0,
        supportAttachments: 0
      }
    } }));

    await page.goto('/profile?tab=account');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-profile-storage]')).toBeVisible();
    await expect(page.locator('[data-storage-warning]')).toBeVisible();
    await expect(page.locator('[data-profile-storage]')).toContainText('440.0 MB');
  });

  test('Voice Capture Dialog parses a dictated call note and commits the proposed CRM records', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    let committed = false;
    await page.route('**/api/ai/capture-note', route => route.fulfill({ json: {
      usedAi: false,
      client: { matchedClientId: 3, companyName: 'Acme', city: 'Paris', isFinal: true, candidates: [{ id: 3, label: 'Acme', subtitle: 'Paris' }] },
      contact: { matchedContactId: 2, firstName: 'Claire', lastName: 'Martin', jobTitle: 'CTO', email: 'claire@acme.test', phone: null, candidates: [] },
      project: { enabled: true, matchedProjectId: null, role: 'Lead Java Architect', dailyRate: 720, remoteDaysPerMonth: 12, city: 'Paris', startDate: null, status: 'CONTACT' },
      interaction: { channel: 'PHONE', direction: 'INCOMING', summary: 'Spoke with Claire at Acme for Lead Java Architect at 720 EUR.', nextActionOn: '2026-11-12', nextActionLabel: 'Follow up' }
    } }));
    await page.route('**/api/crm/capture-commit', async route => {
      committed = true;
      await route.fulfill({ json: {
        clientId: 3, clientName: 'Acme', contactId: 2, contactName: 'Claire Martin',
        projectId: 99, projectRole: 'Lead Java Architect', interactionId: 12, nextActionStepId: 15
      } });
    });

    await page.goto('/dashboard');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-voice-capture-open]').click();
    await expect(page.locator('[data-vc-transcript]')).toBeVisible();
    await page.locator('[data-vc-transcript]').fill('Spoke with Claire at Acme for Lead Java Architect at 720 EUR.');
    await page.locator('[data-vc-parse]').click();
    await expect(page.locator('[data-vc-proposal]')).toBeVisible();
    await page.locator('[data-vc-save]').click();
    await expect.poll(() => committed).toBe(true);
  });

  test('Won mission detail renders Wave 4–5 delivery panels (Mission Log, Subcontracting, Client Portal)', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    const wonProject = {
      id: 42, role: 'Senior Java Architect', status: 'WON', pricingKind: 'REGIE', dailyRate: 700,
      startDate: '2026-09-01', durationInMonths: 6, clientId: 3, clientName: 'Acme', freelanceId: 1,
      steps: [], documents: [], contractChecks: [], version: 1
    };
    await page.route(/\/api\/projects\/42$/, route => route.fulfill({ json: wonProject }));
    await page.route('**/api/projects/42/mission-log', async route => {
      if (route.request().method() === 'POST') {
        await route.fulfill({ status: 201, json: { id: 10, projectId: 42, weekStart: '2026-11-02', summary: 'Shipped Kafka consumer', impactTags: ['Performance'], includeInCra: true, version: 0 } });
      } else {
        await route.fulfill({ json: [] });
      }
    });
    await page.route('**/api/projects/42/portal-links', async route => {
      if (route.request().method() === 'POST') {
        await route.fulfill({ status: 201, json: {
          link: { id: 5, label: 'Client Q4 Portal', active: true, showCras: true, showInvoices: true, showCompliancePack: true, showPurchaseOrders: true, allowTestimonial: false, version: 0 },
          token: 'secret-portal-tok-42'
        } });
      } else {
        await route.fulfill({ json: [] });
      }
    });

    await page.goto('/projects/42');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-mission-log-card]')).toBeVisible();
    await page.locator('[data-ml-summary]').fill('Shipped Kafka consumer');
    await page.locator('[data-ml-add]').click();
    await expect(page.locator('[data-mission-log-card]')).toContainText('Shipped Kafka consumer');

    await expect(page.locator('[data-mission-portal-card]')).toBeVisible();
    await page.locator('[data-portal-label]').fill('Client Q4 Portal');
    await page.locator('[data-portal-create]').click();
    await expect(page.locator('[data-portal-revealed-url]')).toContainText('secret-portal-tok-42');
  });

  test('Expenses page supports recurring subscriptions CRUD, monthly confirmation, and forwarded receipt drafts', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    let confirmedRecurringId: number | null = null;
    let confirmedForwardedId: number | null = null;
    const recurringList: unknown[] = [];

    await page.route('**/api/expenses/forwarding-address', route => route.fulfill({ json: {
      address: 'receipts-abc123@inbound.indezy.test', active: true
    } }));
    await page.route('**/api/expenses/forwarded', route => route.fulfill({ json: [
      { id: 501, label: 'Train Lyon-Paris', subject: 'SNCF Receipt', spentOn: '2026-12-15', amountTtc: 89.5, category: 'TRAVEL' }
    ] }));
    await page.route('**/api/expenses/forwarded/501/confirm', async route => {
      confirmedForwardedId = 501;
      await route.fulfill({ json: { id: 901, label: 'Train Lyon-Paris', amountTtc: 89.5, spentOn: '2026-12-15', category: 'TRAVEL' } });
    });
    await page.route('**/api/expenses/recurring', async route => {
      if (route.request().method() === 'POST') {
        const body = route.request().postDataJSON() as { label: string; amountTtc: number; category: string; vatRate: number; frequency: string; dayOfMonth: number };
        const created = { id: 301, ...body, active: true, dueThisMonth: true, lastGeneratedMonth: null };
        recurringList.push(created);
        await route.fulfill({ status: 201, json: created });
      } else {
        await route.fulfill({ json: recurringList });
      }
    });
    await page.route('**/api/expenses/recurring/301/confirm', async route => {
      confirmedRecurringId = 301;
      await route.fulfill({ json: { id: 902, label: 'JetBrains', amountTtc: 29.9, spentOn: '2026-12-01', category: 'SOFTWARE' } });
    });

    await page.goto('/expenses');
    await page.waitForLoadState('networkidle');

    // Confirm forwarded receipt draft
    await expect(page.locator('[data-forwarded-receipts-banner]')).toContainText('Train Lyon-Paris');
    await page.locator('[data-confirm-forwarded]').first().click();
    await expect.poll(() => confirmedForwardedId).toBe(501);

    // Open recurring expenses panel, create a subscription, and confirm this month
    await page.locator('[data-toggle-recurring]').click();
    await page.locator('[data-rec-label]').fill('JetBrains All Products');
    await page.locator('[data-rec-amount]').fill('29.90');
    await page.locator('[data-rec-add]').click();
    await expect(page.locator('[data-recurring-expenses-panel]')).toContainText('JetBrains All Products');
    await page.locator('[data-rec-confirm]').first().click();
    await expect.poll(() => confirmedRecurringId).toBe(301);
  });

  test('Calendar page supports creating and deleting unavailability periods', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    let deletedId: number | null = null;
    await page.route('**/api/calendar/unavailability', async route => {
      if (route.request().method() === 'POST') {
        const body = route.request().postDataJSON() as { startDate: string; endDate: string; kind: string; label: string | null };
        await route.fulfill({ status: 201, json: { id: 401, ...body, workingDays: 5, blockBooking: true, prefillCraAbsence: true } });
      } else {
        await route.fulfill({ json: [] });
      }
    });
    await page.route('**/api/calendar/unavailability/401', async route => {
      deletedId = 401;
      await route.fulfill({ status: 204, body: '' });
    });

    await page.goto('/calendar');
    await page.waitForLoadState('networkidle');
    const panel = page.locator('[data-unavailability-panel]');
    await expect(panel).toBeVisible();
    await panel.locator('input[name="startDate"]').fill('2027-02-01');
    await panel.locator('input[name="endDate"]').fill('2027-02-05');
    await panel.locator('input[name="label"]').fill('Winter ski break');
    await panel.locator('[data-add-unavailability]').click();
    await expect(panel).toContainText('Winter ski break');

    // Delete with confirmation dialog
    await panel.locator('ul.periods-list button[mat-icon-button]').first().click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();
    await expect.poll(() => deletedId).toBe(401);
  });

  test('Prospection Drip Sequences create, enroll, pause, and resume recipients from availability dialog', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    const lostProject = {
      id: 42, role: 'Senior Java Architect', status: 'LOST', dailyRate: 700,
      startDate: '2026-09-01', durationInMonths: 6, clientId: 3, clientName: 'Acme', freelanceId: 1,
      steps: [], documents: [], contractChecks: [], version: 1
    };
    const esnClient = { id: 8, companyName: 'TopESN', city: 'Paris', isFinal: false, totalProjects: 1 };
    const esnContact = { id: 22, firstName: 'Marc', lastName: 'Dupont', email: 'marc@topesn.test', clientId: 8, clientName: 'TopESN' };
    let paused = false;
    let resumed = false;
    let currentSequence: {
      campaignId: number;
      campaignName: string;
      steps: { stepOrder: number; delayBusinessDays: number; subjectTemplate: string; bodyTemplate: string; includeBookingLink: boolean }[];
      recipients: { id: number; contactId: number; contactName: string; companyName: string; status: string; currentStepOrder: number }[];
    } | null = null;
    const createdSequence = {
      campaignId: 701,
      campaignName: 'Q1 ESN Drip',
      steps: [{ stepOrder: 1, delayBusinessDays: 0, subjectTemplate: 'Available Jan', bodyTemplate: 'Hello Marc', includeBookingLink: false }],
      recipients: [{ id: 801, contactId: 22, contactName: 'Marc Dupont', companyName: 'TopESN', status: 'ACTIVE', currentStepOrder: 1 }]
    };

    await page.route(/\/api\/projects\/42$/, route => route.fulfill({ json: lostProject }));
    await page.route(/\/api\/clients\/by-freelance\/1$/, route => route.fulfill({ json: [esnClient] }));
    await page.route(/\/api\/contacts\/by-freelance\/1$/, route => route.fulfill({ json: [esnContact] }));
    await page.route('**/api/contacts/emails/availability-recipients', route => route.fulfill({ json: [
      { id: 22, name: 'Marc Dupont', company: 'TopESN', email: 'marc@topesn.test', related: true }
    ] }));
    await page.route('**/api/prospection-sequences', async route => {
      if (route.request().method() === 'POST') {
        currentSequence = structuredClone(createdSequence);
        await route.fulfill({ status: 201, json: currentSequence });
      } else {
        await route.fulfill({ json: currentSequence ? [currentSequence] : [] });
      }
    });
    await page.route('**/api/prospection-sequences/701/recipients/801/pause', async route => {
      paused = true;
      if (currentSequence) { currentSequence.recipients[0].status = 'PAUSED'; }
      await route.fulfill({ json: { ...createdSequence.recipients[0], status: 'PAUSED' } });
    });
    await page.route('**/api/prospection-sequences/701/recipients/801/resume', async route => {
      resumed = true;
      if (currentSequence) { currentSequence.recipients[0].status = 'ACTIVE'; }
      await route.fulfill({ json: { ...createdSequence.recipients[0], status: 'ACTIVE' } });
    });

    await page.goto('/projects/42');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-project-prospect]').click();
    await expect(page.locator('[data-availability-select-all]')).toBeVisible();
    await page.locator('[data-availability-select-all]').click();
    const seqPanel = page.locator('[data-prospection-sequence-panel]');
    await expect(seqPanel).toBeVisible();
    await seqPanel.locator('summary').click();
    await seqPanel.locator('[data-seq-name]').fill('Q1 ESN Drip');
    await seqPanel.locator('.seq-step input[matInput]').first().fill('Available Jan');
    await seqPanel.locator('.seq-step textarea[matInput]').first().fill('Hello Marc');
    await seqPanel.locator('[data-seq-launch]').click();
    await expect(seqPanel).toContainText('Q1 ESN Drip');

    await seqPanel.locator('[data-seq-pause]').click();
    await expect.poll(() => paused).toBe(true);
    await seqPanel.locator('[data-seq-resume]').click();
    await expect.poll(() => resumed).toBe(true);
  });

  test('Won FORFAIT mission renders Forfait Tracking, Subcontracting, and Transition Playbook panels', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    let draftedInvoice = false;
    let loggedTime = false;
    let updatedTransition = false;
    const forfaitProject = {
      id: 42, role: 'Platform Migration Forfait', status: 'WON', pricingKind: 'FORFAIT', fixedBudget: 30000,
      dailyRate: 750, startDate: '2026-09-01', durationInMonths: 3, clientId: 3, clientName: 'Acme', freelanceId: 1,
      steps: [], documents: [], contractChecks: [], version: 1
    };
    const milestones: unknown[] = [];
    const subcontractors: unknown[] = [];

    await page.route(/\/api\/projects\/42$/, route => route.fulfill({ json: forfaitProject }));
    await page.route('**/api/projects/42/milestones', async route => {
      if (route.request().method() === 'POST') {
        const ms = { id: 601, title: 'Kickoff Deposit', percentage: 30, amountHt: 9000, status: 'PENDING', invoiceId: null, version: 0 };
        milestones.push(ms);
        await route.fulfill({ status: 201, json: ms });
      } else {
        await route.fulfill({ json: { fixedBudget: 30000, invoicedHt: 0, remainingHt: 30000, milestones } });
      }
    });
    await page.route('**/api/projects/42/milestones/601/invoice*', async route => {
      draftedInvoice = true;
      await route.fulfill({ json: { milestone: { id: 601, title: 'Kickoff Deposit', percentage: 30, amountHt: 9000, status: 'INVOICED', invoiceId: 999, version: 1 }, invoice: { id: 999 } } });
    });
    await page.route('**/api/projects/42/time-entries', async route => {
      if (route.request().method() === 'POST') {
        loggedTime = true;
        await route.fulfill({ status: 201, json: { id: 701, workedOn: '2026-12-30', days: 1, note: null } });
      } else {
        await route.fulfill({ json: { fixedBudget: 30000, targetDailyRate: 750, totalLoggedDays: loggedTime ? 1 : 0, effectiveDailyRate: loggedTime ? 30000 : null, health: 'HEALTHY', entries: [] } });
      }
    });
    await page.route('**/api/projects/42/subcontractors', async route => {
      if (route.request().method() === 'POST') {
        const partner = { id: 801, partnerName: 'DevOps Partner SAS', role: 'SRE', dailyCostHt: 500, totalDays: 0, totalCostHt: 0, entries: [] };
        subcontractors.push(partner);
        await route.fulfill({ status: 201, json: partner });
      } else {
        await route.fulfill({ json: { grossRevenueHt: 30000, totalSubcontractedCostHt: subcontractors.length ? 2500 : 0, netMarginHt: 27500, netMarginPct: 91.7, subcontractors } });
      }
    });
    await page.route('**/api/projects/42/transition-plan', async route => {
      if (route.request().method() === 'PUT') {
        updatedTransition = true;
        await route.fulfill({ json: { projectId: 42, triggered: true, dismissed: false, daysRemaining: 25, poConsumptionPct: 85,
          stepRenewalDone: true, stepMissionLogDone: false, stepOutreachDone: false, stepAvailabilityDone: false, stepAlertsDone: false,
          scheduledAvailabilityFlipDate: null, version: 1 } });
      } else {
        await route.fulfill({ json: { projectId: 42, triggered: true, dismissed: false, daysRemaining: 25, poConsumptionPct: 85,
          stepRenewalDone: false, stepMissionLogDone: false, stepOutreachDone: false, stepAvailabilityDone: false, stepAlertsDone: false,
          scheduledAvailabilityFlipDate: null, version: 0 } });
      }
    });

    await page.goto('/projects/42');
    await page.waitForLoadState('networkidle');

    // Forfait milestone + draft invoice + quick log time
    const forfaitCard = page.locator('[data-forfait-tracking-card]');
    await expect(forfaitCard).toBeVisible();
    await forfaitCard.locator('[data-ft-ms-title]').fill('Kickoff Deposit');
    await forfaitCard.locator('[data-ft-ms-add]').click();
    await expect(forfaitCard).toContainText('Kickoff Deposit');
    await forfaitCard.locator('[data-ft-draft-invoice]').click();
    await expect.poll(() => draftedInvoice).toBe(true);
    await forfaitCard.locator('[data-ft-log-full]').click();
    await expect.poll(() => loggedTime).toBe(true);

    // Subcontracting partner add
    const subCard = page.locator('[data-subcontracting-card]');
    await expect(subCard).toBeVisible();
    await subCard.locator('[data-sub-partner]').fill('DevOps Partner SAS');
    await subCard.locator('[data-sub-add]').click();
    await expect(subCard).toContainText('DevOps Partner SAS');

    // Transition playbook checklist toggle
    const transCard = page.locator('[data-transition-playbook-card]');
    await expect(transCard).toBeVisible();
    await transCard.locator('mat-checkbox input[type="checkbox"]').first().click();
    await expect.poll(() => updatedTransition).toBe(true);
  });

  test('Login handles 2FA challenge (TOTP/recovery code) and Account-on-Hold restore flow', async ({ page }) => {
    await mockWorkspaceData(page, 'en');
    await page.route('**/api/auth/sso', route => route.fulfill({ status: 401, json: { message: 'No SSO' } }));
    const jwtPayload = Buffer.from(JSON.stringify({ exp: Math.floor(Date.now() / 1000) + 3600 })).toString('base64');
    const loginPayload = {
      token: `header.${jwtPayload}.browser-test`,
      user: { id: 1, accountId: 1, email: 'workspace@example.test', firstName: 'Workspace', lastName: 'Test' }
    };

    // 1) 2FA challenge flow
    let loginAttempts = 0;
    await page.route('**/api/auth/login', async route => {
      loginAttempts++;
      const body = route.request().postDataJSON() as { totpCode?: string; restore?: boolean };
      if (!body.totpCode) {
        await route.fulfill({ status: 401, json: { twoFactorRequired: true, message: 'Two-factor code required' } });
      } else {
        await route.fulfill({ json: loginPayload });
      }
    });

    await page.goto('/login');
    await page.waitForLoadState('networkidle');
    await page.locator('input[formControlName="email"]').fill('workspace@example.test');
    await page.locator('input[formControlName="password"]').fill('ValidPass123!');
    await page.locator('button[type="submit"]').click();
    await expect(page.locator('input[autocomplete="one-time-code"]')).toBeVisible();
    await page.locator('input[autocomplete="one-time-code"]').fill('ABCD-1234');
    await page.locator('button[type="submit"]').click();
    await expect(page).toHaveURL(/\/dashboard/);
    expect(loginAttempts).toBe(2);

    // 2) Account-on-Hold restore flow
    await page.evaluate(() => localStorage.clear());
    let restoredFlag = false;
    await page.unroute('**/api/auth/login');
    await page.route('**/api/auth/login', async route => {
      const body = route.request().postDataJSON() as { restore?: boolean };
      if (!body.restore) {
        await route.fulfill({ status: 409, json: { accountOnHold: true, purgeOn: '2027-01-29' } });
      } else {
        restoredFlag = true;
        await route.fulfill({ json: loginPayload });
      }
    });

    await page.goto('/login');
    await page.waitForLoadState('networkidle');
    await page.locator('input[formControlName="email"]').fill('workspace@example.test');
    await page.locator('input[formControlName="password"]').fill('ValidPass123!');
    await page.locator('button[type="submit"]').click();
    await expect(page.locator('[data-account-on-hold]')).toBeVisible();
    await page.locator('[data-restore-account]').click();
    await expect.poll(() => restoredFlag).toBe(true);
    await expect(page).toHaveURL(/\/dashboard/);
  });

  test('Storage quota 413 upload rejection surfaces clear user error toast', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await page.route('**/api/projects/42/attachments', async route => {
      if (route.request().method() === 'POST') {
        await route.fulfill({ status: 413, json: { status: 413, error: 'Content Too Large', message: 'Storage quota exceeded' } });
      } else {
        await route.fulfill({ json: [] });
      }
    });

    await page.goto('/projects/42');
    await page.waitForLoadState('networkidle');
    await page.locator('input[type="file"]').first().setInputFiles({
      name: 'huge-spec.pdf',
      mimeType: 'application/pdf',
      buffer: Buffer.from('%PDF-1.7\n%%EOF')
    });
    await expect(page.locator('simple-snack-bar, .mat-mdc-snack-bar-label').first()).toBeVisible();
  });

  test('Simulators Tabs 4–7 support Holding/SCI, Reverse TJM / ARE-ARCE / Staff ROI, Multi-Year, and Saved Scenarios', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await page.route('**/api/simulators/holding', route => route.fulfill({ json: {
      upstreamDividend: 45000, holdingQpfcTax: 338, netCashInHolding: 44662, holdingTaxDeferralGain: 13162, breakEvenSurplus: 15000, sci10YrEquity: 180000
    } }));
    await page.route('**/api/simulators/reverse', route => route.fulfill({ json: {
      targetNetMonthly: 6000,
      byStatus: [{ status: 'SASU_IS', requiredTjm: 620, requiredAnnualCaHt: 130200, effectiveRetentionPercent: 55.3 }]
    } }));
    await page.route('**/api/simulators/are-arce', route => route.fulfill({ json: {
      recommended: 'MAINTIEN_ARE', maintienTotalWealth: 112000, maintienAreReceived: 32000, maintienCorporateRetained: 80000,
      arceTotalWealth: 98000, arceGrossCapital: 19200, arceReliquatRights: 12800
    } }));
    await page.route('**/api/simulators/staff-roi', route => route.fulfill({ json: {
      netPositive: true, netFinancialImpact: 2450, employeeTotalEmployerCost: 6500, unlockedPerksAndSavings: 6200, unlockedTaxSavings: 2750
    } }));
    await page.route('**/api/simulators/project', route => route.fulfill({ json: {
      cumulativeCash: 240000, cumulativePerksAndSavings: 12000, cumulativeRetained: 18000, cumulativeTotalWealth: 270000,
      totalRetirementQuarters: 12, alerts: [],
      years: [{ calendarYear: 2026, status: 'MICRO_BNC', annualRevenueHt: 136500, netImmediateCash: 84000, perksAndSavings: 0, retainedCash: 0, totalWealthYear: 84000, cumulativeWealth: 84000, retirementQuarters: 4 }]
    } }));
    const scenarios: unknown[] = [];
    await page.route('**/api/simulators/scenarios', async route => {
      if (route.request().method() === 'POST') {
        const body = route.request().postDataJSON() as { name: string };
        const saved = {
          id: 55, name: body.name, description: null, favorite: false, taxYear: 2026,
          input: { status: 'SASU_IS', tjm: 650, billedDays: 210 },
          updatedAt: '2026-12-30T10:00:00Z'
        };
        scenarios.push(saved);
        await route.fulfill({ status: 201, json: saved });
      } else {
        await route.fulfill({ json: scenarios });
      }
    });

    await page.goto('/simulators');
    await page.waitForLoadState('networkidle');

    // Tab 4: Holding & SCI
    await page.locator('[role="tab"]').nth(3).click();
    await expect(page.locator('[data-sim-tab-holding]')).toBeVisible();
    await page.locator('[data-sim-run-holding]').click();
    await expect(page.locator('[data-sim-tab-holding]')).toContainText('44');

    // Tab 5: Reverse TJM, ARE/ARCE & Staff ROI
    await page.locator('[role="tab"]').nth(4).click();
    await expect(page.locator('[data-sim-tab-reverse]')).toBeVisible();
    await page.locator('[data-sim-run-reverse]').click();
    await expect(page.locator('[data-sim-tab-reverse]')).toContainText('620');
    await page.locator('[data-sim-run-are]').click();
    await expect(page.locator('[data-sim-are-result]')).toContainText('Maintien ARE');
    await page.locator('[data-sim-run-staff]').click();
    await expect(page.locator('[data-sim-staff-result]')).toBeVisible();

    // Tab 6: Multi-Year Trajectory
    await page.locator('[role="tab"]').nth(5).click();
    await expect(page.locator('[data-sim-tab-projection]')).toBeVisible();
    await page.locator('[data-sim-run-projection]').click();
    await expect(page.locator('[data-sim-projection-table]')).toContainText('2026');

    // Tab 7: Saved Scenarios
    await page.locator('[role="tab"]').nth(6).click();
    await expect(page.locator('[data-sim-tab-scenarios]')).toBeVisible();
    await page.locator('[data-sim-scenario-name]').fill('2026 SASU Plan');
    await page.locator('[data-sim-save-scenario]').click();
    await expect(page.locator('[data-sim-scenarios-list]')).toContainText('2026 SASU Plan');
  });

  test('Admin Support tab lists requests and submits a reply-and-close decision', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    let answeredPayload: { answer?: string; close?: boolean } | null = null;
    const entry = {
      email: 'alice@example.test',
      userId: 5,
      request: {
        id: 11, kind: 'BUG', status: 'OPEN', subject: 'Invoice PDF margin issue',
        description: 'Footer overlaps slightly on page 2.', context: null, attachments: [], messages: [],
        answer: null, createdAt: '2026-12-29T11:00:00Z'
      }
    };

    await page.route('**/api/users/capabilities', route => route.fulfill({ json: { admin: true, features: {} } }));
    await page.route('**/api/admin/overview', route => route.fulfill({ json: { accounts: 10, disabledAccounts: 0, signupsLast30Days: 2, featureWorkspaces: {} } }));
    await page.route('**/api/admin/support/requests', route => route.fulfill({ json: [entry] }));
    await page.route('**/api/admin/support/requests/11', async route => {
      answeredPayload = route.request().postDataJSON() as { answer?: string; close?: boolean };
      await route.fulfill({ json: { ...entry.request, status: 'CLOSED', answer: answeredPayload.answer } });
    });

    await page.goto('/admin');
    await page.waitForLoadState('networkidle');
    await page.getByRole('tab', { name: /Support/i }).click();
    await expect(page.locator('[data-admin-support="11"]')).toBeVisible();
    await page.locator('[data-admin-support-answer]').fill('Fixed in v1.44.0.');
    await page.locator('[data-admin-support-close]').click();
    await expect.poll(() => answeredPayload?.close).toBe(true);
    expect(answeredPayload?.answer).toBe('Fixed in v1.44.0.');
  });
});
