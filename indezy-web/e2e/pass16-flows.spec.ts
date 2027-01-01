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

const THIRD_CARD = {
  handle: 'lucas_m',
  firstName: 'Lucas',
  lastName: 'Martin',
  avatar: null,
  headline: 'Cloud Architect',
  stack: ['Kubernetes', 'Go'],
  city: 'Nantes',
  remote: true,
  availability: 'AVAILABLE',
  availabilityDate: null,
  languages: ['French'],
  verified: false
};

const FAKE_PDF = Buffer.from('%PDF-1.4\n1 0 obj << /Type /Catalog >> endobj\n%%EOF', 'utf8');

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

test.describe('Pass 16 extended end-to-end flows', () => {
  test('1. Invoice draft edit forwards @Version and updates the row', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const draftInvoice = {
      id: 410,
      version: 3,
      kind: 'INVOICE',
      status: 'DRAFT',
      number: null,
      clientId: 10,
      clientName: 'Acme Corp',
      projectId: 1,
      projectRole: 'Staff Architect',
      language: 'FR',
      currency: 'EUR',
      periodStart: '2026-04-01',
      periodEnd: '2026-04-30',
      subtotal: 12000,
      vat: 2400,
      total: 14400,
      remainingAmount: 14400,
      overdue: false,
      lines: [{ description: 'April consulting', quantity: 20, unitPrice: 600, vatRate: 20 }],
      notes: 'Initial note',
      createdAt: '2026-04-30T10:00:00Z'
    };

    let putBody: Record<string, unknown> | null = null;
    await page.route('**/api/invoices/by-freelance/*', route => route.fulfill({ json: [draftInvoice] }));
    await page.route('**/api/invoices/invoiceable-reports', route => route.fulfill({ json: [] }));
    await page.route('**/api/billing/identity', route =>
      route.fulfill({ json: { vatExempt: false, vatRate: 20, siret: '12345678900011', invoiceNotes: '' } })
    );
    await page.route('**/api/expenses*', route => route.fulfill({ json: [] }));
    await page.route('**/api/clients*', route =>
      route.fulfill({ json: [{ id: 10, companyName: 'Acme Corp', city: 'Paris', isFinal: true, freelanceId: 1 }] })
    );
    await page.route('**/api/projects/by-freelance/*', route =>
      route.fulfill({ json: [{ id: 1, role: 'Staff Architect', clientId: 10, clientName: 'Acme Corp', status: 'WON', dailyRate: 600, freelanceId: 1 }] })
    );
    await page.route('**/api/invoices/410', async route => {
      if (route.request().method() === 'PUT') {
        putBody = route.request().postDataJSON() as Record<string, unknown>;
        return route.fulfill({
          json: {
            ...draftInvoice,
            version: 4,
            subtotal: 12600,
            vat: 2520,
            total: 15120,
            remainingAmount: 15120,
            lines: [{ description: 'April consulting revised', quantity: 21, unitPrice: 600, vatRate: 20 }]
          }
        });
      }
      return route.fulfill({ json: draftInvoice });
    });

    await page.goto('/invoices');
    await expect(page.getByText('Acme Corp')).toBeVisible();

    await page.locator('ul.list li button[aria-haspopup="menu"]').first().click();
    await page.getByRole('menuitem', { name: /edit/i }).click();

    const dialog = page.locator('mat-dialog-container');
    await expect(dialog).toBeVisible();
    await dialog.locator('[data-line="0"] textarea[formcontrolname="description"]').fill('April consulting revised');
    await dialog.locator('[data-line="0"] input[formcontrolname="quantity"]').fill('21');
    await dialog.locator('mat-dialog-actions button[type="submit"], mat-dialog-actions button.mat-primary, mat-dialog-actions button').last().click();

    await expect.poll(() => putBody?.['version']).toBe(3);
    expect((putBody?.['lines'] as { description: string; quantity: number }[])[0]).toMatchObject({
      description: 'April consulting revised',
      quantity: 21
    });
    await expect(page.getByText(/15,120\.00/)).toBeVisible();
  });

  test('2. Profile CV audit dialog checks ANONYMOUS and NAMED layouts', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const auditCalls: string[] = [];
    await page.route('**/api/users/cv-profiles', route =>
      route.fulfill({
        json: [
          {
            id: 77,
            name: 'Java Cloud Architect',
            language: 'EN',
            isDefault: true,
            archived: false,
            headline: 'Staff Java Architect',
            summary: '12 years building cloud platforms.',
            skills: ['Java', 'Kubernetes'],
            hiddenMissionIds: [],
            hiddenPositionIds: [],
            positionOverrides: {},
            missionOverrides: {},
            changes: []
          }
        ]
      })
    );
    await page.route('**/api/users/cv-profiles/77/audit*', route => {
      const url = new URL(route.request().url());
      const layout = url.searchParams.get('layout') ?? 'ANONYMOUS';
      auditCalls.push(layout);
      return route.fulfill({
        json: layout === 'ANONYMOUS'
          ? {
            pages: 2,
            findings: [{ severity: 'WARNING', check: 'CLIENT_NAME_LEAK', block: 'Summary', detail: 'Acme Corp' }]
          }
          : { pages: 2, findings: [] }
      });
    });

    await page.goto('/profile?tab=career');
    await expect(page.locator('[data-cv-profile="77"]')).toBeVisible();

    await page.locator('[data-cv-profile-menu="77"]').click();
    await page.locator('[data-cv-profile-audit]').click();

    await expect(page.locator('[data-cv-audit-pages]')).toBeVisible();
    await expect(page.locator('[data-cv-audit-finding="CLIENT_NAME_LEAK"]')).toBeVisible();
    expect(auditCalls).toContain('ANONYMOUS');

    await page.locator('[data-cv-audit-layout] mat-button-toggle[value="NAMED"] button').click();
    await expect.poll(() => auditCalls.includes('NAMED')).toBe(true);
    await expect(page.locator('[data-cv-audit-clean]')).toBeVisible();
  });

  test('3. Offer application withdrawal removes applied state on offer page', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const offer = {
      id: 88,
      title: 'Principal Spring Boot Engineer',
      company: 'CloudWave ESN',
      siteName: 'Free-Work',
      url: 'https://example.com/offers/88',
      dailyRateMin: 700,
      dailyRateMax: 780,
      city: 'Paris',
      workMode: 'HYBRID',
      remoteDaysPerWeek: 3,
      skills: ['Java', 'Spring Boot'],
      description: 'Lead backend modernization.',
      saved: false,
      hidden: false,
      application: { appliedOn: '2026-04-20', via: 'EMAIL' }
    };

    let withdrew = false;
    await page.route('**/api/users/capabilities', route =>
      route.fulfill({ json: { admin: false, features: { SOCIAL_NETWORK: true, OFFER_FEED: true, PUBLIC_PROFILES: true } } })
    );
    await page.route('**/api/offers/88', route => route.fulfill({ json: offer }));
    await page.route('**/api/offers/88/verdict*', route => route.fulfill({ status: 404 }));
    await page.route('**/api/offers/88/cluster*', route => route.fulfill({ status: 404 }));
    await page.route('**/api/offers/88/seen', route => route.fulfill({ status: 204 }));
    await page.route('**/api/offers/88/application', route => {
      if (route.request().method() === 'DELETE') {
        withdrew = true;
        return route.fulfill({ json: { offerId: 88, saved: false, hidden: false, seen: true } });
      }
      return route.fulfill({ status: 200, json: offer.application });
    });
    await page.route('**/api/users/cv-profiles', route => route.fulfill({ json: [] }));

    await page.goto('/offers/88');
    await expect(page.locator('[data-open-offer]')).toBeVisible();

    await page.locator('app-offer-card button.more-button').click();
    await expect(page.locator('[data-withdraw]')).toBeVisible();
    await page.locator('[data-withdraw]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();

    await expect.poll(() => withdrew).toBe(true);
    await page.locator('app-offer-card button.more-button').click();
    await expect(page.locator('[data-apply]')).toBeVisible();
  });

  test('4. Offer page AI tailored dossier reviews and downloads PDF', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const offer = {
      id: 89,
      title: 'Lead Angular Architect',
      company: 'NovaDigital',
      siteName: 'Malt',
      url: 'https://example.com/offers/89',
      dailyRateMin: 720,
      dailyRateMax: 800,
      city: 'Lyon',
      workMode: 'REMOTE',
      skills: ['Angular', 'TypeScript'],
      description: 'Architect a design system.',
      saved: false,
      hidden: false
    };

    let reviewCalled = false;
    let pdfPayload: Record<string, unknown> | null = null;

    await page.route('**/api/users/capabilities', route =>
      route.fulfill({ json: { admin: false, features: { SOCIAL_NETWORK: true, OFFER_FEED: true, PUBLIC_PROFILES: true } } })
    );
    await page.route('**/api/offers/89', route => route.fulfill({ json: offer }));
    await page.route('**/api/offers/89/verdict*', route => route.fulfill({ status: 404 }));
    await page.route('**/api/offers/89/cluster*', route => route.fulfill({ status: 404 }));
    await page.route('**/api/offers/89/seen', route => route.fulfill({ status: 204 }));
    await page.route('**/api/users/cv-profiles', route => route.fulfill({ json: [] }));
    await page.route('**/api/users/cv', route => route.fulfill({ status: 404 }));
    await page.route('**/api/ai/status', route => route.fulfill({ json: { enabled: true, configured: true, available: true, model: 'claude-sonnet' } }));
    await page.route('**/api/ai/offers/89/dossier/review*', route => {
      reviewCalled = true;
      return route.fulfill({
        json: {
          headline: { before: 'Staff Java Architect', after: 'Principal Angular & Design System Architect' },
          summary: { before: 'General full-stack summary.', after: 'Tailored summary highlighting Angular 22 and design systems.' },
          skillsBefore: ['Java', 'Angular'],
          skills: ['Angular', 'TypeScript', 'RxJS'],
          positions: [],
          missions: [],
          coverage: null
        }
      });
    });
    await page.route('**/api/ai/cv/pdf*', route => {
      pdfPayload = route.request().postDataJSON() as Record<string, unknown>;
      return route.fulfill({ status: 200, contentType: 'application/pdf', body: FAKE_PDF });
    });

    await page.goto('/offers/89');
    await expect(page.locator('[data-dossier="offer"]')).toBeVisible();

    await page.locator('[data-dossier="offer"]').click();
    await page.locator('[data-dossier-choice="EN"]').click();

    await expect.poll(() => reviewCalled).toBe(true);
    await expect(page.locator('[data-ai-cv-download]')).toBeVisible();
    await page.locator('[data-ai-cv-download]').click();
    await page.locator('[data-ai-cv-pdf="NAMED"]').click();

    await expect.poll(() => pdfPayload !== null).toBe(true);
    expect(pdfPayload?.['headline']).toBe('Principal Angular & Design System Architect');
  });

  test('5. Project interview step edit updates title and notes via PUT /api/interview-steps/:id', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const project = {
      id: 15,
      role: 'Staff Platform Engineer',
      status: 'INTERVIEW',
      dailyRate: 740,
      workMode: 'HYBRID',
      clientId: 10,
      clientName: 'Acme Corp',
      totalSteps: 1,
      completedSteps: 0,
      freelanceId: 1,
      version: 2
    };
    const step = {
      id: 301,
      title: 'Technical Screening',
      status: 'PLANNED',
      date: '2026-05-12T14:00:00',
      notes: 'Review distributed systems',
      checklist: [],
      projectId: 15,
      version: 1
    };

    let currentStep = { ...step };
    let putBody: Record<string, unknown> | null = null;
    await page.route('**/api/projects/15', route => route.fulfill({ json: project }));
    await page.route('**/api/projects/15/match', route => route.fulfill({ json: { score: 85, skills: [] } }));
    await page.route('**/api/projects/15/**', route => route.fulfill({ json: [] }));
    await page.route('**/api/interview-steps/by-project/15/**', route => route.fulfill({ json: [currentStep] }));
    await page.route('**/api/interview-steps/301', route => {
      if (route.request().method() === 'PUT') {
        putBody = route.request().postDataJSON() as Record<string, unknown>;
        currentStep = {
          ...currentStep,
          title: String(putBody['title']),
          notes: String(putBody['notes']),
          version: 2
        };
        return route.fulfill({ json: currentStep });
      }
      return route.fulfill({ json: currentStep });
    });
    await page.route('**/api/pipeline-templates*', route => route.fulfill({ json: [] }));
    await page.route('**/api/clients/10/**', route => route.fulfill({ json: {} }));

    await page.goto('/projects/15');
    await expect(page.getByText('Technical Screening')).toBeVisible();

    await page.locator('.step-item .step-actions button[aria-label="Edit"]').click();
    const dialog = page.locator('mat-dialog-container');
    await expect(dialog).toBeVisible();
    await dialog.locator('input[formcontrolname="title"]').fill('System Design Deep Dive');
    await dialog.locator('textarea[formcontrolname="notes"]').fill('Bring architecture slides');
    await dialog.locator('mat-dialog-actions button').last().click();

    await expect.poll(() => putBody?.['title']).toBe('System Design Deep Dive');
    expect(putBody?.['notes']).toBe('Bring architecture slides');
    await expect(page.getByText('System Design Deep Dive')).toBeVisible();
  });

  test('6. Network post Send-in-Message sends post link and note to a conversation', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const post = {
      id: 505,
      author: PEER_CARD,
      text: 'Sharing our benchmark on K3s bare-metal latency.',
      tags: ['k3s'],
      kind: 'POST',
      createdAt: '2026-04-28T09:00:00Z',
      own: false,
      likes: 2,
      liked: false,
      myReaction: null,
      comments: 0,
      reposts: 0,
      repostsOff: false,
      bookmarked: false
    };

    let sentPayload: Record<string, unknown> | null = null;
    await page.route('**/api/network/feed?*', route => route.fulfill({ json: { posts: [post], page: 0, more: false } }));
    await page.route('**/api/network/members/workspace/followers', route => route.fulfill({ json: [PEER_CARD] }));
    await page.route('**/api/network/members/workspace/following', route => route.fulfill({ json: [PEER_CARD] }));
    await page.route('**/api/network/conversations?*', route =>
      route.fulfill({
        json: [
          {
            id: 91,
            with: PEER_CARD,
            group: null,
            closed: null,
            muted: false,
            archived: false,
            unread: 0,
            lastMessageAt: '2026-04-28T08:00:00Z',
            lastMessage: 'Hello'
          }
        ]
      })
    );
    await page.route('**/api/network/conversations/91/messages', route => {
      sentPayload = route.request().postDataJSON() as Record<string, unknown>;
      return route.fulfill({
        json: { id: 9001, sender: ME_CARD, text: sentPayload['text'], createdAt: '2026-04-28T10:00:00Z', own: true }
      });
    });

    await page.goto('/network');
    await expect(page.getByText('Sharing our benchmark on K3s bare-metal latency.')).toBeVisible();

    await page.locator('[data-post-send]').first().click();
    await expect(page.locator('[data-send-target="c91"]')).toBeVisible();
    await page.locator('[data-send-note]').fill('Worth reading for our cluster');
    await page.locator('[data-send-target="c91"]').click();
    await page.locator('[data-send-submit]').click();

    await expect.poll(() => sentPayload !== null).toBe(true);
    expect(String(sentPayload?.['text'] ?? '')).toContain('Worth reading for our cluster');
    expect(String(sentPayload?.['text'] ?? '')).toContain('/network/posts/505');
  });

  test('7. Network group conversation adds a new member via POST /api/network/groups/:id/members', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const groupConversation = {
      id: 95,
      with: null,
      group: {
        title: 'Lyon Architects',
        admin: true,
        size: 2,
        members: [PEER_CARD]
      },
      last: { mine: true, text: 'Welcome', deleted: false, sentAt: '2026-04-28T09:00:00Z' },
      closed: null,
      muted: false,
      archived: false,
      unread: 0,
      lastMessageAt: '2026-04-28T09:00:00Z'
    };

    let addedHandles: string[] = [];
    await page.route('**/api/network/conversations?*', route => route.fulfill({ json: [groupConversation] }));
    await page.route('**/api/network/conversations/95', route =>
      route.fulfill({ json: { conversation: groupConversation, messages: [], more: false } })
    );
    await page.route('**/api/network/conversations/95/read', route => route.fulfill({ json: groupConversation }));
    await page.route('**/api/network/members/workspace/followers', route => route.fulfill({ json: [PEER_CARD, THIRD_CARD] }));
    await page.route('**/api/network/groups/95/members', route => {
      const body = route.request().postDataJSON() as { handles?: string[] };
      addedHandles = body.handles ?? [];
      return route.fulfill({
        json: {
          ...groupConversation,
          group: { ...groupConversation.group, size: 3, members: [PEER_CARD, THIRD_CARD] }
        }
      });
    });

    await page.goto('/network/messages/95');
    await expect(page.locator('[data-thread-group]')).toContainText('Lyon Architects');

    await page.locator('[data-thread-options]').click();
    await page.locator('[data-group-add]').click();

    await expect(page.locator('[data-group-choice="lucas_m"]')).toBeVisible();
    await page.locator('[data-group-choice="lucas_m"]').click();
    await page.locator('[data-group-done]').click();

    await expect.poll(() => addedHandles).toEqual(['lucas_m']);
  });

  test('8. Network meetup comment confirmed delete removes the comment', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const meetup = {
      id: 42,
      title: 'Java 25 Virtual Threads Meetup',
      description: 'Live benchmarks and Q&A.',
      startsAt: '2026-06-10T18:30:00Z',
      endsAt: '2026-06-10T20:30:00Z',
      place: 'Lyon',
      online: true,
      link: 'https://example.com/meetup/42',
      tags: ['java'],
      organizer: ME_CARD,
      going: 5,
      interested: 2,
      mine: 'GOING',
      own: true,
      editable: true,
      cancelled: false
    };

    let deletedCommentId: string | null = null;
    await page.route('**/api/network/events/42', route => route.fulfill({ json: meetup }));
    await page.route('**/api/network/events/42/attendees', route =>
      route.fulfill({ json: { going: [ME_CARD], interested: [PEER_CARD] } })
    );
    await page.route('**/api/network/events/42/comments', route =>
      route.fulfill({
        json: [
          { id: 701, author: ME_CARD, text: 'Bring your flamegraphs!', createdAt: '2026-05-01T10:00:00Z', own: true }
        ]
      })
    );
    await page.route('**/api/network/events/42/comments/701', route => {
      if (route.request().method() === 'DELETE') {
        deletedCommentId = '701';
        return route.fulfill({ status: 204 });
      }
      return route.fulfill({ status: 200 });
    });

    await page.goto('/network/events/42');
    await expect(page.locator('[data-event-comment="701"]')).toContainText('Bring your flamegraphs!');

    await page.locator('[data-event-comment-delete="701"]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();

    await expect.poll(() => deletedCommentId).toBe('701');
    await expect(page.locator('[data-event-comment="701"]')).toHaveCount(0);
  });

  test('9. Network notification confirmed dismiss and turn-off kind update settings', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const groups = [
      {
        type: 'LIKE',
        postId: 501,
        postExcerpt: 'K3s upgrade notes',
        actors: [PEER_CARD],
        count: 1,
        latestAt: new Date().toISOString(),
        read: false
      },
      {
        type: 'REPOST',
        postId: 502,
        postExcerpt: 'Spring Boot 4 guide',
        actors: [THIRD_CARD],
        count: 1,
        latestAt: new Date().toISOString(),
        read: false
      }
    ];

    let dismissedParams: string | null = null;
    let savedOff: string[] | null = null;

    await page.route('**/api/network/notifications/settings', route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as { off: string[]; emailed: string[] };
        savedOff = body.off;
        return route.fulfill({ json: body });
      }
      return route.fulfill({ json: { off: [], emailed: [] } });
    });
    await page.route('**/api/network/notifications/read', route => route.fulfill({ status: 204 }));
    await page.route('**/api/network/notifications?*', route => {
      if (route.request().method() === 'DELETE') {
        dismissedParams = new URL(route.request().url()).search;
        return route.fulfill({ status: 204 });
      }
      return route.fulfill({ json: groups });
    });
    await page.route('**/api/network/notifications', route => route.fulfill({ json: groups }));

    await page.goto('/network/notifications');
    await expect(page.locator('[data-notice="LIKE"]')).toBeVisible();
    await expect(page.locator('[data-notice="REPOST"]')).toBeVisible();

    await page.locator('[data-notice="LIKE"] [data-notice-menu]').click();
    await page.locator('[data-notice-dismiss]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();

    await expect.poll(() => dismissedParams).toContain('type=LIKE');
    await expect(page.locator('[data-notice="LIKE"]')).toHaveCount(0);

    await page.locator('[data-notice="REPOST"] [data-notice-menu]').click();
    await page.locator('[data-notice-turn-off]').click();

    await expect.poll(() => savedOff).toEqual(['REPOST']);
  });

  test('10. Public mission portal Compliance tab downloads compliance document', async ({ page }) => {
    let downloaded = false;

    await page.route('**/api/public/mission-portal/portal-tok-16', route =>
      route.fulfill({
        json: {
          label: 'Q2 2026 Client Portal',
          missionRole: 'Cloud Platform Architect',
          clientName: 'Acme Corp',
          startDate: '2026-01-01',
          endDate: '2026-12-31',
          seller: { name: 'Workspace Consulting SASU', accentColor: '#4f46e5' },
          showCras: true,
          showInvoices: false,
          showPurchaseOrders: false,
          showCompliancePack: true,
          cras: [],
          invoices: [],
          purchaseOrders: [],
          complianceDocuments: [
            { id: 901, type: 'URSSAF', label: 'Attestation URSSAF Q2', fileName: 'urssaf-q2.pdf', expiresOn: '2026-09-30' }
          ]
        }
      })
    );
    await page.route('**/api/public/mission-portal/portal-tok-16/compliance/901', route => {
      downloaded = true;
      return route.fulfill({ status: 200, contentType: 'application/pdf', body: FAKE_PDF });
    });

    await page.goto('/mission-portal/portal-tok-16');
    await expect(page.locator('[data-public-mission-portal]')).toBeVisible();

    await page.getByRole('tab', { name: /compliance|documents légaux/i }).click();
    await expect(page.getByText('Attestation URSSAF Q2')).toBeVisible();

    await page.locator('mat-card button').filter({ hasText: /download|télécharger/i }).click();
    await expect.poll(() => downloaded).toBe(true);
  });

  test('11. Public profile exposes CV PDF CTA href and navigates via Booking CTA', async ({ page }) => {
    await page.route('**/api/public/profiles/jane-doe', route =>
      route.fulfill({
        json: {
          slug: 'jane-doe',
          firstName: 'Jane',
          lastName: 'Doe',
          position: 'Principal Java Architect',
          city: 'Paris',
          bio: 'Distributed systems & cloud architecture.',
          availableNow: true,
          bookingSlug: 'jane-doe-call',
          hasPublicCv: true,
          skills: [{ name: 'Java', level: 'EXPERT' }],
          languages: [],
          certifications: [],
          education: [],
          positions: [],
          missions: [],
          testimonials: []
        }
      })
    );
    await page.route('**/api/public/booking/jane-doe-call*', route =>
      route.fulfill({
        json: {
          slug: 'jane-doe-call',
          ownerName: 'Jane Doe',
          headline: 'Principal Java Architect',
          durationMinutes: 30,
          timezone: 'Europe/Paris',
          slots: []
        }
      })
    );

    await page.goto('/p/jane-doe');
    const cvCta = page.locator('[data-public-cv-cta]');
    await expect(cvCta).toBeVisible();
    await expect(cvCta).toHaveAttribute('href', /\/public\/profiles\/jane-doe\/cv\.pdf$/);

    const bookCta = page.locator('[data-book-cta]');
    await expect(bookCta).toBeVisible();
    await bookCta.click();
    await expect(page).toHaveURL(/\/book\/jane-doe-call$/);
  });

  test('12. Single Client (409 in-use then 204), Contact & Source confirmed deletes', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const client = { id: 33, companyName: 'Legacy ESN', city: 'Paris', isFinal: false, freelanceId: 1 };
    let clientDeleteAttempts = 0;
    await page.route('**/api/clients/33', route => {
      if (route.request().method() === 'DELETE') {
        clientDeleteAttempts++;
        if (clientDeleteAttempts === 1) {
          return route.fulfill({ status: 409, json: { message: 'Client has linked projects' } });
        }
        return route.fulfill({ status: 204 });
      }
      return route.fulfill({ json: client });
    });
    await page.route('**/api/clients/33/**', route => route.fulfill({ json: {} }));
    await page.route('**/api/projects/by-freelance/*', route => route.fulfill({ json: [] }));
    await page.route('**/api/contacts/by-client/33', route => route.fulfill({ json: [] }));
    await page.route('**/api/clients/by-freelance/*', route => route.fulfill({ json: [] }));

    await page.goto('/clients/33');
    await expect(page.getByRole('heading', { name: 'Legacy ESN' })).toBeVisible();

    // First delete receives 409 Conflict -> stays on /clients/33
    await page.locator('mat-card-actions button[color="warn"]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();
    await expect.poll(() => clientDeleteAttempts).toBe(1);
    await expect(page).toHaveURL(/\/clients\/33$/);

    // Second delete succeeds with 204 -> navigates to /clients
    await page.locator('mat-card-actions button[color="warn"]').click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();
    await expect.poll(() => clientDeleteAttempts).toBe(2);
    await expect(page).toHaveURL(/\/clients$/);

    // Single Contact confirmed delete
    let contactDeleted = false;
    await page.route('**/api/contacts/44', route => {
      if (route.request().method() === 'DELETE') {
        contactDeleted = true;
        return route.fulfill({ status: 204 });
      }
      return route.fulfill({
        json: { id: 44, firstName: 'Marc', lastName: 'Leroy', email: 'marc@example.com', clientId: 33, clientName: 'Legacy ESN', freelanceId: 1 }
      });
    });
    await page.route('**/api/contacts/44/**', route => route.fulfill({ json: [] }));
    await page.route('**/api/contacts/by-freelance/*', route => route.fulfill({ json: [] }));

    await page.goto('/contacts/44');
    await expect(page.getByRole('heading', { name: 'Marc Leroy' })).toBeVisible();
    await page.locator('mat-card-actions button[color="warn"]').first().click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();
    await expect.poll(() => contactDeleted).toBe(true);
    await expect(page).toHaveURL(/\/contacts$/);

    // Single Source confirmed delete
    let sourceDeleted = false;
    const sources = [
      { id: 55, name: 'Old Board', type: 'JOB_BOARD', popularityRating: 3, usefulnessRating: 3, freelanceId: 1 }
    ];
    await page.route('**/api/sources/by-freelance/*', route => route.fulfill({ json: sourceDeleted ? [] : sources }));
    await page.route('**/api/sources/55', route => {
      if (route.request().method() === 'DELETE') {
        sourceDeleted = true;
        return route.fulfill({ status: 204 });
      }
      return route.fulfill({ json: sources[0] });
    });

    await page.goto('/sources');
    await expect(page.getByText('Old Board')).toBeVisible();
    await page.locator('table.sources-table button[color="warn"]').first().click();
    await page.locator('mat-dialog-container mat-dialog-actions button').last().click();
    await expect.poll(() => sourceDeleted).toBe(true);
    await expect(page.getByText('Old Board')).toHaveCount(0);
  });
});
