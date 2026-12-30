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
});
