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

const BANNED_CARD = {
  handle: 'spam_user',
  firstName: 'Marc',
  lastName: 'Leroy',
  avatar: null,
  headline: 'Recruiter',
  stack: [],
  city: 'Paris',
  remote: false,
  availability: 'UNAVAILABLE',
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
  await page.route('**/api/network/messages/settings', route =>
    route.fulfill({ json: { readReceipts: true, typing: true, presence: true, requests: 'EVERYONE', version: 1 } })
  );
  await page.route('**/api/network/tags/trending', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/tags', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/suggestions', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/communities?*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/events*', route => route.fulfill({ json: { meetups: [], page: 0, more: false } }));
  await page.route('**/api/network/feed/missions*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
  await page.route('**/api/network/stream*', route => route.abort());
  await page.route('**/api/network/esn-scorecards*', route => route.fulfill({ json: { companies: [], threshold: 5, sharing: true } }));
  await page.route('**/api/network/activity', route =>
    route.fulfill({ json: { postsThisWeek: 0, reachedThisWeek: 0, followersLast30Days: 0, missionsPassed: 0, missionsTaken: 0 } })
  );
}

function makePost(id: number, text: string, likes = 2, tags: string[] = ['java']): Record<string, unknown> {
  return {
    id,
    kind: 'NOTE',
    text,
    tags,
    author: PEER_CARD,
    own: false,
    createdAt: '2027-01-01T10:00:00Z',
    likes,
    liked: false,
    comments: 0,
    saved: true,
    reposts: 0,
    reposted: false,
    version: 1
  };
}

function makeSimResult(status: string, netMonthly: number, totalWealth: number, quarters = 4): Record<string, unknown> {
  return {
    status,
    annualRevenueHt: 140000,
    operatingExpenses: 9600,
    socialContributions: 32000,
    corporateTax: 12000,
    incomeTax: 14500,
    flatTaxAndPs: 0,
    pumaTax: 0,
    netImmediateCashAnnual: netMonthly * 12,
    netImmediateCashMonthly: netMonthly,
    taxFreePerksAnnual: 2400,
    retirementAndSavingsAnnual: 3600,
    retainedCompanyCashAnnual: 8000,
    totalNetWealthAnnual: totalWealth,
    effectiveRetentionPercent: 61.5,
    cdiEquivalentGrossAnnual: 118000,
    alerts: [],
    socialProtection: {
      retirementQuarters: quarters,
      unemploymentCovered: status === 'PORTAGE_SALARIAL',
      dailyAllowancesCovered: true,
      pumaTriggered: false,
      pumaAmount: 0
    },
    formulaTrail: [
      { category: 'REVENUE', label: 'Annual billed revenue HT', base: 140000, ratePercent: null, amount: 140000, reference: 'TJM × days' },
      { category: 'TAX', label: 'Corporate tax (IS 15%)', base: 42500, ratePercent: 15, amount: 6375, reference: 'CGI art. 219' }
    ]
  };
}

test.describe('Pass 22 extended end-to-end flows', () => {
  test('1. Network Community searches posts with empty feedback and unbans a banned member after confirmation', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const community = {
      id: 12,
      slug: 'java-architects',
      name: 'Java Architects',
      description: 'Architecture patterns and JVM tuning.',
      privateCommunity: false,
      members: 42,
      joined: true,
      requested: false,
      moderator: true,
      version: 3
    };
    const allPosts = [
      makePost(501, 'Virtual threads benchmark on JDK 25 with Postgres.'),
      makePost(502, 'Spring Boot 4 native image cold start timings.')
    ];
    let bannedList = [BANNED_CARD];
    let unbannedHandle: string | null = null;

    await page.route('**/api/network/communities/java-architects', route =>
      route.fulfill({ json: { community, moderators: [ME_CARD], creator: true, pinnedPostId: null } })
    );
    await page.route('**/api/network/communities/java-architects/posts*', route => {
      const q = (new URL(route.request().url()).searchParams.get('q') ?? '').trim().toLowerCase();
      const filtered = q ? allPosts.filter(p => String(p['text']).toLowerCase().includes(q)) : allPosts;
      return route.fulfill({ json: { posts: filtered, page: 0, more: false } });
    });
    await page.route('**/api/network/communities/java-architects/banned', route =>
      route.fulfill({ json: bannedList })
    );
    await page.route('**/api/network/communities/java-architects/banned/spam_user*', route => {
      if (route.request().method() === 'DELETE') {
        unbannedHandle = 'spam_user';
        bannedList = [];
        return route.fulfill({ status: 204, body: '' });
      }
      return route.continue();
    });

    await page.goto('/network/communities/java-architects');
    await expect(page.locator('[data-community-page="java-architects"]')).toBeVisible();
    await expect(page.getByText('Virtual threads benchmark on JDK 25 with Postgres.')).toBeVisible();

    await page.locator('[data-community-post-search]').fill('zzzz-no-match');
    await expect(page.locator('[data-community-no-posts]')).toBeVisible();

    await page.locator('[data-community-post-search]').fill('Spring Boot 4');
    await expect(page.getByText('Spring Boot 4 native image cold start timings.')).toBeVisible();
    await expect(page.getByText('Virtual threads benchmark on JDK 25 with Postgres.')).toHaveCount(0);

    await page.locator('[data-community-tab-banned]').click();
    await expect(page.locator('[data-community-banned-member="spam_user"]')).toBeVisible();
    await page.locator('[data-community-unban="spam_user"]').click();
    await confirmDialog(page);

    await expect.poll(() => unbannedHandle).toBe('spam_user');
    await expect(page.locator('[data-community-banned-member="spam_user"]')).toHaveCount(0);
  });

  test('2. Network Tag Page toggles Most Liked vs Recent sort, loads more posts, and renders related tag events', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const requestedQueries: string[] = [];
    await page.route('**/api/network/tags/java*', route => {
      const url = new URL(route.request().url());
      const sort = url.searchParams.get('sort') ?? 'recent';
      const pageNum = Number(url.searchParams.get('page') ?? '0');
      requestedQueries.push(`${sort}:${pageNum}`);
      if (sort === 'liked' && pageNum === 0) {
        return route.fulfill({
          json: {
            tag: 'java',
            followed: false,
            members: [PEER_CARD],
            posts: { posts: [makePost(610, 'Most liked JVM deep dive', 99)], page: 0, more: true }
          }
        });
      }
      if (sort === 'liked' && pageNum === 1) {
        return route.fulfill({
          json: {
            tag: 'java',
            followed: false,
            members: [PEER_CARD],
            posts: { posts: [makePost(611, 'Second page liked post', 45)], page: 1, more: false }
          }
        });
      }
      return route.fulfill({
        json: {
          tag: 'java',
          followed: false,
          members: [PEER_CARD],
          posts: { posts: [makePost(601, 'Recent Java 25 post', 3)], page: 0, more: false }
        }
      });
    });
    await page.route('**/api/network/events*', route =>
      route.fulfill({
        json: {
          meetups: [{
            id: 77,
            title: 'Paris JUG Architecture Night',
            description: 'Evening talks on distributed JVM systems.',
            startsAt: '2027-02-15T18:00:00Z',
            city: 'Paris',
            online: false,
            tags: ['java'],
            host: PEER_CARD,
            going: 18,
            rsvp: null,
            cancelled: false,
            own: false
          }],
          page: 0,
          more: false
        }
      })
    );
    await page.route('**/api/offers*', route =>
      route.fulfill({ json: { content: [], page: 0, size: 5, totalElements: 0, totalPages: 0, distanceAvailable: false, matchAvailable: false } })
    );

    await page.goto('/network/tags/java');
    await expect(page.locator('[data-tag-page="java"]')).toBeVisible();
    await expect(page.getByText('Recent Java 25 post')).toBeVisible();
    await expect(page.locator('[data-tag-events]')).toContainText('Paris JUG Architecture Night');
    await expect(page.locator('[data-tag-events-all]')).toHaveAttribute('href', /\/network\/events\?tag=java/);

    await page.locator('[data-tag-order-liked] button').click();
    await expect(page.getByText('Most liked JVM deep dive')).toBeVisible();
    await expect(page.locator('[data-tag-more]')).toBeVisible();

    await page.locator('[data-tag-more]').click();
    await expect(page.getByText('Second page liked post')).toBeVisible();
    await expect(page.locator('[data-tag-more]')).toHaveCount(0);

    await page.locator('[data-tag-order-recent] button').click();
    await expect(page.getByText('Recent Java 25 post')).toBeVisible();
    expect(requestedQueries).toContain('liked:0');
    expect(requestedQueries).toContain('liked:1');
  });

  test('3. Network Saved Posts filters by tag chip, paginates posts, and switches to Documents tab with load-more', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    await page.route('**/api/network/members/workspace/page', route =>
      route.fulfill({
        json: {
          card: ME_CARD,
          own: true,
          followed: false,
          requested: false,
          followsYou: false,
          muted: false,
          blocked: false,
          followers: 12,
          following: 8,
          sharedSkills: [],
          pinnedPostId: null,
          privateCard: false
        }
      })
    );
    await page.route('**/api/network/members/workspace/posts*', route =>
      route.fulfill({ json: { posts: [], page: 0, more: false } })
    );
    await page.route('**/api/network/members/workspace/communities*', route =>
      route.fulfill({ json: [] })
    );

    await page.route('**/api/network/bookmarks/documents*', route => {
      const pageNum = Number(new URL(route.request().url()).searchParams.get('page') ?? '0');
      if (pageNum === 0) {
        return route.fulfill({
          json: {
            documents: [{
              postId: 801,
              file: { id: 901, kind: 'DOCUMENT', name: 'k8s-checklist.pdf', contentType: 'application/pdf', size: 142000, url: '/api/network/files/901' }
            }],
            page: 0,
            more: true
          }
        });
      }
      return route.fulfill({
        json: {
          documents: [{
            postId: 802,
            file: { id: 902, kind: 'DOCUMENT', name: 'rate-guide-2027.pdf', contentType: 'application/pdf', size: 98000, url: '/api/network/files/902' }
          }],
          page: 1,
          more: false
        }
      });
    });

    await page.route('**/api/network/bookmarks?*', route => {
      const url = new URL(route.request().url());
      const tag = url.searchParams.get('tag');
      const pageNum = Number(url.searchParams.get('page') ?? '0');
      if (tag === 'cloud') {
        return route.fulfill({
          json: { tags: ['java', 'cloud'], page: { posts: [makePost(703, 'Saved Kubernetes post', 5, ['cloud'])], page: 0, more: false } }
        });
      }
      if (pageNum === 1) {
        return route.fulfill({
          json: { tags: ['java', 'cloud'], page: { posts: [makePost(702, 'Second page saved post', 4, ['java'])], page: 1, more: false } }
        });
      }
      return route.fulfill({
        json: { tags: ['java', 'cloud'], page: { posts: [makePost(701, 'First page saved post', 8, ['java'])], page: 0, more: true } }
      });
    });

    await page.goto('/network/saved');
    await expect(page.getByText('First page saved post')).toBeVisible();
    await expect(page.locator('[data-saved-tags]')).toBeVisible();

    await page.locator('[data-saved-more]').click();
    await expect(page.getByText('Second page saved post')).toBeVisible();

    await page.locator('[data-saved-tag="cloud"]').click();
    await expect(page.getByText('Saved Kubernetes post')).toBeVisible();
    await expect(page.getByText('First page saved post')).toHaveCount(0);

    await page.locator('[data-saved-documents]').click();
    await expect(page.locator('[data-saved-document-list]')).toContainText('k8s-checklist.pdf');
    await page.locator('[data-saved-docs-more]').click();
    await expect(page.locator('[data-saved-document-list]')).toContainText('rate-guide-2027.pdf');
    await expect(page.locator('[data-saved-docs-more]')).toHaveCount(0);
  });

  test('4. Network Notifications filters by kind (watched company / meetup / idea) and resets from filtered empty state', async ({ page }) => {
    await page.setViewportSize({ width: 1440, height: 900 });
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const now = new Date().toISOString();
    await page.route('**/api/network/notifications/read', route => route.fulfill({ status: 204, body: '' }));
    await page.route(/\/api\/network\/notifications(\?.*)?$/, route =>
      route.fulfill({
        json: [
          {
            type: 'WATCHED_COMPANY_REVIEW',
            actors: [PEER_CARD],
            count: 1,
            latestAt: now,
            read: false,
            postExcerpt: 'Acme ESN',
            companySlug: 'acme-esn'
          },
          {
            type: 'MEETUP_REMINDER',
            actors: [PEER_CARD],
            count: 1,
            latestAt: now,
            read: true,
            meetup: { id: 44, title: 'Lyon Freelance Coffee' }
          },
          {
            type: 'IDEA_STATUS',
            actors: [ME_CARD],
            count: 1,
            latestAt: now,
            read: true,
            idea: { id: 88, title: 'Dark mode PDF export', status: 'PLANNED' }
          },
          {
            type: 'COMMUNITY_POST',
            actors: [PEER_CARD],
            count: 1,
            latestAt: now,
            read: true,
            community: { slug: 'java-architects', name: 'Java Architects' },
            postId: 501,
            postExcerpt: 'JDK 25 notes'
          }
        ]
      })
    );

    await page.goto('/network/notifications');
    await expect(page.locator('[data-notice-filters]')).toBeVisible();
    await expect(page.locator('[data-notice-watched]')).toBeVisible();
    await expect(page.locator('[data-notice-meetup]')).toBeVisible();
    await expect(page.locator('[data-notice-idea]')).toBeVisible();

    await page.locator('[data-notice-filter="reactions"]').click();
    await expect(page.locator('[data-notices-none-filtered]')).toBeVisible();
    await page.locator('[data-notices-none-filtered] button.reset').click();
    await expect(page.locator('[data-notice-watched]')).toBeVisible();

    await page.locator('[data-notice-filter="communities"]').click();
    await expect(page.locator('[data-notice-community]')).toBeVisible();
    await expect(page.locator('[data-notice-watched]')).toHaveCount(0);
  });

  test('5. Offer Card adds, edits and deletes an inline note, copies the offer link, and blocks the publisher', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/offers/sites*', route =>
      route.fulfill({ json: [{ site: 'FREE_WORK', name: 'Free-Work', homeUrl: 'https://free-work.com', openOffers: 1, failing: false }] })
    );
    await page.route('**/api/offers/unseen-count*', route => route.fulfill({ json: { count: 0 } }));
    await page.route('**/api/offers/saved-searches*', route => route.fulfill({ json: [] }));
    await page.route('**/api/offers/block-suggestions*', route => route.fulfill({ json: [] }));
    await page.route('**/api/offers/blocked-publishers*', route => {
      if (route.request().method() === 'POST') {
        const body = route.request().postDataJSON() as { name: string };
        blockedPublisher = body.name;
        return route.fulfill({ status: 201, json: { id: 91, name: body.name, createdAt: '2027-01-01T10:00:00Z' } });
      }
      return route.fulfill({ json: [] });
    });
    await page.route('**/api/network/companies/lookup*', route => route.fulfill({ status: 204, body: '' }));

    let currentNote: string | null = null;
    const savedNotes: (string | null)[] = [];
    let blockedPublisher: string | null = null;

    await page.route('**/api/offers/901/state', route => {
      const body = route.request().postDataJSON() as { note?: string | null };
      currentNote = body.note ? body.note : null;
      savedNotes.push(currentNote);
      return route.fulfill({ json: { offerId: 901, saved: false, hidden: false, seen: true, note: currentNote ?? undefined } });
    });
    await page.route(/\/api\/offers(\?.*)?$/, route =>
      route.fulfill({
        json: {
          content: blockedPublisher ? [] : [{
            id: 901,
            site: 'FREE_WORK',
            siteName: 'Free-Work',
            title: 'Staff Java & Angular Architect',
            company: 'Nova ESN',
            city: 'Lyon',
            workMode: 'REMOTE',
            rateMin: 750,
            rateMax: 850,
            publishedAt: '2027-01-01T09:00:00Z',
            url: 'https://example.test/offers/901',
            excerpt: 'Lead cloud modernization across microservices.',
            skills: ['Java', 'Angular'],
            seen: true,
            saved: false,
            hidden: false,
            expired: false,
            note: currentNote ?? undefined
          }],
          page: 0,
          size: 20,
          totalElements: blockedPublisher ? 0 : 1,
          totalPages: blockedPublisher ? 0 : 1,
          distanceAvailable: false,
          matchAvailable: false
        }
      })
    );

    await page.goto('/offers');
    const card = page.locator('[data-offer="901"]');
    await expect(card).toBeVisible();

    await card.locator('.more-button').click();
    await page.locator('[data-copy-offer-link]').click();

    await card.locator('.more-button').click();
    await page.locator('[data-edit-note]').click();
    await card.locator('[data-note-editor] textarea').fill('Strong technical fit — ping recruiter Monday.');
    await card.locator('[data-save-note]').click();
    await expect(card.locator('[data-note]')).toContainText('Strong technical fit — ping recruiter Monday.');

    await card.locator('.more-button').click();
    await page.locator('[data-edit-note]').click();
    await card.locator('[data-delete-note]').click();
    await confirmDialog(page);
    await expect(card.locator('[data-note-editor]')).toHaveCount(0);
    await expect.poll(() => savedNotes).toEqual(['Strong technical fit — ping recruiter Monday.', null]);
    await expect(card.locator('[data-note]')).toHaveCount(0);

    await card.locator('.more-button').click();
    await page.locator('[data-block-publisher]').click();
    await confirmDialog(page);
    await expect.poll(() => blockedPublisher).toBe('Nova ESN');
  });

  test('6. Offer Publisher Page renders KPIs for an unlinked publisher, Add to CRM link, and View All in Feed link', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/network/companies/lookup*', route => route.fulfill({ status: 204, body: '' }));
    await page.route('**/api/offers/publishers*', route =>
      route.fulfill({
        json: {
          name: 'Apex Consulting',
          client: null,
          blockId: null,
          openMissions: 14,
          missions: 20,
          republished: 5,
          medianRate: 780,
          medianOpenDays: 9,
          sites: [{ site: 'FREE_WORK', siteName: 'Free-Work', offers: 14 }],
          offers: [
            {
              id: 401,
              site: 'FREE_WORK',
              siteName: 'Free-Work',
              title: 'Principal Spring Boot Lead',
              city: 'Paris',
              rateMin: 750,
              rateMax: 820,
              publishedAt: '2027-01-01T10:00:00Z'
            }
          ]
        }
      })
    );

    await page.goto('/offers/publishers/Apex%20Consulting');
    await expect(page.locator('[data-publisher-page]')).toBeVisible();
    await expect(page.locator('[data-publisher-kpi="missions"]')).toContainText('14');
    await expect(page.locator('[data-publisher-no-client]')).toBeVisible();
    await expect(page.locator('[data-publisher-add-crm]')).toHaveAttribute('href', /\/clients\/new\?name=Apex.*type=esn/);
    await expect(page.locator('[data-publisher-offer="401"]')).toContainText('Principal Spring Boot Lead');
    await expect(page.locator('[data-publisher-view-all]').first()).toHaveAttribute('href', /\/offers\?q=Apex/);
  });

  test('7. Dashboard Autopilot Queue copies prepared pack & draft and edits-and-sends a follow-up draft', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/dashboard/stats*', route => route.fulfill({ json: emptyDashboardStats() }));
    await page.route('**/api/ai/autopilot', route =>
      route.fulfill({
        json: {
          on: true,
          offers: [
            { offerId: 501, title: 'Staff Java Lead', company: 'Acme Corp', goodFit: true, verdict: 'Strong match', dealBreakers: [] }
          ],
          packs: [
            {
              id: 601,
              offerId: 501,
              title: 'Staff Java Lead',
              company: 'Acme Corp',
              subject: 'Application — Staff Java Lead',
              message: 'Hello, I have 12 years of Java and Spring Boot experience.',
              screening: ['Available immediately'],
              rate: 820
            }
          ],
          drafts: [
            {
              id: 701,
              contactId: 301,
              contact: 'Claire Martin',
              company: 'Acme Corp',
              projectId: 42,
              answer: false,
              subject: 'Following up on Java Lead',
              body: 'Hi Claire, checking in on next steps.'
            }
          ]
        }
      })
    );
    await page.route('**/api/contacts/emails/status', route =>
      route.fulfill({ json: { available: true, from: 'workspace@indezy.test', sentLast24Hours: 0, dailyLimit: 50 } })
    );
    await page.route('**/api/contacts/301', route =>
      route.fulfill({ json: { id: 301, firstName: 'Claire', lastName: 'Martin', email: 'claire@acme.test', clientId: 10, freelanceId: 1 } })
    );
    await page.route('**/api/users/cv-profiles*', route => route.fulfill({ json: [] }));
    await page.route('**/api/users/cv/info', route => route.fulfill({ status: 204, body: '' }));

    let sentPayload: { subject?: string; body?: string } | null = null;
    await page.route('**/api/ai/autopilot/drafts/701/send', route => {
      sentPayload = route.request().postDataJSON() as { subject?: string; body?: string };
      return route.fulfill({ status: 204, body: '' });
    });

    await page.goto('/dashboard');
    await expect(page.locator('[data-autopilot-queue]')).toBeVisible();
    await expect(page.locator('[data-autopilot-summary]')).toBeVisible();
    await expect(page.locator('[data-autopilot-offer="501"]')).toBeVisible();
    await expect(page.locator('[data-autopilot-pack="601"]')).toBeVisible();
    await page.locator('[data-autopilot-pack="601"] summary').click();
    await expect(page.locator('[data-autopilot-pack-rate]')).toContainText('820');
    await page.locator('[data-autopilot-pack-copy]').click();

    await expect(page.locator('[data-autopilot-draft="701"]')).toBeVisible();
    await page.locator('[data-autopilot-copy]').click();
    await page.locator('[data-autopilot-edit="701"]').click();

    const dialog = page.locator('mat-dialog-container').last();
    await expect(dialog).toBeVisible();
    await dialog.locator('input[formcontrolname="subject"]').fill('Updated follow-up — Staff Java Lead');
    await dialog.locator('textarea[formcontrolname="body"]').fill('Hi Claire, confirming availability for next week.');
    await dialog.locator('button[type="submit"], mat-dialog-actions button[color="primary"]').last().click();

    await expect.poll(() => sentPayload).toMatchObject({
      subject: 'Updated follow-up — Staff Java Lead',
      body: 'Hi Claire, confirming availability for next week.'
    });
    await expect(page.locator('[data-autopilot-draft="701"]')).toHaveCount(0);
  });

  test('8. Profile Webhooks inline-edits an existing webhook URL and events and saves with version', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let webhook = {
      id: 15,
      url: 'https://hooks.example.test/indezy',
      events: ['INVOICE_ISSUED'],
      active: true,
      consecutiveFailures: 0,
      version: 4
    };
    let updateBody: { url?: string; events?: string[]; version?: number } | null = null;

    await page.route('**/api/users/webhooks', route =>
      route.fulfill({ json: [webhook] })
    );
    await page.route('**/api/users/webhooks/15', route => {
      if (route.request().method() === 'PUT') {
        updateBody = route.request().postDataJSON() as { url?: string; events?: string[]; version?: number };
        webhook = {
          ...webhook,
          url: updateBody.url ?? webhook.url,
          events: updateBody.events ?? webhook.events,
          version: 5
        };
        return route.fulfill({ json: webhook });
      }
      return route.continue();
    });

    await page.goto('/profile?tab=security');
    const card = page.locator('[data-webhooks]');
    await expect(card).toBeVisible();
    const row = card.locator('[data-webhook="15"]');
    await row.locator('[data-edit-webhook]').click();

    await expect(row.locator('[data-webhook-edit-form]')).toBeVisible();
    await row.locator('[data-edit-webhook-url]').fill('https://hooks.example.test/v2/events');
    await row.locator('[data-edit-event="QUOTE_ACCEPTED"] input').click();
    await row.locator('[data-save-webhook-edit]').click();

    await expect.poll(() => updateBody).toMatchObject({
      url: 'https://hooks.example.test/v2/events',
      version: 4
    });
    expect(updateBody?.events).toContain('INVOICE_ISSUED');
    expect(updateBody?.events).toContain('QUOTE_ACCEPTED');
    await expect(row.locator('.url')).toContainText('https://hooks.example.test/v2/events');
  });

  test('9. Profile Notifications toggles weekly digest sections and unified network notice channels', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let notifSettings = {
      weeklyReports: true,
      weeklyDigestSections: ['PIPELINE', 'OVERDUE_INVOICES', 'INTERVIEWS', 'FOLLOW_UPS'],
      newOffersBadge: true,
      bookingEmails: true,
      messageEmails: true,
      emailsAvailable: true,
      version: 2
    };
    let savedDigestSections: string[] | null = null;
    let savedNoticeChannels: { off?: string[]; emailed?: string[]; version?: number } | null = null;

    await page.route('**/api/users/notifications', route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        savedDigestSections = (body['weeklyDigestSections'] as string[]) ?? null;
        notifSettings = {
          ...notifSettings,
          weeklyDigestSections: savedDigestSections ?? notifSettings.weeklyDigestSections,
          version: notifSettings.version + 1
        };
        return route.fulfill({ json: notifSettings });
      }
      return route.fulfill({ json: notifSettings });
    });
    await page.route('**/api/network/notifications/settings', route => {
      if (route.request().method() === 'PUT') {
        savedNoticeChannels = route.request().postDataJSON() as { off?: string[]; emailed?: string[]; version?: number };
        return route.fulfill({ json: { off: savedNoticeChannels.off ?? [], emailed: savedNoticeChannels.emailed ?? [], version: 6 } });
      }
      return route.fulfill({ json: { off: ['LIKE'], emailed: ['MENTION'], version: 5 } });
    });

    await page.goto('/profile?tab=notifications');
    await expect(page.locator('[data-notifications]')).toBeVisible();
    await expect(page.locator('[data-digest-sections]')).toBeVisible();

    await page.locator('[data-digest-section="OVERDUE_INVOICES"] input').click();
    await expect.poll(() => savedDigestSections).toEqual(['PIPELINE', 'INTERVIEWS', 'FOLLOW_UPS']);

    await expect(page.locator('[data-unified-network-notices]')).toBeVisible();
    await page.locator('[data-unified-notice-channel="FOLLOW"] mat-button-toggle[value="EMAIL"] button').click();
    await expect.poll(() => savedNoticeChannels).not.toBeNull();
    expect(savedNoticeChannels?.emailed).toContain('FOLLOW');
    expect(savedNoticeChannels?.version).toBe(5);
  });

  test('10. Profile CV Share Dialog surfaces anonymity leak alert, creates link, copies URL, and resets via Create Another', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/users/cv-profiles*', route =>
      route.fulfill({
        json: [{ id: 21, name: 'Java Architect EN', language: 'EN', isDefault: true, archived: false, version: 1 }]
      })
    );
    const shares: Record<string, unknown>[] = [];
    let attempt = 0;
    await page.route('**/api/users/cv-shares', route => {
      if (route.request().method() === 'POST') {
        attempt += 1;
        if (attempt === 1) {
          return route.fulfill({
            status: 400,
            json: { message: 'The anonymized CV still names Acme Corp: summary, mission #1' }
          });
        }
        const createdShare = {
          id: 301,
          profileId: 21,
          recipient: 'Beta ESN',
          layout: 'NAMED',
          active: true,
          expiresAt: '2027-01-16T00:00:00Z',
          openCount: 0,
          downloadCount: 0,
          version: 1
        };
        shares.push(createdShare);
        return route.fulfill({ status: 201, json: { share: createdShare, token: 'share-secret-token-22' } });
      }
      return route.fulfill({ json: shares });
    });

    await page.goto('/profile');
    await expect(page.locator('[data-cv-profile="21"]')).toBeVisible();
    await page.locator('[data-cv-profile-menu="21"]').click();
    await page.locator('[data-cv-profile-share]').click();

    await expect(page.locator('[data-cv-share-recipient]')).toBeVisible();
    await page.locator('[data-cv-share-recipient]').fill('Beta ESN');
    await page.locator('[data-cv-share-layout] mat-button-toggle[value="ANONYMOUS"] button').click();
    await page.locator('[data-cv-share-create]').click();

    await expect(page.locator('[data-cv-share-leak]')).toContainText('Acme Corp');

    await page.locator('[data-cv-share-layout] mat-button-toggle[value="NAMED"] button').click();
    await page.locator('[data-cv-share-create]').click();

    await expect(page.locator('[data-cv-share-link]')).toBeVisible();
    await expect(page.locator('[data-cv-share-url]')).toHaveValue(/\/shared-cv#share-secret-token-22$/);
    await expect(page.locator('[data-cv-share-email]')).toHaveAttribute('href', /^mailto:/);
    await page.locator('[data-cv-share-copy]').click();

    await page.locator('[data-cv-share-another]').click();
    await expect(page.locator('[data-cv-share-recipient]')).toHaveValue('');
  });

  test('11. Contact List filters by DNC / never-contacted status, switches sort order, and clears empty state', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    await page.route('**/api/clients/by-freelance/1*', route =>
      route.fulfill({
        json: [
          { id: 10, companyName: 'Zeta Corp', freelanceId: 1 },
          { id: 11, companyName: 'Alpha Bank', freelanceId: 1 }
        ]
      })
    );
    await page.route('**/api/contacts/by-freelance/1*', route =>
      route.fulfill({
        json: [
          {
            id: 101,
            firstName: 'Zoe',
            lastName: 'Bernard',
            email: 'zoe@zeta.test',
            clientId: 10,
            clientName: 'Zeta Corp',
            doNotContact: true,
            lastInteractionAt: '2026-12-20T10:00:00Z',
            freelanceId: 1
          },
          {
            id: 102,
            firstName: 'Alice',
            lastName: 'Moreau',
            email: 'alice@alpha.test',
            clientId: 11,
            clientName: 'Alpha Bank',
            doNotContact: false,
            lastInteractionAt: null,
            freelanceId: 1
          }
        ]
      })
    );

    await page.goto('/contacts');
    await expect(page.getByText('Zoe Bernard')).toBeVisible();
    await expect(page.getByText('Alice Moreau')).toBeVisible();

    await page.locator('[data-contacts-status-filter]').click();
    await page.locator('mat-option[value="doNotContact"], mat-option').filter({ hasText: /Do not contact/i }).first().click();
    await expect(page.locator('[data-contact-dnc]')).toBeVisible();
    await expect(page.getByText('Alice Moreau')).toHaveCount(0);

    await page.locator('[data-contacts-status-filter]').click();
    await page.locator('mat-option').filter({ hasText: /Anonymized/i }).first().click();
    await expect(page.locator('[data-contacts-clear-empty]')).toBeVisible();
    await page.locator('[data-contacts-clear-empty]').click();

    await expect(page.getByText('Zoe Bernard')).toBeVisible();
    await expect(page.getByText('Alice Moreau')).toBeVisible();

    await page.locator('[data-contacts-sort]').click();
    await page.locator('mat-option').filter({ hasText: /^Client$/i }).first().click();
    const rows = page.locator('table.contacts-table tbody tr');
    await expect(rows.first()).toContainText('Alice Moreau');
  });

  test('12. Simulators Compare Tab toggles all 20 statuses, switches chart/table view, and opens formula inspector', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let compareRequests = 0;
    await page.route('**/api/simulators/scenarios*', route => route.fulfill({ json: [] }));
    await page.route('**/api/simulators/compare', route => {
      compareRequests += 1;
      const body = route.request().postDataJSON() as { statuses?: string[] } | null;
      const expanded = (body?.statuses?.length ?? 0) > 10;
      const results = expanded
        ? [
            makeSimResult('SASU_IS', 6800, 91000, 4),
            makeSimResult('EURL_IS', 7250, 94500, 4),
            makeSimResult('SELARL_IS', 6400, 86000, 4)
          ]
        : [
            makeSimResult('SASU_IS', 6800, 91000, 4),
            makeSimResult('EURL_IS', 7250, 94500, 4)
          ];
      return route.fulfill({ json: { results, bestByCash: 'EURL_IS', bestByWealth: 'EURL_IS' } });
    });

    await page.goto('/simulators');
    await expect(page.locator('[data-sim-tab-compare]')).toBeVisible();
    await expect(page.locator('[data-sim-compare-table]')).toBeVisible();
    await expect(page.locator('[data-sim-row="SASU_IS"]')).toBeVisible();
    await expect(page.locator('[data-sim-row="SELARL_IS"]')).toHaveCount(0);

    await page.locator('[data-sim-toggle-statuses]').click();
    await expect.poll(() => compareRequests).toBeGreaterThanOrEqual(2);
    await expect(page.locator('[data-sim-row="SELARL_IS"]')).toBeVisible();

    await page.locator('[data-sim-row="SELARL_IS"]').click();
    await expect(page.locator('[data-sim-inspector]')).toBeVisible();
    await expect(page.locator('[data-sim-protection-scorecard]')).toBeVisible();
    await expect(page.locator('[data-sim-inspector]')).toContainText('Corporate tax (IS 15%)');
  });
});
