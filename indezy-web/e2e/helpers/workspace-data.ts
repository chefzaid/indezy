import { Page } from '@playwright/test';
import { offer } from './offer-feed';
import { emptyDashboardStats } from './workspace';

/**
 * A small workspace behind every API call: one client with a contact, two opportunities, a source and a season, so
 * each page renders its usual content. Calls not listed answer an empty list.
 */
export async function mockWorkspaceData(page: Page, language: string): Promise<void> {
  const client = { id: 3, companyName: 'Acme', city: 'Lyon', isFinal: true, totalProjects: 2 };
  const contact = { id: 2, firstName: 'Alice', lastName: 'Martin', email: 'alice@acme.example', clientId: 3, clientName: 'Acme' };
  const project = {
    id: 42, role: 'Java developer', status: 'INTERVIEW', clientId: 3, clientName: 'Acme', dailyRate: 650, workMode: 'HYBRID',
    startDate: '2026-11-02', durationInMonths: 6, techStack: 'Java, Kafka', totalSteps: 1, completedSteps: 0, freelanceId: 1
  };
  const other = { ...project, id: 43, role: 'Data engineer', status: 'CONTACT', techStack: 'Python' };
  const json: [RegExp, unknown][] = [
    [/\/api\/users\/preferences$/, { theme: 'light', language, inactivityDays: 14, followUpDays: 5 }],
    [/\/api\/users\/profile$/, { id: 1, firstName: 'Workspace', lastName: 'Test', email: 'workspace@example.test', skills: ['Java'] }],
    [/\/api\/users\/security$/, { twoFactorEnabled: false }],
    [/\/api\/freelances\/1$/, { id: 1, firstName: 'Workspace', lastName: 'Test' }],
    [/\/api\/projects\/stats\/dashboard\/1/, { ...emptyDashboardStats, totalProjects: 2, activeProjects: 1, averageDailyRate: 650 }],
    [/\/api\/projects\/kanban\/1/, { inactivityDays: 14, columnOrder: ['CONTACT', 'INTERVIEW', 'OFFER', 'LOST', 'WITHDRAWN', 'WON'], columns: {
      CONTACT: [{ projectId: 43, role: 'Data engineer', status: 'CONTACT', clientName: 'Acme', dailyRate: 650, totalSteps: 0,
        completedSteps: 0, failedSteps: 0 }],
      INTERVIEW: [{ projectId: 42, role: 'Java developer', status: 'INTERVIEW', clientName: 'Acme', dailyRate: 650, totalSteps: 1,
        completedSteps: 0, failedSteps: 0 }],
      OFFER: [], LOST: [], WITHDRAWN: [], WON: [] } }],
    [/\/api\/projects\/by-freelance\/1$/, [project, other]],
    // A company's own opportunities, as its page reads them.
    [/\/api\/projects\/by-client\/3$/, [project, other]],
    [/\/api\/users\/cv-profiles$/, []],
    [/\/api\/projects\/42\/cv-versions$/, []],
    [/\/api\/projects\/42\/match$/, { score: 85, skills: ['Java'], rate: 'MEETS', place: 'NEAR', availability: 'READY' }],
    [/\/api\/projects\/42$/, project],
    [/\/api\/interview-steps\/by-project\/42\/ordered$/, ['TO_PLAN', 'PLANNED', 'CANCELED', 'WAITING_FEEDBACK', 'VALIDATED',
      'FAILED'].map((status, i) => ({ id: i + 1, title: `Step ${i + 1}`, status, date: '2026-11-03T10:00:00', projectId: 42 }))],
    [/\/api\/projects\/42\/notes$/, [{ id: 5, projectId: 42, content: 'First **call**', createdAt: '2026-10-21T09:30:00' }]],
    [/\/api\/clients\/by-freelance\/1$/, [client]],
    [/\/api\/clients\/3$/, client],
    [/\/api\/clients\/3\/external-benchmarks$/, { clientId: 3, companyName: 'Acme', siren: null, snapshot: null, openData: null,
      links: [], realityGap: null }],
    [/\/api\/network\/companies\/lookup$/, null],
    [/\/api\/contacts\/by-freelance\/1$/, [contact]],
    [/\/api\/contacts\/by-client\/3$/, [contact]],
    [/\/api\/contacts\/2$/, contact],
    [/\/api\/contacts\/2\/interactions$/, { interactions: [{ id: 30, contactId: 2, occurredOn: '2026-10-20', channel: 'EMAIL',
      direction: 'OUTGOING', replied: true, summary: 'Sent my CV' }], lastContactedOn: '2026-10-20', asked: 1, answered: 1,
      responseRate: 100, preferredChannel: 'EMAIL' }],
    [/\/api\/sources\/by-freelance\/1$/, [{ id: 7, name: 'Malt', type: 'JOB_BOARD', isListing: true }]],
    [/\/api\/sources\/7$/, { id: 7, name: 'Malt', type: 'JOB_BOARD', isListing: true, freelanceId: 1, version: 0 }],
    [/\/api\/seasons\/by-freelance\/1$/, [{ id: 9, name: 'Autumn 2026', startDate: '2026-09-01', active: true }]],
    [/\/api\/skills\/aliases$/, { JavaScript: ['JS'] }],
    [/\/api\/offers$/, { content: [offer(1)], page: 0, size: 20, totalElements: 1, totalPages: 1, distanceAvailable: false,
      matchAvailable: false }],
    [/\/api\/offers\/searches\/alerts$/, { newOffers: 0 }],
    [/\/api\/offers\/searches\/suggestions$/, { suggestions: [], missing: [] }],
    [/\/api\/users\/public-profile$/, { enabled: true, slug: 'workspace-test' }],
    [/\/api\/users\/activity$/, { events: [], total: 0, page: 0, size: 20 }],
    [/\/api\/users\/notifications$/, { weeklyReports: false, weeklyDigestSections: [], bookingEmails: true,
      newOffersBadge: true, emailsAvailable: true }],
    [/\/api\/public\/profiles\/workspace-test$/, { firstName: 'Workspace', lastName: 'Test', position: 'Java developer',
      city: 'Lyon', bio: 'Java and Kafka.', skills: [{ name: 'Java', level: 'EXPERT', years: 8 }], languages: ['French'],
      website: 'https://workspace.example', availableNow: true }],
    [/\/api\/users\/booking-page$/, { slug: null, settings: { enabled: false, title: '', durationMinutes: 30, bufferMinutes: 15,
      minNoticeHours: 24, maxDaysAhead: 21, windows: [] } }],
    [/\/api\/projects\/review\/1$/, { year: 2026, name: 'Workspace Test', missions: [{ projectId: 42, role: 'Java developer',
      clientName: 'Acme', dailyRate: 650, start: '2026-01-05', days: 120, reported: false, revenue: 78000 }],
      totals: { revenue: 78000, days: 120, averageDailyRate: 650, missions: 1 },
      previousYear: { revenue: 60000, days: 100, averageDailyRate: 600, missions: 1 },
      pipeline: { opened: 4, won: 1, lost: 1, conversionRate: 50, lostReasons: [{ reason: 'RATE_TOO_LOW', count: 1 }] },
      topSkills: [{ skill: 'Java', count: 3 }], network: { clients: 1, esns: 0, contacts: 2, exchanges: 4 } }],
    // Shapes the pages expect rather than the empty list answered below, so they render without errors.
    [/\/api\/network\/membership$/, { joined: false, handle: 'workspace', fields: { photo: true, headline: true, stack: true, location: true,
      availability: true, languages: true, remote: false }, availability: { mode: 'AUTO', date: null }, card: null, privateCard: false,
      esnSuggestions: false, contactSuggestions: true }],
    [/\/api\/network\/(feed(\/for-you|\/missions)?|communities\/[^/]+\/posts)$/, { posts: [], page: 0, more: false }],
    [/\/api\/offers\/sites\/health$/, { sites: [], leftOut: [], refreshEnabled: false }],
    [/\/api\/network\/members$/, { members: [], total: 0, page: 0, size: 20, followed: [], requested: [], privateCards: [] }],
    [/\/api\/network\/ideas$/, { ideas: [], page: 0, more: false, administrator: false }],
    [/\/api\/network\/events$/, { meetups: [], page: 0, more: false }],
    [/\/api\/public\/market-report$/, { quarter: '2026-Q4', from: '2026-10-01', to: '2026-12-31', offers: 0, threshold: 5, overall: null,
      skills: [], regions: [], quarters: ['2026-Q4'] }],
    [/\/api\/projects\/\d+\/activity-reports\/\d{4}\/\d{1,2}$/, { year: 2026, month: 11, status: 'DRAFT', days: [], publicHolidays: [],
      businessDays: 20, workedDays: 0, onsiteDays: 0, remoteDays: 0, absenceDays: 0 }],
    [/\/api\/simulators\/prefill$/, { tjm: 650, billedDays: 210, annualExpenses: 7200, kmPerYear: 0, vehicleHorsepower: 5,
      vehicleElectric: false, legalForm: 'SASU', vatExempt: false, accidentWorkRate: 1.0 }],
    [/\/api\/simulators\/scenarios$/, []],
    [/\/api\/simulators\/compare$/, { taxYear: 2026, bestByCash: 'MICRO_BNC', bestByWealth: 'EURL_IS', results: [
      { status: 'MICRO_BNC', taxYear: 2026, annualRevenueHt: 136500, operatingExpenses: 7200, socialContributions: 31000,
        corporateTax: 0, incomeTax: 14000, flatTaxAndPs: 0, pumaTax: 0, netImmediateCashAnnual: 84300, netImmediateCashMonthly: 7025,
        taxFreePerksAnnual: 0, retirementAndSavingsAnnual: 0, retainedCompanyCashAnnual: 0, totalNetWealthAnnual: 84300,
        effectiveRetentionPercent: 61.8, cdiEquivalentGrossAnnual: 130000, salaryGross: 0, salaryNetBeforeIr: 0, dividendsGross: 0,
        dividendsNet: 0, socialProtection: { retirementQuarters: 4, estimatedAnnualPensionPoints: 80, unemploymentCovered: false,
          dailyAllowancesCovered: true, pumaTriggered: false, pumaAmount: 0 },
        pasSummary: { effectiveIrRatePercent: 15.5, appliedPasRatePercent: 12.0, pasWithheldAnnual: 10800, actualIrAnnual: 14000,
          estimatedPasRegularization: 3200, customPasMode: false },
        formulaTrail: [{ category: 'REVENUE', label: 'CA HT', base: 136500, ratePercent: null, amount: 136500, reference: 'CGI' }],
        alerts: [{ severity: 'WARNING', code: 'MICRO_CEILING_BREACH', message: 'Above micro ceiling', reference: 'CGI' }],
        optimizationDeltas: [] },
      { status: 'EURL_IS', taxYear: 2026, annualRevenueHt: 136500, operatingExpenses: 7200, socialContributions: 28000,
        corporateTax: 4500, incomeTax: 11000, flatTaxAndPs: 1500, pumaTax: 0, netImmediateCashAnnual: 84300, netImmediateCashMonthly: 7025,
        taxFreePerksAnnual: 2400, retirementAndSavingsAnnual: 3000, retainedCompanyCashAnnual: 2000, totalNetWealthAnnual: 91700,
        effectiveRetentionPercent: 67.2, cdiEquivalentGrossAnnual: 136000, salaryGross: 60000, salaryNetBeforeIr: 48000, dividendsGross: 10000,
        dividendsNet: 8500, socialProtection: { retirementQuarters: 4, estimatedAnnualPensionPoints: 95, unemploymentCovered: false,
          dailyAllowancesCovered: true, pumaTriggered: false, pumaAmount: 0 },
        pasSummary: { effectiveIrRatePercent: 14.2, appliedPasRatePercent: 14.2, pasWithheldAnnual: 11000, actualIrAnnual: 11000,
          estimatedPasRegularization: 0, customPasMode: false },
        formulaTrail: [], alerts: [], optimizationDeltas: [] }
    ] }],
    [/\/api\/simulators\/simulate$/, { status: 'SASU_IS', taxYear: 2026, annualRevenueHt: 136500, operatingExpenses: 7200,
      socialContributions: 25000, corporateTax: 6000, incomeTax: 9000, flatTaxAndPs: 5000, pumaTax: 0, netImmediateCashAnnual: 76000,
      netImmediateCashMonthly: 6333, taxFreePerksAnnual: 2400, retirementAndSavingsAnnual: 3000, retainedCompanyCashAnnual: 0,
      totalNetWealthAnnual: 81400, effectiveRetentionPercent: 59.6, cdiEquivalentGrossAnnual: 125000, salaryGross: 45000,
      salaryNetBeforeIr: 35000, dividendsGross: 30000, dividendsNet: 20580,
      socialProtection: { retirementQuarters: 4, estimatedAnnualPensionPoints: 88, unemploymentCovered: false,
        dailyAllowancesCovered: true, pumaTriggered: false, pumaAmount: 0 },
      pasSummary: { effectiveIrRatePercent: 12.8, appliedPasRatePercent: 12.8, pasWithheldAnnual: 9000, actualIrAnnual: 9000,
        estimatedPasRegularization: 0, customPasMode: false },
      formulaTrail: [], alerts: [], optimizationDeltas: [] }],
    [/\/api\/simulators\/expenses$/, { totalOperatingHt: 7800, totalDeductibleHt: 10200, hardwareAnnualAmortization: 1000,
      soloMealsDeductible: 1055, ikAmount: 2400, grandDeplacementAmount: 0, homeOfficeReimbursed: 900,
      taxFreeReimbursementsTotal: 3300, recoverableVatAnnual: 1560, lostVatInMicroAnnual: 0,
      estimatedTaxSavingsAnnual: 4590, realNetPersonalCostAnnual: 4265, taxFundedPercent: 45.0 }],
    [/\/api\/simulators\/vehicle$/, { ikAnnualAmount: 4200, ikNetWealthImpact: 1890, companyVehicleAnnualCost: 7200,
      companyVehicleAndReintegration: 2400, companyVehicleTvs: 0, companyVehicleTaxableAen: 648,
      companyVehicleNetWealthImpact: 2700, recommended: 'COMPANY_VEHICLE', annualAdvantage: 810, trail: [] }],
    [/\/api\/simulators\/levers$/, {
      activeLeverDeltas: [],
      recommendedLevers: [{ code: 'CESU', label: 'Activer le CESU préfinancé (2 591 €/an)', fieldKey: 'optimizations.cesuAnnual',
        suggestedAmount: 2591, estimatedNetGainAnnual: 1810, rationale: '0% charges & IR + 25% CIF', reference: 'CGI 244 quater F' }]
    }],
    [/\/api\/simulators\/sweep$/, {
      status: 'SASU_IS',
      points: [
        { salarySharePercent: 0, salaryGross: 0, dividendsGross: 90000, netImmediateCashAnnual: 61000, totalNetWealthAnnual: 61000,
          socialAndTaxesTotal: 55000, pumaTax: 2500, retirementQuarters: 0 },
        { salarySharePercent: 50, salaryGross: 42000, dividendsGross: 45000, netImmediateCashAnnual: 68000, totalNetWealthAnnual: 71000,
          socialAndTaxesTotal: 49000, pumaTax: 0, retirementQuarters: 4 }
      ],
      markers: [{ code: 'OPTIMAL_WEALTH', label: 'Optimum', salarySharePercent: 50 }],
      optimalWealthSharePercent: 50, optimalSafeSharePercent: 50
    }],
    [/\/api\/simulators\/crossover$/, {
      revenuePointsHt: [40000, 83600, 140000, 200000, 260000],
      series: [
        { status: 'MICRO_BNC', netCashByRevenue: [28000, 56000, 88000, 120000, 150000], totalWealthByRevenue: [28000, 56000, 88000, 120000, 150000] },
        { status: 'SASU_IS', netCashByRevenue: [22000, 50000, 84000, 122000, 158000], totalWealthByRevenue: [22000, 52000, 88000, 128000, 166000] }
      ],
      bestStatusByRevenue: ['MICRO_BNC', 'MICRO_BNC', 'SASU_IS', 'SASU_IS', 'SASU_IS']
    }],
    [/\/api\/finance\/cashflow$/, { months: 12, generatedOn: '2026-12-23', legalForm: 'SASU', vatExempt: false, startingBalance: 20000,
      netCashNext30d: 8500, netCashNext90d: 24000, minProjectedBalance: 18500, minBalanceMonth: '2026-12', runwayMonths: 12,
      taxReserve: { vatCollectedPending: 2000, vatDeductiblePending: 400, netVatReserve: 1600, accruedContributions: 3200,
        upcomingTaxes90d: 600, totalTaxReserve: 5400, safeToPayYourself: 14600 },
      timeline: [{ month: '2026-12', cashIn: 12000, invoicesIn: 12000, projectedBillingIn: 0, taxOut: 600, contributionsOut: 2000,
        expensesOut: 900, remunerationOut: 0, netCashflow: 8500, endingBalance: 28500,
        items: [{ kind: 'INVOICE', label: 'F2026-0001', expectedOn: '2026-12-28', amount: 12000, inflow: true, reference: 'Acme' }] }] }],
    [/\/api\/projects\/42\/interview-brief\/1$/, { projectId: 42, projectRole: 'Java developer', projectStatus: 'INTERVIEW',
      dailyRate: 650, askedDailyRate: 700, offeredDailyRate: null, fixedBudget: null, workMode: 'HYBRID', place: 'Lyon',
      techStack: 'Java, Kafka', description: 'Refonte plateforme backend.', advantages: 'Remote 3j/sem', projectNotes: null, link: null,
      client: { id: 3, name: 'Acme', city: 'Lyon', domain: 'FinTech', isFinal: true, notes: null }, middleman: null,
      contacts: [{ id: 2, firstName: 'Alice', lastName: 'Martin', jobTitle: 'Engineering Manager', email: 'alice@acme.example',
        phone: null, companyName: 'Acme' }],
      recentInteractions: [{ id: 30, occurredOn: '2026-10-20', channel: 'EMAIL', contactName: 'Alice Martin', summary: 'Sent my CV' }],
      cvs: [{ kind: 'PROFILE', id: 1, name: 'Backend Java', language: 'FR', createdAt: '2026-10-18T10:00:00' }],
      step: { id: 1, title: 'Technical interview', date: '2026-11-03T10:00:00', status: 'PLANNED', notes: 'Discuss architecture',
        checklist: [{ text: 'Prepare Kafka questions', done: false }], version: 0 } }],
    [/\/api\/analytics\/skill-roi$/, { baselineOffers: 40, baselineMedianTjm: 650, minSampleThreshold: 10, topAdjacentSkills: [] }]
  ];
  await page.route('**/api/**', route => {
    const url = new URL(route.request().url()).pathname;
    const found = json.find(([pattern]) => pattern.test(url));
    return route.fulfill({ json: found ? found[1] : [] });
  });
}
