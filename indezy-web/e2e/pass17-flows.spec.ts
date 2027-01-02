import { Page } from '@playwright/test';
import { expect, test } from './fixtures';
import { offer } from './helpers/offer-feed';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';

const AI_AVAILABLE = {
  available: true,
  reason: null,
  ownKey: false,
  model: null,
  spentUsd: 0.25,
  limitUsd: 2,
  models: {
    POSTING: 'claude-haiku-5-5',
    TRIAGE: 'claude-haiku-5-5',
    MESSAGE: 'claude-sonnet-5-5',
    DOSSIER: 'claude-sonnet-5-5',
    FIT: 'claude-opus-5-5',
    CHAT: 'claude-opus-5-5'
  }
};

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

test.describe('Pass 17 extended end-to-end flows', () => {
  test('1. AI Rate Negotiation prep dialog applies asked rate and saves note', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await page.route('**/api/ai/status', route => route.fulfill({ json: AI_AVAILABLE }));

    const project = {
      id: 42, version: 2, role: 'Java developer', status: 'INTERVIEW', clientId: 3, clientName: 'Acme',
      dailyRate: 650, askedDailyRate: 680, workMode: 'HYBRID', startDate: '2026-11-02', durationInMonths: 6,
      techStack: 'Java, Kafka', totalSteps: 1, completedSteps: 0, freelanceId: 1
    };
    let updatedRate: number | null = null;
    let savedNote = '';

    await page.route('**/api/projects/42', route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        updatedRate = Number(body['askedDailyRate']);
        return route.fulfill({ json: { ...project, askedDailyRate: updatedRate, version: 3 } });
      }
      return route.fulfill({ json: project });
    });
    await page.route('**/api/ai/negotiation/42*', route =>
      route.fulfill({
        json: {
          counterOffer: 720,
          walkAway: 660,
          marginEuros: 130,
          marginPercent: 18,
          marketMedian: 700,
          strategy: 'Anchor on Kafka production ownership and immediate availability.',
          arguments: ['8 years in JVM production systems', 'Zero ramp-up on Kafka Streams']
        }
      })
    );
    await page.route('**/api/projects/42/notes', route => {
      if (route.request().method() === 'POST') {
        const body = route.request().postDataJSON() as { content: string };
        savedNote = body.content;
        return route.fulfill({ status: 201, json: { id: 99, projectId: 42, content: savedNote, createdAt: '2026-11-01T10:00:00Z' } });
      }
      return route.fulfill({ json: [] });
    });

    await page.goto('/projects/42');
    await page.locator('[data-ai-negotiation-open]').click();

    const dialog = page.getByRole('dialog');
    await expect(dialog.locator('[data-ai-negotiation]')).toBeVisible();
    await expect(dialog.locator('[data-ai-negotiation-counter]')).toContainText('720');
    await expect(dialog).toContainText('Anchor on Kafka production ownership');

    await dialog.locator('[data-ai-negotiation-apply-rate]').click();
    await expect.poll(() => updatedRate).toBe(720);

    await dialog.locator('[data-ai-negotiation-note]').click();
    await expect.poll(() => savedNote).toContain('720');
  });

  test('2. AI Interview prep dialog appends questions to open step checklist and saves note', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await page.route('**/api/ai/status', route => route.fulfill({ json: AI_AVAILABLE }));

    let updatedChecklist: { text: string; done: boolean }[] = [];
    let savedNote = '';

    await page.route('**/api/ai/interview/42*', route =>
      route.fulfill({
        json: {
          technical: [{ question: 'How do you handle Kafka partition skew?', hint: 'Custom partitioner & key cardinality' }],
          behavioural: [{ question: 'Describe an incident you led to resolution.', hint: 'Use STAR structure' }],
          pitch: 'Staff Java architect specializing in event-driven platforms.',
          toAsk: ['What is the target deployment cadence?']
        }
      })
    );
    await page.route('**/api/interview-steps/1', route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as { checklist?: { text: string; done: boolean }[] };
        updatedChecklist = body.checklist ?? [];
        return route.fulfill({ json: { id: 1, title: 'Step 1', status: 'TO_PLAN', projectId: 42, checklist: updatedChecklist } });
      }
      return route.fulfill({ json: { id: 1, title: 'Step 1', status: 'TO_PLAN', projectId: 42, checklist: [] } });
    });
    await page.route('**/api/projects/42/notes', route => {
      if (route.request().method() === 'POST') {
        const body = route.request().postDataJSON() as { content: string };
        savedNote = body.content;
        return route.fulfill({ status: 201, json: { id: 100, projectId: 42, content: savedNote, createdAt: '2026-11-01T10:00:00Z' } });
      }
      return route.fulfill({ json: [] });
    });

    await page.goto('/projects/42');
    await page.locator('[data-ai-interview-open]').click();

    const dialog = page.getByRole('dialog');
    await expect(dialog.locator('[data-ai-interview]')).toBeVisible();
    await expect(dialog.locator('[data-ai-interview-pitch]')).toContainText('Staff Java architect');

    await dialog.locator('[data-ai-interview-checklist]').click();
    await expect.poll(() => updatedChecklist.length).toBeGreaterThan(0);

    await dialog.locator('[data-ai-interview-note]').click();
    await expect.poll(() => savedNote).toContain('Kafka partition skew');
  });

  test('3. Interview Cheat Sheet loads brief and saves live notes with @Version', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let patchedNotes: { notes: string; version: number | null } | null = null;
    await page.route('**/api/projects/42/interview-brief/11', route =>
      route.fulfill({
        json: {
          projectId: 42,
          projectRole: 'Java developer',
          dailyRate: 650,
          askedDailyRate: 700,
          workMode: 'HYBRID',
          place: 'Lyon',
          techStack: 'Java 25, Kafka',
          description: 'Core payment ledger modernization.',
          advantages: 'Flexible remote schedule',
          client: { name: 'Acme', city: 'Lyon', domain: 'Fintech', notes: 'Fast hiring loop' },
          middleman: null,
          step: {
            id: 11,
            title: 'Architecture Deep Dive',
            date: '2026-11-05T14:00:00',
            status: 'PLANNED',
            notes: 'Review idempotency keys.',
            version: 4,
            checklist: [{ text: 'Prepare Kafka diagram', done: false }]
          },
          cvs: [{ kind: 'VERSION', id: 7, name: 'Java Architect CV', language: 'EN' }],
          peerInsights: [
            {
              companyName: 'Acme',
              interviewOverall: 4.5,
              reviewCount: 6,
              snippets: [{ processTags: ['FAST_PROCESS'], text: 'Pragmatic panel.', advice: 'Focus on observability.' }]
            }
          ],
          contacts: [{ id: 2, firstName: 'Alice', lastName: 'Martin', jobTitle: 'VP Engineering', companyName: 'Acme', phone: '+33600000001' }],
          recentInteractions: [{ id: 30, occurredOn: '2026-10-20', channel: 'EMAIL', contactName: 'Alice Martin', summary: 'Confirmed slot' }]
        }
      })
    );
    await page.route('**/api/interview-steps/11/notes', route => {
      if (route.request().method() === 'PATCH') {
        patchedNotes = route.request().postDataJSON() as { notes: string; version: number | null };
        return route.fulfill({
          json: {
            id: 11, title: 'Architecture Deep Dive', date: '2026-11-05T14:00:00', status: 'PLANNED',
            notes: patchedNotes.notes, version: 5, checklist: [{ text: 'Prepare Kafka diagram', done: false }]
          }
        });
      }
      return route.fulfill({ status: 405 });
    });

    await page.goto('/projects/42/interview-prep/11');
    const sheet = page.locator('[data-interview-cheat-sheet]');
    await expect(sheet).toContainText('Java developer — Architecture Deep Dive');
    await expect(sheet.locator('[data-brief-cvs]')).toContainText('Java Architect CV');
    await expect(sheet.locator('[data-brief-peer-insights]')).toContainText('Pragmatic panel.');

    const textarea = sheet.locator('textarea[name="liveNotes"]');
    await textarea.fill('Review idempotency keys + circuit breaker thresholds.');
    await sheet.locator('.actions-row button').click();

    await expect.poll(() => patchedNotes).toEqual({
      notes: 'Review idempotency keys + circuit breaker thresholds.',
      version: 4
    });
  });

  test('4. Project Referral edit and confirmed remove', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let referralView: Record<string, unknown> | null = {
      referral: {
        referrer: 'Marc Lefevre',
        direction: 'I_PAY',
        bonusKind: 'FIXED',
        bonusAmount: 500,
        status: 'DUE',
        paidOn: null,
        note: 'Initial co-optation'
      },
      bonus: 500,
      workedDays: 10,
      earned: 6500
    };
    let savedPayload: Record<string, unknown> | null = null;
    let deleted = false;

    await page.route('**/api/projects/42/referral', route => {
      const method = route.request().method();
      if (method === 'GET') {
        return referralView ? route.fulfill({ json: referralView }) : route.fulfill({ status: 204 });
      }
      if (method === 'PUT') {
        savedPayload = route.request().postDataJSON() as Record<string, unknown>;
        referralView = {
          referral: savedPayload,
          bonus: Number(savedPayload['bonusAmount'] ?? 0),
          workedDays: 10,
          earned: 6500
        };
        return route.fulfill({ json: referralView });
      }
      if (method === 'DELETE') {
        deleted = true;
        referralView = null;
        return route.fulfill({ status: 204 });
      }
      return route.fulfill({ status: 405 });
    });

    await page.goto('/projects/42');
    const card = page.locator('[data-referral]');
    await expect(card.locator('[data-referral-who]')).toContainText('Marc Lefevre');

    await card.locator('[data-referral-edit]').click();
    await card.locator('[data-referral-referrer]').fill('Sophie Laurent');
    await card.locator('[data-referral-amount]').fill('750');
    await card.locator('[data-referral-save]').click();

    await expect.poll(() => savedPayload?.['referrer']).toBe('Sophie Laurent');
    await expect(card.locator('[data-referral-who]')).toContainText('Sophie Laurent');

    await card.locator('[data-referral-remove]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();

    await expect.poll(() => deleted).toBe(true);
    await expect(card.locator('[data-referral-add]')).toBeVisible();
  });

  test('5. Client Reviews report peer review and confirmed delete own interview review', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let reportPayload: Record<string, unknown> | null = null;
    let deletedTrack: string | null = null;
    let hasMineInterview = true;

    const buildCompanyReviews = () => ({
      companyKey: 'siren-123456789',
      companyName: 'Acme',
      kind: 'CLIENT',
      count: hasMineInterview ? 2 : 1,
      missionCount: 1,
      interviewCount: hasMineInterview ? 1 : 0,
      paymentAverage: 4.5,
      processAverage: 4.0,
      rateAverage: 4.2,
      missionAverages: { payment: 4.5, process: 4.0, rate: 4.2, wouldWorkAgainPercent: 100 },
      interviewAverages: hasMineInterview ? { processSpeed: 4.0, communication: 4.0, rateTransparency: 4.0, technicalRelevance: 4.5 } : null,
      canReview: true,
      canReviewInterview: true,
      mine: null,
      mineInterview: hasMineInterview
        ? { id: 502, track: 'INTERVIEW', status: 'PUBLISHED', processRating: 4, rateRating: 4, text: 'Clear technical round.', heldReasons: [] }
        : null,
      reviews: [
        {
          id: 501, track: 'MISSION', mine: false, paymentRating: 4, processRating: 4, rateRating: 4,
          text: 'Solid engineering culture and on-time invoicing.', updatedAt: '2026-10-01T10:00:00Z', helpfulCount: 2, helpfulVotedByMe: false
        },
        ...(hasMineInterview
          ? [{
              id: 502, track: 'INTERVIEW', mine: true, processRating: 4, rateRating: 4, communicationRating: 4, technicalRelevanceRating: 5,
              text: 'Clear technical round.', updatedAt: '2026-10-05T10:00:00Z', helpfulCount: 0, helpfulVotedByMe: false
            }]
          : [])
      ]
    });

    await page.route('**/api/network/reviews/nudges', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/reviews/client/3*', route => {
      if (route.request().method() === 'DELETE') {
        deletedTrack = new URL(route.request().url()).searchParams.get('track');
        hasMineInterview = false;
        return route.fulfill({ status: 204 });
      }
      return route.fulfill({ json: buildCompanyReviews() });
    });
    await page.route('**/api/network/reviews/501/report', route => {
      reportPayload = route.request().postDataJSON() as Record<string, unknown>;
      return route.fulfill({ status: 204 });
    });

    await page.goto('/clients/3');
    const reviews = page.locator('[data-client-reviews]');
    await expect(reviews.locator('[data-review="501"]')).toBeVisible();

    await reviews.locator('[data-review="501"] [data-report-review]').click();
    await page.locator('[data-report-reason]').click();
    await page.locator('[data-report-option="SPAM"]').click();
    await page.locator('[data-report-details]').fill('Duplicate promotional blurb.');
    await page.locator('[data-report-send]').click();

    await expect.poll(() => reportPayload).toEqual({ reason: 'SPAM', details: 'Duplicate promotional blurb.' });

    await reviews.locator('[data-delete-interview-review]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();

    await expect.poll(() => deletedTrack).toBe('INTERVIEW');
    await expect(reviews.locator('[data-review="502"]')).toHaveCount(0);
  });

  test('6. Company Reputation Hub adds a company to CRM', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let addToCrmBody: Record<string, unknown> | null = null;
    const summary = {
      companyKey: 'siren-552081317',
      companyName: 'Zenika',
      siren: '552081317',
      kind: 'ESN',
      reviewCount: 4,
      missionCount: 3,
      interviewCount: 1,
      missionOverall: 4.4,
      paymentAverage: 4.6,
      rateAverage: 4.2,
      interviewOverall: 4.3,
      wouldWorkAgainPercent: 92,
      verifiedBillingCount: 2,
      paymentDays: 30,
      marginLow: 15,
      marginHigh: 18,
      offerRate: 60,
      negativeSignalCount: 0,
      topRedFlags: [],
      inMyCrm: false,
      myClientId: null
    };

    await page.route('**/api/network/companies/watchlist', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/companies/siren-552081317', route =>
      route.fulfill({
        json: {
          summary,
          missionAverages: { payment: 4.6, process: 4.3, rate: 4.2, wouldWorkAgainPercent: 92 },
          interviewAverages: { processSpeed: 4.3, communication: 4.4, rateTransparency: 4.2, technicalRelevance: 4.3 },
          trend: null,
          tjmBrackets: [],
          reviews: [],
          esnScorecard: null,
          openData: null,
          externalLinks: []
        }
      })
    );
    await page.route('**/api/network/companies/add-to-crm', route => {
      addToCrmBody = route.request().postDataJSON() as Record<string, unknown>;
      return route.fulfill({ status: 201, json: { clientId: 88, companyName: 'Zenika', created: true } });
    });

    await page.goto('/network/companies/siren-552081317');
    await expect(page.locator('[data-company-profile]')).toContainText('Zenika');
    await page.locator('[data-add-to-crm]').click();

    await expect.poll(() => addToCrmBody?.['companyName']).toBe('Zenika');
    await expect(page.locator('[data-open-crm-client]')).toHaveAttribute('href', /\/clients\/88$/);
  });

  test('7. Network Post Comments confirmed delete own comment and report peer comment', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let deletedComment = false;
    let reportPayload: Record<string, unknown> | null = null;

    const post = {
      id: 901,
      author: PEER_CARD,
      kind: 'POST',
      text: 'Anyone hiring Java architects in Lyon?',
      tags: ['java'],
      createdAt: '2026-10-15T10:00:00Z',
      own: false,
      likes: 2,
      liked: false,
      comments: 2,
      reposts: 0,
      reposted: false,
      bookmarked: false,
      commentsClosed: false,
      repostsOff: false,
      images: [],
      files: [],
      reactions: []
    };

    await page.route('**/api/network/feed?*', route => route.fulfill({ json: { posts: [post], page: 0, more: false } }));
    await page.route('**/api/network/posts/901/comments', route =>
      route.fulfill({
        json: [
          ...(deletedComment
            ? []
            : [{ id: 301, author: ME_CARD, text: 'I am available next month!', createdAt: '2026-10-15T10:05:00Z', own: true, likes: 0, liked: false, pinned: false, hidden: false, replies: [] }]),
          { id: 302, author: PEER_CARD, text: 'Suspicious off-topic link.', createdAt: '2026-10-15T10:06:00Z', own: false, likes: 0, liked: false, pinned: false, hidden: false, replies: [] }
        ]
      })
    );
    await page.route('**/api/network/comments/301', route => {
      if (route.request().method() === 'DELETE') {
        deletedComment = true;
        return route.fulfill({ status: 204 });
      }
      return route.fulfill({ status: 405 });
    });
    await page.route('**/api/network/comments/302/report', route => {
      reportPayload = route.request().postDataJSON() as Record<string, unknown>;
      return route.fulfill({ status: 204 });
    });

    await page.goto('/network');
    await page.locator('[data-post="901"] [data-show-comments]').click();
    await expect(page.locator('[data-comment="301"]')).toBeVisible();
    await expect(page.locator('[data-comment="302"]')).toBeVisible();

    // Confirmed delete own comment
    await page.locator('[data-comment="301"] [data-comment-actions]').click();
    await page.locator('[data-comment-delete]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();

    await expect.poll(() => deletedComment).toBe(true);
    await expect(page.locator('[data-comment="301"]')).toHaveCount(0);

    // Report peer comment
    await page.locator('[data-comment="302"] [data-comment-actions]').click();
    await page.locator('[data-comment-report]').click();
    await page.locator('[data-report-reason]').click();
    await page.locator('[data-report-option="SPAM"]').click();
    await page.locator('[data-report-send]').click();

    await expect.poll(() => reportPayload).toEqual({ reason: 'SPAM', details: null });
  });

  test('8. Network Direct Messages decline request and share feed offer card', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let declinedRequest = false;
    let sharedMessageBody: Record<string, unknown> | null = null;

    const requestConversation = {
      id: 700,
      with: PEER_CARD,
      group: null,
      unread: 1,
      muted: false,
      archived: false,
      online: true,
      closed: 'REQUEST_RECEIVED',
      lastMessageAt: '2026-10-18T10:00:00Z',
      last: { mine: false, text: 'Hello, quick outreach!', deleted: false, sentAt: '2026-10-18T10:00:00Z' }
    };
    const inboxConversation = {
      id: 701,
      with: PEER_CARD,
      group: null,
      unread: 0,
      muted: false,
      archived: false,
      online: true,
      closed: null,
      lastMessageAt: '2026-10-18T11:00:00Z',
      last: { mine: false, text: 'Got any Java leads?', deleted: false, sentAt: '2026-10-18T11:00:00Z' }
    };

    await page.route('**/api/network/conversations/requests', route =>
      route.fulfill({ json: declinedRequest ? [] : [requestConversation] })
    );
    await page.route('**/api/network/conversations?*', route => route.fulfill({ json: [inboxConversation] }));
    await page.route('**/api/network/conversations/700', route =>
      route.fulfill({
        json: {
          conversation: requestConversation,
          messages: [{
            id: 1, mine: false, from: PEER_CARD, text: 'Hello, quick outreach!', sentAt: '2026-10-18T10:00:00Z',
            edited: false, deleted: false, editable: false, replyTo: null, reactions: [], myReaction: null, card: null
          }],
          more: false
        }
      })
    );
    await page.route('**/api/network/conversations/700/request*', route => {
      if (route.request().method() === 'DELETE') {
        declinedRequest = true;
        return route.fulfill({ status: 204 });
      }
      return route.fulfill({ status: 405 });
    });
    await page.route('**/api/network/conversations/701', route =>
      route.fulfill({
        json: {
          conversation: inboxConversation,
          messages: [{
            id: 2, mine: false, from: PEER_CARD, text: 'Got any Java leads?', sentAt: '2026-10-18T11:00:00Z',
            edited: false, deleted: false, editable: false, replyTo: null, reactions: [], myReaction: null, card: null
          }],
          more: false
        }
      })
    );
    await page.route('**/api/network/conversations/701/read', route => route.fulfill({ json: inboxConversation }));
    await page.route('**/api/network/conversations/701/messages', route => {
      sharedMessageBody = route.request().postDataJSON() as Record<string, unknown>;
      return route.fulfill({
        status: 201,
        json: {
          id: 3,
          mine: true,
          from: null,
          text: String(sharedMessageBody['text'] ?? ''),
          sentAt: '2026-10-18T11:05:00Z',
          edited: false,
          deleted: false,
          editable: true,
          replyTo: null,
          reactions: [],
          myReaction: null,
          card: { role: 'Senior Kafka Engineer', dailyRate: 700, city: 'Paris', startDate: null, remoteDaysPerMonth: 20, stack: ['Kafka'], takenProjectId: null }
        }
      });
    });
    await page.route(/\/api\/offers(\?.*)?$/, route =>
      route.fulfill({
        json: {
          content: [{ ...offer(55), id: 55, title: 'Senior Kafka Engineer', rateMin: 650, rateMax: 700 }],
          page: 0, size: 15, totalElements: 1, totalPages: 1, distanceAvailable: false, matchAvailable: false
        }
      })
    );

    await page.goto('/network/messages');
    await page.locator('[data-messages-requests]').click();
    await page.locator('[data-conversation="700"]').click();
    await expect(page.locator('[data-thread-request]')).toBeVisible();
    await page.locator('[data-request-decline]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();
    await expect.poll(() => declinedRequest).toBe(true);

    // Switch back to inbox and share a feed offer card
    await page.locator('[data-messages-inbox]').click();
    await page.locator('[data-conversation="701"]').click();
    await page.locator('[data-thread-share]').click();
    await expect(page.locator('[data-share-feed-header]')).toBeVisible();
    await page.locator('[data-share-offer="55"]').click();

    await expect.poll(() => sharedMessageBody?.['offerId']).toBe(55);
  });

  test('9. Offer Feed bulk mark seen/unseen and bulk import', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const offersList = [
      { ...offer(101), id: 101, title: 'Java 25 Architect', seen: false, saved: false, hidden: false },
      { ...offer(102), id: 102, title: 'Spring Boot Lead', seen: false, saved: false, hidden: false }
    ];
    const statePayloads: Record<string, unknown>[] = [];
    let bulkImportPayload: Record<string, unknown> | null = null;

    await page.route(/\/api\/offers(\?.*)?$/, route =>
      route.fulfill({
        json: {
          content: offersList,
          page: 0, size: 20, totalElements: 2, totalPages: 1, distanceAvailable: false, matchAvailable: false
        }
      })
    );
    await page.route('**/api/offers/states', route => {
      const body = route.request().postDataJSON() as Record<string, unknown>;
      statePayloads.push(body);
      const ids = body['offerIds'] as number[];
      return route.fulfill({
        json: ids.map(offerId => ({ offerId, seen: Boolean(body['seen']), saved: false, hidden: false, version: 1 }))
      });
    });
    await page.route('**/api/offers/import', route => {
      bulkImportPayload = route.request().postDataJSON() as Record<string, unknown>;
      return route.fulfill({
        json: {
          imported: [{ offerId: 101, projectId: 201 }, { offerId: 102, projectId: 202 }],
          alreadyInPipeline: [],
          missing: []
        }
      });
    });

    await page.goto('/offers');
    const checkboxes = page.locator('[data-offer-item] [data-select] input[type="checkbox"]');
    await expect(checkboxes).toHaveCount(2);
    await checkboxes.nth(0).check();
    await checkboxes.nth(1).check();

    const bar = page.locator('[data-selection-bar]');
    await expect(bar).toBeVisible();

    await bar.locator('[data-bulk-seen]').click();
    await expect.poll(() => statePayloads.length).toBe(1);
    expect(statePayloads[0]).toEqual({ offerIds: [101, 102], seen: true });

    // Re-select after bulk action clears the selection bar
    await checkboxes.nth(0).check();
    await checkboxes.nth(1).check();
    await bar.locator('[data-bulk-unseen]').click();
    await expect.poll(() => statePayloads.length).toBe(2);
    expect(statePayloads[1]).toEqual({ offerIds: [101, 102], seen: false });

    await checkboxes.nth(0).check();
    await checkboxes.nth(1).check();
    await bar.locator('[data-bulk-add]').click();
    await expect.poll(() => bulkImportPayload).toEqual({ offerIds: [101, 102] });
  });

  test('10. Profile Email Templates clone built-in and toggle live preview', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let createdTemplate: Record<string, unknown> | null = null;
    await page.route('**/api/email-templates', route => {
      if (route.request().method() === 'POST') {
        createdTemplate = route.request().postDataJSON() as Record<string, unknown>;
        return route.fulfill({ status: 201, json: { id: 81, ...createdTemplate } });
      }
      return route.fulfill({ json: [] });
    });

    await page.goto('/profile');
    await page.getByRole('tab', { name: 'Emails' }).click();

    await page.locator('[data-clone-builtin-template]').click();
    await page.locator('[data-clone-key]').first().click();

    await expect(page.locator('.template-form')).toBeVisible();
    await page.locator('[data-email-template-preview-toggle]').click();
    await expect(page.locator('[data-email-template-preview]')).toBeVisible();

    await page.locator('.template-form button[type="submit"]').click();
    await expect.poll(() => createdTemplate !== null).toBe(true);
    await expect(page.locator('.email-templates .template')).toHaveCount(1);
  });

  test('11. Profile Billing Word Templates quote preview and confirmed remove', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let quotePreviewCalled = false;
    let quoteRemoved = false;

    await page.route('**/api/users/billing/templates/placeholders', route => route.fulfill({ json: ['document.number'] }));
    await page.route('**/api/users/billing/templates', route =>
      route.fulfill({
        json: quoteRemoved
          ? []
          : [{ kind: 'QUOTE', fileName: 'quote-custom.docx', uploadedAt: '2026-11-23T10:00:00', found: ['document.number'], unknown: [], missing: [] }]
      })
    );
    await page.route('**/api/quotes/template-preview', route => {
      quotePreviewCalled = true;
      return route.fulfill({
        body: 'PK',
        contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document'
      });
    });
    await page.route('**/api/users/billing/templates/QUOTE', route => {
      if (route.request().method() === 'DELETE') {
        quoteRemoved = true;
        return route.fulfill({ status: 204 });
      }
      return route.fulfill({ status: 405 });
    });

    await page.goto('/profile');
    await page.getByRole('tab', { name: 'Billing' }).click();

    const section = page.locator('[data-billing-templates]');
    await expect(section.locator('[data-billing-template="QUOTE"]')).toContainText('quote-custom.docx');

    const download = page.waitForEvent('download');
    await section.locator('[data-billing-template-preview="QUOTE"]').click();
    await download;
    expect(quotePreviewCalled).toBe(true);

    await section.locator('[data-billing-template-remove="QUOTE"]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();

    await expect.poll(() => quoteRemoved).toBe(true);
    await expect(section.locator('[data-billing-template-remove="QUOTE"]')).toHaveCount(0);
  });

  test('12. Profile Testimonials hides approved testimonial and confirms delete', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const futureExpiry = new Date(Date.now() + 30 * 86_400_000).toISOString();
    let statusBody: Record<string, unknown> | null = null;
    let deletedId: number | null = null;

    await page.route('**/api/testimonials', route =>
      route.fulfill({
        json: [
          {
            id: 61,
            version: 3,
            recipientName: 'Claire Moreau',
            authorName: 'Claire Moreau',
            authorTitle: 'Head of Engineering',
            text: 'Delivered our platform migration ahead of schedule.',
            status: 'APPROVED',
            expiresAt: futureExpiry,
            receivedAt: '2026-10-12T10:00:00Z'
          }
        ]
      })
    );
    await page.route('**/api/testimonials/61/status', route => {
      statusBody = route.request().postDataJSON() as Record<string, unknown>;
      return route.fulfill({
        json: {
          id: 61,
          version: 4,
          recipientName: 'Claire Moreau',
          authorName: 'Claire Moreau',
          authorTitle: 'Head of Engineering',
          text: 'Delivered our platform migration ahead of schedule.',
          status: 'HIDDEN',
          expiresAt: futureExpiry,
          receivedAt: '2026-10-12T10:00:00Z'
        }
      });
    });
    await page.route('**/api/testimonials/61', route => {
      if (route.request().method() === 'DELETE') {
        deletedId = 61;
        return route.fulfill({ status: 204 });
      }
      return route.fulfill({ status: 405 });
    });

    await page.goto('/profile');
    await page.getByRole('tab', { name: 'Public profile' }).click();

    const card = page.locator('[data-testimonial="61"]');
    await expect(card).toBeVisible();
    await card.locator('[data-hide-testimonial]').click();
    await expect.poll(() => statusBody).toEqual({ status: 'HIDDEN', version: 3 });
    await expect(card.locator('[data-approve-testimonial]')).toBeVisible();

    await card.locator('[data-delete-testimonial]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();

    await expect.poll(() => deletedId).toBe(61);
    await expect(card).toHaveCount(0);
  });
});
