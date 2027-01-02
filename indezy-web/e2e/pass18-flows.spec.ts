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
        contactSuggestions: true
      }
    })
  );
  await page.route('**/api/network/notifications/unread', route => route.fulfill({ json: { unread: 0 } }));
  await page.route('**/api/network/conversations/unread', route => route.fulfill({ json: { conversations: 0 } }));
  await page.route('**/api/network/conversations/requests', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/conversations?*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/messages/settings', route =>
    route.fulfill({ json: { readReceipts: true, typing: true, presence: true, requests: 'EVERYONE' } })
  );
  await page.route('**/api/network/tags/trending', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/tags', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/suggestions*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/communities?*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/events?*', route => route.fulfill({ json: { items: [], more: false } }));
  await page.route('**/api/network/feed/missions*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
  await page.route('**/api/network/stream*', route => route.abort());
}

test.describe('Pass 18 extended end-to-end flows', () => {
  test('1. Network Member Page reports another member to moderators', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let reportPayload: Record<string, unknown> | null = null;
    await page.route('**/api/network/members/claire_d/page', route =>
      route.fulfill({
        json: {
          card: PEER_CARD,
          own: false,
          followed: true,
          requested: false,
          followsYou: true,
          muted: false,
          blocked: false,
          privateCard: false,
          messageable: true,
          followers: 12,
          following: 8,
          sharedSkills: ['Spring'],
          pinnedPostId: null
        }
      })
    );
    await page.route('**/api/network/members/claire_d/posts*', route =>
      route.fulfill({ json: { posts: [], page: 0, more: false } })
    );
    await page.route('**/api/network/members/claire_d/about', route =>
      route.fulfill({ json: { about: 'Kotlin architect', missions: [] } })
    );
    await page.route('**/api/network/members/claire_d/mutual', route =>
      route.fulfill({ json: { count: 0, members: [] } })
    );
    await page.route('**/api/network/members/claire_d/recommendations', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/members/claire_d/views', route => route.fulfill({ status: 204, body: '' }));
    await page.route('**/api/network/members/claire_d/report', route => {
      reportPayload = route.request().postDataJSON() as Record<string, unknown>;
      return route.fulfill({ status: 204, body: '' });
    });

    await page.goto('/m/claire_d');
    await expect(page.locator('[data-member-card="claire_d"]')).toBeVisible();

    await page.locator('[data-member-more]').click();
    await page.locator('[data-member-report]').click();
    await expect(page.locator('[data-report-form]')).toBeVisible();

    await page.locator('[data-report-reason]').click();
    await page.locator('[data-report-option="SPAM"]').click();
    await page.locator('[data-report-details]').fill('Repeated unsolicited promotional messages.');
    await page.locator('[data-report-send]').click();

    await expect.poll(() => reportPayload?.['reason']).toBe('SPAM');
    expect(reportPayload?.['details']).toBe('Repeated unsolicited promotional messages.');
  });

  test('2. Network Post Comments posts a nested reply with parentId', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const post = {
      id: 701, version: 1, author: PEER_CARD, text: 'Tips for negotiating Kafka consulting rates?', tags: ['kafka'],
      createdAt: '2026-12-01T09:00:00Z', own: false, likes: 3, liked: false, comments: 1, commentsClosed: false,
      edited: false, bookmarked: false, repostOf: null, reposts: 0, repostsOff: false, kind: 'QUESTION',
      details: null, answerCommentId: null, poll: null, taken: null, reactions: [], myReaction: null, preview: null
    };
    const comments: Record<string, unknown>[] = [
      {
        id: 801, version: 1, author: PEER_CARD, text: 'Always benchmark against Paris senior TJM.',
        createdAt: '2026-12-01T09:30:00Z', own: false, hidden: false, pinned: false, likes: 1, liked: false, replies: []
      }
    ];
    let createdPayload: Record<string, unknown> | null = null;

    await page.route('**/api/network/feed?*', route => route.fulfill({ json: { posts: [post], page: 0, more: false } }));
    await page.route('**/api/network/posts/701/comments', route => {
      if (route.request().method() === 'POST') {
        createdPayload = route.request().postDataJSON() as Record<string, unknown>;
        const reply = {
          id: 802, version: 1, author: ME_CARD, text: String(createdPayload['text']),
          createdAt: '2026-12-01T10:00:00Z', own: true, hidden: false, pinned: false, likes: 0, liked: false, replies: []
        };
        (comments[0]['replies'] as Record<string, unknown>[]).push(reply);
        return route.fulfill({ json: reply });
      }
      return route.fulfill({ json: comments });
    });

    await page.goto('/network');
    await expect(page.locator('[data-post="701"]')).toBeVisible();
    await page.locator('[data-post="701"] [data-show-comments]').click();
    await expect(page.locator('[data-comment="801"]')).toBeVisible();

    await page.locator('[data-comment="801"] [data-comment-reply]').click();
    await expect(page.locator('[data-reply-cancel]')).toBeVisible();
    await page.locator('[data-comment-text]').fill('Completely agree, anchoring early helps a lot!');
    await page.locator('[data-comment-send]').click();

    await expect.poll(() => createdPayload?.['parentId']).toBe(801);
    expect(createdPayload?.['text']).toBe('Completely agree, anchoring early helps a lot!');
    await expect(page.locator('.replies [data-comment="802"]')).toBeVisible();
  });

  test('3. Network Members Directory declines a received follow request', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let declinedHandle: string | null = null;
    await page.route('**/api/network/members?*', route =>
      route.fulfill({ json: { members: [PEER_CARD], page: 0, size: 24, total: 1, followed: [], requested: [], privateCards: [] } })
    );
    await page.route('**/api/network/follow-requests', route =>
      route.fulfill({ json: declinedHandle ? [] : [PEER_CARD] })
    );
    await page.route('**/api/network/follow-requests/claire_d', route => {
      if (route.request().method() === 'DELETE') {
        declinedHandle = 'claire_d';
        return route.fulfill({ json: [] });
      }
      return route.continue();
    });

    await page.goto('/network/members');
    await expect(page.locator('[data-members-tab="received"]')).toBeVisible();
    await page.locator('[data-members-tab="received"]').click();
    await expect(page.locator('[data-decline="claire_d"]')).toBeVisible();

    await page.locator('[data-decline="claire_d"]').click();
    await page.locator('mat-dialog-container button[mat-flat-button]').click();
    await expect.poll(() => declinedHandle).toBe('claire_d');
    await expect(page.locator('[data-members-empty="received"]')).toBeVisible();
  });

  test('4. Network Community confirms leaving a joined community', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let joined = true;
    let leftRequested = false;
    await page.route('**/api/network/communities/java-craft', route =>
      route.fulfill({
        json: {
          community: {
            slug: 'java-craft', name: 'Java Craft', description: 'JVM patterns and production tips',
            privateCommunity: false, joined, requested: false, moderator: false, members: joined ? 14 : 13
          },
          creator: false,
          moderators: [PEER_CARD],
          pinnedPostId: null
        }
      })
    );
    await page.route('**/api/network/communities/java-craft/posts*', route =>
      route.fulfill({ json: { posts: [], page: 0, more: false } })
    );
    await page.route('**/api/network/communities/java-craft/membership', route => {
      if (route.request().method() === 'DELETE') {
        leftRequested = true;
        joined = false;
        return route.fulfill({
          json: {
            community: {
              slug: 'java-craft', name: 'Java Craft', description: 'JVM patterns and production tips',
              privateCommunity: false, joined: false, requested: false, moderator: false, members: 13
            },
            creator: false,
            moderators: [PEER_CARD],
            pinnedPostId: null
          }
        });
      }
      return route.continue();
    });

    await page.goto('/network/communities/java-craft');
    await expect(page.locator('[data-community-page="java-craft"]')).toBeVisible();
    await expect(page.locator('[data-community-membership]')).toHaveAttribute('aria-pressed', 'true');

    await page.locator('[data-community-membership]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();

    await expect.poll(() => leftRequested).toBe(true);
    await expect(page.locator('[data-community-membership]')).toHaveAttribute('aria-pressed', 'false');
    await expect(page.locator('[data-community-join-hint]')).toBeVisible();
  });

  test('5. Network Event retracts RSVP attendance when clicking active Going button', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let mine: 'GOING' | 'INTERESTED' | null = 'GOING';
    let goingCount = 5;
    let retracted = false;

    const buildMeetup = () => ({
      id: 91, version: 2, title: 'Paris JVM Meetup', description: 'Virtual threads in production',
      startsAt: '2027-02-10T18:30:00Z', endsAt: '2027-02-10T21:00:00Z', online: false, place: 'Paris 9e',
      link: 'https://meetup.example/jvm', tags: ['java'], organizer: PEER_CARD, going: goingCount,
      interested: 2, mine, editable: false, cancelled: false
    });

    await page.route('**/api/network/events/91', route => route.fulfill({ json: buildMeetup() }));
    await page.route('**/api/network/events/91/attendees', route =>
      route.fulfill({ json: { going: mine === 'GOING' ? [ME_CARD, PEER_CARD] : [PEER_CARD], interested: [] } })
    );
    await page.route('**/api/network/events/91/comments', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/events/91/attendance', route => {
      if (route.request().method() === 'DELETE') {
        retracted = true;
        mine = null;
        goingCount = 4;
        return route.fulfill({ json: buildMeetup() });
      }
      return route.continue();
    });

    await page.goto('/network/events/91');
    await expect(page.locator('[data-event="91"]')).toBeVisible();
    await expect(page.locator('[data-event-going-button]')).toHaveAttribute('aria-pressed', 'true');

    await page.locator('[data-event-going-button]').click();
    await expect.poll(() => retracted).toBe(true);
    await expect(page.locator('[data-event-going-button]')).toHaveAttribute('aria-pressed', 'false');
    await expect(page.locator('[data-event-going]')).toContainText('4');
  });

  test('6. Offer Sites excludes board, triggers manual refresh, and tracks left-out visit status', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await page.route('**/api/users/capabilities', route =>
      route.fulfill({ json: { admin: false, features: { SOCIAL_NETWORK: true, OFFER_FEED: true, PUBLIC_PROFILES: true } } })
    );

    let excludedSite = false;
    let refreshedSite = false;
    let visitedCleared = false;
    let visitedMarked = false;

    const healthPayload = () => ({
      refreshEnabled: true,
      sites: [
        {
          site: 'FREE_WORK', name: 'Free-Work', homeUrl: 'https://www.free-work.com', status: 'OK',
          lastSuccessAt: '2026-12-30T10:00:00Z', nextRunAt: '2027-01-03T10:00:00Z',
          collectedDay: 14, collectedWeek: 92, openOffers: 340, newestOfferAt: '2026-12-30T09:00:00Z',
          lastFound: 14, lastNew: 5, consecutiveFailures: 0, lastError: null, excluded: excludedSite,
          nextRefreshAt: null
        }
      ],
      leftOut: [
        {
          site: 'MALT', name: 'Malt', homeUrl: 'https://www.malt.fr', freelanceSearchUrl: 'https://www.malt.fr/s',
          access: 'ACCOUNT', kind: 'VISIT', visitedAt: visitedMarked && !visitedCleared ? '2027-01-02T02:00:00Z' : null
        }
      ]
    });

    await page.route('**/api/offers/sites/health', route => route.fulfill({ json: healthPayload() }));
    await page.route('**/api/offers/sites/FREE_WORK/exclusion', route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as { excluded: boolean };
        excludedSite = body.excluded;
        return route.fulfill({ status: 204, body: '' });
      }
      return route.continue();
    });
    await page.route('**/api/offers/sites/FREE_WORK/refresh', route => {
      if (route.request().method() === 'POST') {
        refreshedSite = true;
        return route.fulfill({ json: { ...healthPayload().sites[0], status: 'RUNNING' } });
      }
      return route.continue();
    });
    await page.route('**/api/offers/sites/left-out/MALT/visit', route => {
      if (route.request().method() === 'PUT') {
        visitedMarked = true;
        visitedCleared = false;
        return route.fulfill({ json: { visitedAt: '2027-01-02T02:00:00Z' } });
      }
      if (route.request().method() === 'DELETE') {
        visitedCleared = true;
        return route.fulfill({ json: { site: 'MALT', visitedAt: null } });
      }
      return route.continue();
    });

    await page.goto('/offers/sites');
    await expect(page.locator('[data-site="FREE_WORK"]')).toBeVisible();

    await page.locator('[data-site="FREE_WORK"] [data-refresh]').click();
    await expect.poll(() => refreshedSite).toBe(true);

    await page.locator('[data-site="FREE_WORK"] [data-include] button[role="switch"]').click();
    await expect.poll(() => excludedSite).toBe(true);

    const maltCard = page.locator('[data-visit="MALT"]');
    await expect(maltCard).toBeVisible();
    await maltCard.locator('button').click();
    await expect.poll(() => visitedMarked).toBe(true);
    await expect(maltCard.locator('[data-visited]')).toBeVisible();

    await maltCard.locator('button').click();
    await expect.poll(() => visitedCleared).toBe(true);
    await expect(maltCard.locator('[data-visited]')).toHaveCount(0);
  });

  test('7. Simulators Tab 2 compares IK vs company vehicle and renders recommendation', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const simResult = {
      status: 'SASU_IS', taxYear: 2026, annualRevenueHt: 126000, operatingExpenses: 7800,
      socialContributions: 25000, corporateTax: 6000, incomeTax: 9000, flatTaxAndPs: 5000, pumaTax: 0,
      netImmediateCashAnnual: 73200, netImmediateCashMonthly: 6100, taxFreePerksAnnual: 2500,
      retirementAndSavingsAnnual: 3000, retainedCompanyCashAnnual: 0, totalNetWealthAnnual: 78700,
      effectiveRetentionPercent: 62.5, cdiEquivalentGrossAnnual: 122969, salaryGross: 45000,
      salaryNetBeforeIr: 35000, dividendsGross: 30000, dividendsNet: 20580,
      socialProtection: {
        retirementQuarters: 4, estimatedAnnualPensionPoints: 88, unemploymentCovered: false,
        dailyAllowancesCovered: true, pumaTriggered: false, pumaAmount: 0
      },
      formulaTrail: [], alerts: [], optimizationDeltas: [],
      pasSummary: { effectiveIrRatePercent: 16.2, estimatedPasRegularization: 0, customPasMode: false }
    };
    let vehicleCalled = false;

    await page.route('**/api/simulators/compare', route =>
      route.fulfill({ json: { taxYear: 2026, results: [simResult], bestByCash: 'SASU_IS', bestByWealth: 'SASU_IS' } })
    );
    await page.route('**/api/simulators/simulate', route => route.fulfill({ json: simResult }));
    await page.route('**/api/simulators/expenses', route =>
      route.fulfill({
        json: {
          totalDeductibleHt: 9600, totalNonDeductible: 400, totalRecoverableVat: 1200,
          netTaxSavingEstimate: 3100, monthlyNetBoost: 258, items: []
        }
      })
    );
    await page.route('**/api/simulators/scenarios', route => route.fulfill({ json: [] }));
    await page.route('**/api/simulators/vehicle', route => {
      vehicleCalled = true;
      return route.fulfill({
        json: {
          recommended: 'COMPANY_VEHICLE',
          annualAdvantage: 2450,
          ikAnnualAmount: 5200,
          companyVehicleTaxableAen: 2100,
          companyVehicleAndReintegration: 900,
          companyVehicleTvs: 0
        }
      });
    });

    await page.goto('/simulators');
    await expect(page.locator('.sim-tabs')).toBeVisible();
    await page.locator('.sim-tabs [role="tab"]').nth(1).click();
    await expect(page.locator('[data-sim-compare-vehicle]')).toBeVisible();

    await page.locator('[data-sim-compare-vehicle]').click();
    await expect.poll(() => vehicleCalled).toBe(true);
    await expect(page.locator('[data-sim-vehicle-result]')).toBeVisible();
    await expect(page.locator('[data-sim-vehicle-result]')).toContainText('2,450');
  });

  test('8. Public Mission Portal requests CRA corrections (approved: false) and downloads invoice PDF', async ({ page }) => {
    await page.addInitScript(() => localStorage.setItem('indezy_lang', 'en'));

    let craDecision: Record<string, unknown> | null = null;
    let invoicePdfRequested = false;

    await page.route('**/api/public/mission-portal/portal-tok-18', route =>
      route.fulfill({
        json: {
          label: 'Client Portal',
          seller: { name: 'Atelier Dev SASU', accentColor: '#4f46e5', siret: '12345678900012', email: 'contact@atelier.test' },
          missionRole: 'Lead Java Architect',
          clientName: 'Acme Corp',
          startDate: '2026-09-01',
          endDate: '2027-03-31',
          showCras: true,
          showInvoices: true,
          showCompliancePack: false,
          showPurchaseOrders: false,
          allowTestimonial: false,
          cras: [
            { id: 301, year: 2026, month: 12, status: 'SUBMITTED', workedDays: 19, validatorName: null, decidedAt: null, decisionComment: null }
          ],
          invoices: [
            { id: 401, number: 'INV-2026-018', status: 'ISSUED', issueDate: '2026-12-31', dueDate: '2027-01-30', totalTtc: 14820, currency: 'EUR' }
          ],
          purchaseOrders: [],
          complianceDocuments: []
        }
      })
    );
    await page.route('**/api/public/mission-portal/portal-tok-18/cras/301/decision', route => {
      craDecision = route.request().postDataJSON() as Record<string, unknown>;
      return route.fulfill({
        json: {
          id: 301, year: 2026, month: 12, status: 'REJECTED', workedDays: 19,
          validatorName: String(craDecision['validatorName']),
          decidedAt: '2027-01-02T01:00:00Z',
          decisionComment: String(craDecision['comment'])
        }
      });
    });
    await page.route('**/api/public/mission-portal/portal-tok-18/invoices/401/pdf', route => {
      invoicePdfRequested = true;
      return route.fulfill({
        status: 200,
        contentType: 'application/pdf',
        body: Buffer.from('%PDF-1.4\n%fake\n')
      });
    });

    await page.goto('/mission-portal/portal-tok-18');
    await expect(page.locator('[data-public-mission-portal]')).toBeVisible();

    await page.locator('[data-portal-decide-cra]').click();
    const decisionBox = page.locator('.decision-box');
    await decisionBox.locator('input').nth(0).fill('Sophie Martin');
    await decisionBox.locator('input').nth(1).fill('Please move Dec 24 to half day.');
    await decisionBox.locator('button[color="warn"]').click();

    await expect.poll(() => craDecision?.['approved']).toBe(false);
    expect(craDecision?.['validatorName']).toBe('Sophie Martin');
    expect(craDecision?.['comment']).toBe('Please move Dec 24 to half day.');

    await page.locator('[role="tab"]').nth(1).click();
    await expect(page.getByText('INV-2026-018')).toBeVisible();
    await page.getByRole('button', { name: /PDF/ }).click();
    await expect.poll(() => invoicePdfRequested).toBe(true);
  });

  test('9. Project Detail creates a client mission portal link and reveals one-time URL', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const project = {
      id: 42, version: 1, role: 'Java developer', status: 'WON', clientId: 3, clientName: 'Acme',
      dailyRate: 650, workMode: 'HYBRID', startDate: '2026-10-01', durationInMonths: 6,
      techStack: 'Java, Kafka', totalSteps: 0, completedSteps: 0, freelanceId: 1
    };
    const portalLinks: Record<string, unknown>[] = [];
    let createdLabel: string | null = null;

    await page.route('**/api/projects/42', route => route.fulfill({ json: project }));
    await page.route('**/api/projects/42/portal-links', route => {
      if (route.request().method() === 'POST') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        createdLabel = String(body['label']);
        const link = {
          id: 55, version: 1, projectId: 42, label: createdLabel, recipientEmail: null, expiresAt: null,
          revokedAt: null, active: true, showCras: true, showInvoices: true, showCompliancePack: true,
          showPurchaseOrders: true, allowTestimonial: true, openCount: 0, lastOpenedAt: null,
          createdAt: '2027-01-02T01:00:00Z'
        };
        portalLinks.push(link);
        return route.fulfill({ json: { link, token: 'secret-one-time-token-18' } });
      }
      return route.fulfill({ json: portalLinks });
    });

    await page.goto('/projects/42');
    const card = page.locator('[data-mission-portal-card]');
    await expect(card).toBeVisible();

    await card.locator('[data-portal-label]').fill('Acme Finance & PM');
    await card.locator('[data-portal-create]').click();

    await expect.poll(() => createdLabel).toBe('Acme Finance & PM');
    await expect(card.locator('[data-portal-revealed-url]')).toContainText('/mission-portal/secret-one-time-token-18');
    await expect(card.locator('[data-portal-links-list]')).toContainText('Acme Finance & PM');
  });

  test('10. Contact Detail edits interaction with @Version and updates NOT_NOW write-back date', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const contact = {
      id: 21, version: 1, firstName: 'Claire', lastName: 'Martin', email: 'claire@acme.test',
      phone: '+33601020304', role: 'Engineering Manager', clientId: 3, clientName: 'Acme', freelanceId: 1
    };
    const interaction = {
      id: 901, version: 4, contactId: 21, occurredOn: '2026-12-10', channel: 'EMAIL', direction: 'INCOMING',
      replied: true, replyKind: 'NOT_NOW', writeBackOn: '2027-02-01', summary: 'Check back in Q1',
      projectId: null, projectRole: null, email: null
    };
    let editPayload: Record<string, unknown> | null = null;
    let answerPayload: Record<string, unknown> | null = null;

    await page.route('**/api/contacts/21', route => route.fulfill({ json: contact }));
    await page.route('**/api/contacts/21/relations', route => route.fulfill({ json: [] }));
    await page.route('**/api/contacts/21/interactions', route =>
      route.fulfill({
        json: { lastContactedOn: '2026-12-10', responseRate: 100, answered: 1, asked: 1, preferredChannel: 'EMAIL', interactions: [interaction] }
      })
    );
    await page.route('**/api/contacts/21/interactions/901', route => {
      if (route.request().method() === 'PUT') {
        editPayload = route.request().postDataJSON() as Record<string, unknown>;
        interaction.summary = String(editPayload['summary']);
        interaction.version = 5;
        return route.fulfill({ json: interaction });
      }
      return route.continue();
    });
    await page.route('**/api/contacts/21/interactions/901/answer', route => {
      if (route.request().method() === 'PUT') {
        answerPayload = route.request().postDataJSON() as Record<string, unknown>;
        interaction.writeBackOn = String(answerPayload['writeBackOn']);
        interaction.version = 6;
        return route.fulfill({ json: interaction });
      }
      return route.continue();
    });

    await page.goto('/contacts/21');
    await expect(page.locator('.interaction-summary-text')).toContainText('Check back in Q1');

    // Edit interaction and verify @Version forwarding
    await page.locator('.interaction button', { hasText: 'edit' }).click();
    const form = page.locator('form.interaction-form');
    await form.locator('textarea[formcontrolname="summary"]').fill('Budget approved for March');
    await form.locator('button[type="submit"]').click();

    await expect.poll(() => editPayload?.['summary']).toBe('Budget approved for March');
    expect(editPayload?.['version']).toBe(4);

    // Update NOT_NOW write-back date
    const dateInput = page.locator('[data-write-back-date="901"]');
    await dateInput.fill('2027-03-15');
    await dateInput.dispatchEvent('change');

    await expect.poll(() => answerPayload?.['writeBackOn']).toBe('2027-03-15');
    expect(answerPayload?.['replyKind']).toBe('NOT_NOW');
  });

  test('11. Profile CV Profiles marks stale profile reviewed and downloads NAMED PDF & ANONYMOUS DOCX', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let reviewedCalled = false;
    const downloadedRequests: string[] = [];
    const profileItem = {
      id: 61, version: 2, name: 'Java Cloud Architect', language: 'FR', headline: 'Senior Java Architect',
      summary: '10 years building resilient APIs', skills: ['Java', 'Kafka'], missions: [], positions: [],
      isDefault: true, archived: false, twinOfId: null,
      changes: [{ kind: 'EXPERIENCE_UPDATED', label: 'Acme Mission', fields: ['description'] }]
    };

    await page.route('**/api/users/cv-profiles?*', route => route.fulfill({ json: [profileItem] }));
    await page.route('**/api/users/cv-profiles', route => route.fulfill({ json: [profileItem] }));
    await page.route('**/api/users/cv-profiles/61/reviewed*', route => {
      if (route.request().method() === 'PUT') {
        reviewedCalled = true;
        profileItem.changes = [];
        profileItem.version = 3;
        return route.fulfill({ json: profileItem });
      }
      return route.continue();
    });
    await page.route('**/api/users/cv-profiles/61/dossier*', route => {
      downloadedRequests.push(route.request().url());
      return route.fulfill({ status: 200, contentType: 'application/octet-stream', body: Buffer.from('FAKE-FILE') });
    });

    await page.goto('/profile');
    await expect(page.locator('[data-cv-profile-review="61"]')).toBeVisible();

    await page.locator('[data-cv-profile-reviewed="61"]').click();
    await expect.poll(() => reviewedCalled).toBe(true);
    await expect(page.locator('[data-cv-profile-review="61"]')).toHaveCount(0);

    await page.locator('[data-cv-profile-menu="61"]').click();
    await page.locator('[data-cv-profile-download="NAMED-PDF"]').click();
    await expect.poll(() => downloadedRequests.length).toBe(1);
    expect(downloadedRequests[0]).toContain('layout=NAMED');
    expect(downloadedRequests[0]).not.toContain('format=DOCX');

    await page.locator('[data-cv-profile-menu="61"]').click();
    await page.locator('[data-cv-profile-download="ANONYMOUS-DOCX"]').click();
    await expect.poll(() => downloadedRequests.length).toBe(2);
    expect(downloadedRequests[1]).toContain('layout=ANONYMOUS');
    expect(downloadedRequests[1]).toContain('format=DOCX');
  });

  test('12. Profile Personal Info Skills Editor merges duplicate alias skills and saves profile', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let savedSkills: string[] | null = null;
    await page.route('**/api/skills/aliases', route =>
      route.fulfill({
        json: {
          JavaScript: ['JS', 'Javascript'],
          Kubernetes: ['K8s', 'Kube']
        }
      })
    );
    await page.route('**/api/users/profile', route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        savedSkills = body['skills'] as string[];
        return route.fulfill({
          json: {
            id: 1, version: 3, firstName: 'Workspace', lastName: 'Test', email: 'workspace@test.local',
            position: 'Staff Engineer', skills: savedSkills, skillDetails: body['skillDetails'] ?? {}
          }
        });
      }
      return route.fulfill({
        json: {
          id: 1, version: 2, firstName: 'Workspace', lastName: 'Test', email: 'workspace@test.local',
          position: 'Staff Engineer', skills: ['JS', 'JavaScript', 'K8s', 'Kubernetes'],
          skillDetails: { JS: { level: 'ADVANCED', years: 5 }, JavaScript: { level: 'EXPERT', years: 8 } }
        }
      });
    });

    await page.goto('/profile');
    await expect(page.locator('[data-merge-all]')).toBeVisible();

    await page.locator('[data-merge-all]').click();
    await expect(page.locator('[data-merge-all]')).toHaveCount(0);
    await expect(page.locator('.skill-merge')).toHaveCount(0);

    await page.locator('app-profile-personal-info button[type="submit"]').click();
    await expect.poll(() => savedSkills).toEqual(['JavaScript', 'Kubernetes']);
  });
});
