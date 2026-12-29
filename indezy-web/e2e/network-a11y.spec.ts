import { expect, test } from './fixtures';
import { wcagViolations } from './helpers/axe';
import { mockWorkspaceSession } from './helpers/workspace';

const author = { handle: 'ines_b', firstName: 'Inès', lastName: 'Bernard', avatar: null, headline: null, stack: [], city: null,
  remote: false, availability: null, availabilityDate: null, languages: [], verified: false };
const idea = { id: 4, title: 'Export CSV des factures', description: 'Le besoin, un exemple.', status: 'PLANNED', statusNote: 'Au printemps',
  votes: 12, voted: false, own: false, author, createdAt: '2026-11-18T09:00:00', statusChangedAt: '2026-11-20T09:00:00', mergedInto: null };

for (const language of ['en', 'fr'] as const) {
  test(`meets WCAG 2.1 AA on an idea's page (${language})`, async ({ page }) => {
    await mockWorkspaceSession(page, language);
    await page.route('**/api/users/capabilities', route => route.fulfill({ json: { admin: false, features: { SOCIAL_NETWORK: true } } }));
    await page.route('**/api/network/ideas?**', route => route.fulfill({ json: { ideas: [idea], page: 0, more: false, administrator: false } }));
    await page.route('**/api/network/ideas/4', route => route.fulfill({ json: idea }));

    await page.goto('/network/ideas/4');
    await expect(page.getByText('Export CSV des factures').first()).toBeVisible();
    await page.waitForLoadState('networkidle');
    expect(await wcagViolations(page), 'idea page').toEqual([]);
  });

  test(`meets WCAG 2.2 AA on Company Reputation Hub directory & 360° profile (${language})`, async ({ page }) => {
    test.setTimeout(90_000);
    const isPhone = language === 'fr';
    await page.setViewportSize(isPhone ? { width: 390, height: 844 } : { width: 1280, height: 900 });
    await mockWorkspaceSession(page, language);
    await page.route('**/api/users/preferences', route => route.fulfill({ json: {
      theme: isPhone ? 'dark' : 'light', language, inactivityDays: 14, followUpDays: 5
    } }));
    await page.route('**/api/users/capabilities', route => route.fulfill({ json: { admin: false, features: { SOCIAL_NETWORK: true } } }));

    const acme = {
      companyKey: 'siren:552100554',
      companyName: 'Acme Tech',
      siren: '552100554',
      kind: 'CLIENT',
      reviewCount: 4,
      missionCount: 3,
      interviewCount: 1,
      missionOverall: 4.5,
      paymentAverage: 4.7,
      rateAverage: 4.4,
      interviewOverall: 4.0,
      wouldWorkAgainPercent: 100,
      verifiedBillingCount: 2,
      paymentDays: 30,
      marginLow: null,
      marginHigh: null,
      offerRate: null,
      negativeSignalCount: 0,
      topRedFlags: [],
      inMyCrm: false,
      myClientId: null
    };
    await page.route('**/api/network/companies', route => route.fulfill({ json: [acme] }));
    await page.route('**/api/network/companies?*', route => route.fulfill({ json: [acme] }));
    await page.route('**/api/network/companies/leaderboards', route => route.fulfill({ json: {
      fastestPaying: [acme], topRatedClients: [acme], mostTransparentEsns: [], redFlagWatchlist: []
    } }));
    await page.route('**/api/network/companies/watchlist', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/companies/siren%3A552100554', route => route.fulfill({ json: {
      summary: acme,
      missionAverages: { payment: 4.7, process: 4.4, rate: 4.4, wouldWorkAgainPercent: 100, engineeringCulture: 4.6,
        techStackAutonomy: 4.5, remoteReality: 4.3, renewalFriendliness: 4.5, marginTransparency: null,
        adminSmoothness: null, accountManager: null, contractFairness: null },
      interviewAverages: { processSpeed: 4.0, communication: 4.0, rateTransparency: 4.0, technicalRelevance: 4.0,
        tagCounts: { FAST_AND_RESPECTFUL: 1 } },
      trend: { direction: 'IMPROVING', recentAverage: 4.7, olderAverage: 4.1, recentCount: 2, olderCount: 1 },
      tjmBrackets: [{ bracket: '650-750', count: 5 }],
      reviews: [{ id: 1, track: 'MISSION', paymentRating: 5, processRating: 4, rateRating: 5, wouldWorkAgain: true,
        text: 'Solid engineering team and on-time invoicing every single month.', pros: 'Clear specs', cons: null,
        advice: 'Align remote days early', verifiedBilling: true, verifiedSiret: true, helpfulCount: 3,
        helpfulVotedByMe: false, mine: false, updatedAt: '2026-11-15T10:00:00' }],
      esnScorecard: null,
      openData: { siren: '552100554', companyName: 'Acme Tech', headcountCode: '32', headcountLabel: '250–499 salariés',
        creationDate: '2012-03-01', nafCode: '6201Z', legalForm: 'SAS', idccCodes: ['1486'], conventionLabel: 'Syntec',
        ess: false, societeMission: false, egaproScore: 92, egaproYear: 2026 },
      externalLinks: [{ code: 'GLASSDOOR', label: 'Glassdoor', url: 'https://www.glassdoor.fr/Avis/company-reviews.htm?sc.keyword=Acme+Tech' }]
    } }));

    await page.goto('/network/companies');
    await expect(page.locator('[data-company-reputation-hub]')).toBeVisible();
    await page.waitForLoadState('networkidle');
    expect(await wcagViolations(page), `company hub (${language})`).toEqual([]);

    await page.goto('/network/companies/siren:552100554');
    await expect(page.locator('[data-company-profile]')).toBeVisible();
    await page.waitForLoadState('networkidle');
    expect(await wcagViolations(page), `company profile (${language})`).toEqual([]);
  });
}
