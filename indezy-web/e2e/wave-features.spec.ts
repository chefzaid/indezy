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

  test('Cashflow page renders tax reserve and 12-month forecast', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await page.goto('/cashflow');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-cashflow-safe]')).toBeVisible();
    await expect(page.locator('[data-cashflow-runway]')).toBeVisible();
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
});
