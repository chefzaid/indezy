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
  await page.route('**/api/network/communities?*', route => route.fulfill({ json: [] }));
  await page.route('**/api/network/events?*', route => route.fulfill({ json: { items: [], more: false } }));
  await page.route('**/api/network/feed/missions*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
  await page.route('**/api/network/stream*', route => route.abort());
  await page.route('**/api/network/esn-scorecards*', route => route.fulfill({ json: { companies: [], threshold: 5, sharing: true } }));
  await page.route('**/api/network/activity', route =>
    route.fulfill({ json: { postsThisWeek: 0, reachedThisWeek: 0, followersLast30Days: 0, missionsPassed: 0, missionsTaken: 0 } })
  );
}

test.describe('Pass 19 extended end-to-end flows', () => {
  test('1. Profile Notifications sends test push and confirms revoking a registered push device', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let testSent = false;
    let removedDeviceId: string | null = null;
    await page.route('**/api/users/push/subscriptions', route =>
      route.fulfill({
        json: [
          { id: 11, host: 'fcm.googleapis.com', createdAt: '2026-12-01T10:00:00Z' },
          { id: 12, host: 'updates.push.services.mozilla.com', createdAt: '2026-12-15T12:00:00Z' }
        ]
      })
    );
    await page.route('**/api/users/push/test', route => {
      testSent = true;
      return route.fulfill({ status: 204, body: '' });
    });
    await page.route('**/api/users/push/subscriptions/11', route => {
      if (route.request().method() === 'DELETE') {
        removedDeviceId = '11';
        return route.fulfill({ status: 204, body: '' });
      }
      return route.fallback();
    });

    await page.goto('/profile?tab=notifications');
    await expect(page.locator('[data-push-devices]')).toBeVisible();
    await expect(page.locator('[data-push-device="11"]')).toBeVisible();

    await page.locator('[data-push-test]').click();
    await expect.poll(() => testSent).toBe(true);

    await page.locator('[data-push-device-remove="11"]').click();
    await confirmDialog(page);
    await expect.poll(() => removedDeviceId).toBe('11');
    await expect(page.locator('[data-push-device="11"]')).toHaveCount(0);
    await expect(page.locator('[data-push-device="12"]')).toBeVisible();
  });

  test('2. Profile Personal Info replaces and confirms deleting the kept CV', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let cvState: { fileName: string; keptAt: string } | null = {
      fileName: 'cv-2026.pdf',
      keptAt: '2026-11-10T09:00:00Z'
    };
    let uploaded = false;
    let deleted = false;
    await page.route('**/api/users/cv/info', route =>
      cvState ? route.fulfill({ json: cvState }) : route.fulfill({ status: 204, body: '' })
    );
    await page.route('**/api/users/cv', route => {
      if (route.request().method() === 'POST') {
        uploaded = true;
        cvState = { fileName: 'cv-updated.pdf', keptAt: '2027-01-02T09:00:00Z' };
        return route.fulfill({ json: cvState });
      }
      if (route.request().method() === 'DELETE') {
        deleted = true;
        cvState = null;
        return route.fulfill({ status: 204, body: '' });
      }
      return route.fallback();
    });

    await page.goto('/profile');
    await expect(page.locator('[data-profile-cv-kept]')).toContainText('cv-2026.pdf');

    await page.locator('[data-profile-cv-file]').setInputFiles({
      name: 'cv-updated.pdf',
      mimeType: 'application/pdf',
      buffer: Buffer.from('%PDF-1.4\n1 0 obj<<>>endobj\n%%EOF')
    });
    await expect.poll(() => uploaded).toBe(true);
    await expect(page.locator('[data-profile-cv-kept]')).toContainText('cv-updated.pdf');

    await page.locator('[data-profile-cv-remove]').click();
    await confirmDialog(page);
    await expect.poll(() => deleted).toBe(true);
    await expect(page.locator('[data-profile-cv-add]')).toBeVisible();
  });

  test('3. Profile Preferences confirms disabling the Inbox Watcher forwarding address', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let disabled = false;
    await page.route('**/api/ai/inbox-watcher', route =>
      route.fulfill({
        json: {
          available: true,
          address: disabled ? null : 'inbox+tok123@replies.swirlit.dev',
          recent: []
        }
      })
    );
    await page.route('**/api/ai/inbox-watcher/address', route => {
      if (route.request().method() === 'DELETE') {
        disabled = true;
        return route.fulfill({ json: { available: true, address: null, recent: [] } });
      }
      return route.fallback();
    });

    await page.goto('/profile?tab=preferences');
    await expect(page.locator('[data-inbox-address]')).toContainText('inbox+tok123@replies.swirlit.dev');

    await page.locator('[data-inbox-disable]').click();
    await confirmDialog(page);
    await expect.poll(() => disabled).toBe(true);
    await expect(page.locator('[data-inbox-address]')).toHaveCount(0);
    await expect(page.locator('[data-inbox-create]')).toBeVisible();
  });

  test('4. Profile CV Profiles confirms deleting a revoked shared CV link', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let deletedShareId: number | null = null;
    await page.route('**/api/users/cv-profiles', route =>
      route.fulfill({
        json: [
          {
            id: 7,
            name: 'Java Backend Lead',
            language: 'EN',
            isDefault: true,
            archived: false,
            version: 1,
            changes: []
          }
        ]
      })
    );
    await page.route('**/api/users/cv-shares', route =>
      route.fulfill({
        json: deletedShareId === 51
          ? []
          : [
              {
                id: 51,
                profileId: 7,
                recipient: 'Old ESN',
                layout: 'NAMED',
                active: false,
                revokedAt: '2026-12-20T10:00:00Z',
                expiresAt: '2027-01-20T10:00:00Z',
                openCount: 2,
                downloadCount: 1,
                version: 2
              }
            ]
      })
    );
    await page.route('**/api/users/cv-shares/51', route => {
      if (route.request().method() === 'DELETE') {
        deletedShareId = 51;
        return route.fulfill({ status: 204, body: '' });
      }
      return route.fallback();
    });

    await page.goto('/profile');
    await expect(page.locator('[data-cv-profile="7"]')).toBeVisible();
    await page.locator('[data-cv-profile-menu="7"]').click();
    await page.locator('[data-cv-profile-share]').click();

    await expect(page.locator('[data-cv-share="51"]')).toBeVisible();
    await page.locator('[data-cv-share-delete="51"]').click();
    await confirmDialog(page);
    await expect.poll(() => deletedShareId).toBe(51);
    await expect(page.locator('[data-cv-share="51"]')).toHaveCount(0);
  });

  test('5. Dashboard Autopilot Queue dismisses a draft and adds a prepared pack to the pipeline', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let dismissedDraftId: number | null = null;
    let importedOfferId: number | null = null;
    let addedNoteText: string | null = null;
    let dismissedPackId: number | null = null;

    await page.route('**/api/ai/autopilot', route =>
      route.fulfill({
        json: {
          on: true,
          offers: [],
          packs: [
            {
              id: 81,
              offerId: 501,
              title: 'Staff Java Architect',
              company: 'FinTech Corp',
              site: 'FREE_WORK',
              subject: 'Candidature Staff Java',
              message: 'Bonjour, je suis disponible pour ce poste.',
              screening: ['10 ans Java', 'Spring Boot 4'],
              rate: 760
            }
          ],
          drafts: [
            {
              id: 91,
              contactId: 44,
              contact: 'Alice Recruiter',
              company: 'Acme ESN',
              projectId: null,
              subject: 'Suivi candidature',
              body: 'Bonjour Alice, avez-vous un retour ?',
              answer: false
            }
          ]
        }
      })
    );
    await page.route('**/api/ai/autopilot/drafts/91', route => {
      if (route.request().method() === 'DELETE') {
        dismissedDraftId = 91;
        return route.fulfill({ status: 204, body: '' });
      }
      return route.fallback();
    });
    await page.route('**/api/offers/501/import', route => {
      importedOfferId = 501;
      return route.fulfill({
        status: 201,
        json: {
          id: 999,
          role: 'Staff Java Architect',
          status: 'CONTACT',
          dailyRate: 760,
          clientName: 'FinTech Corp',
          freelanceId: 1
        }
      });
    });
    await page.route('**/api/projects/999/notes', route => {
      if (route.request().method() === 'POST') {
        const body = route.request().postDataJSON() as { content?: string };
        addedNoteText = body.content ?? '';
        return route.fulfill({ status: 201, json: { id: 1, content: addedNoteText, createdAt: '2027-01-02T09:00:00Z' } });
      }
      return route.fulfill({ json: [] });
    });
    await page.route('**/api/ai/autopilot/packs/81', route => {
      if (route.request().method() === 'DELETE') {
        dismissedPackId = 81;
        return route.fulfill({ status: 204, body: '' });
      }
      return route.fallback();
    });
    await page.route('**/api/projects/999', route =>
      route.fulfill({
        json: {
          id: 999,
          role: 'Staff Java Architect',
          status: 'CONTACT',
          dailyRate: 760,
          askedDailyRate: 760,
          clientName: 'FinTech Corp',
          freelanceId: 1,
          version: 1
        }
      })
    );

    await page.goto('/dashboard');
    await expect(page.locator('[data-autopilot-queue]')).toBeVisible();
    await expect(page.locator('[data-autopilot-draft="91"]')).toBeVisible();

    await page.locator('[data-autopilot-draft="91"] [data-autopilot-dismiss]').click();
    await confirmDialog(page);
    await expect.poll(() => dismissedDraftId).toBe(91);
    await expect(page.locator('[data-autopilot-draft="91"]')).toHaveCount(0);

    await page.locator('[data-autopilot-pack-add="81"]').click();
    await expect.poll(() => importedOfferId).toBe(501);
    await expect.poll(() => dismissedPackId).toBe(81);
    expect(addedNoteText).toContain('Candidature Staff Java');
    await expect(page).toHaveURL(/\/projects\/999$/);
  });

  test('6. Dashboard Availability Waiting Queue confirms bulk cancelling all waiting emails', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let cancelledAll = false;
    await page.route('**/api/projects/stats/dashboard/1*', route =>
      route.fulfill({
        json: {
          ...emptyDashboardStats,
          totalProjects: 2,
          activeProjects: 1,
          averageDailyRate: 650,
          benchPlan: {
            inTransition: true,
            daysUntilAvailable: 0,
            weeklyGoal: 5,
            addedThisWeek: 2,
            activeOpportunities: 3,
            advancedOpportunities: 1,
            daysSinceLastAdded: 2
          }
        }
      })
    );
    await page.route('**/api/contacts/emails/status', route =>
      route.fulfill({ json: { enabled: true, replies: true, sender: 'me@indezy.test' } })
    );
    await page.route('**/api/contacts/availability-recipients', route => route.fulfill({ json: [] }));
    await page.route('**/api/contacts/emails/scheduled', route => {
      if (route.request().method() === 'GET') {
        return route.fulfill({
          json: cancelledAll
            ? []
            : [
                {
                  id: 301,
                  contactId: 10,
                  contactName: 'Jean Martin',
                  company: 'Alpha ESN',
                  subject: 'Disponibilité Java',
                  sendAt: '2027-01-03T08:00:00Z',
                  status: 'PENDING',
                  version: 1
                },
                {
                  id: 302,
                  contactId: 11,
                  contactName: 'Marie Curie',
                  company: 'Beta ESN',
                  subject: 'Disponibilité Java',
                  sendAt: '2027-01-03T08:05:00Z',
                  status: 'PENDING',
                  version: 1
                }
              ]
        });
      }
      if (route.request().method() === 'DELETE') {
        cancelledAll = true;
        return route.fulfill({ json: { cancelled: 2 } });
      }
      return route.fallback();
    });
    await page.route('**/api/contacts/emails/campaigns*', route => route.fulfill({ json: [] }));
    await page.route('**/api/ai/availability', route =>
      route.fulfill({ json: { network: 'Available for a Staff Java mission', linkedin: 'Available now' } })
    );

    await page.goto('/dashboard');
    await expect(page.locator('[data-bench-prospect]')).toBeVisible();
    await page.locator('[data-bench-prospect]').click();

    await expect(page.locator('[data-availability-emails-waiting]')).toBeVisible();
    await expect(page.locator('[data-availability-cancel-all]')).toBeVisible();
    await page.locator('[data-availability-cancel-all]').click();
    await confirmDialog(page);
    await expect.poll(() => cancelledAll).toBe(true);
    await expect(page.locator('[data-availability-emails-waiting]')).toHaveCount(0);
  });

  test('7. Network Feed follows a suggested member from the sidebar', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    let followedHandle: string | null = null;
    await page.route('**/api/network/feed?*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
    await page.route('**/api/network/feed', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
    await page.route('**/api/network/suggestions*', route =>
      route.fulfill({
        json: [
          {
            card: PEER_CARD,
            reason: 'SKILLS',
            sharedSkills: ['Spring'],
            mutualCount: 0,
            sharedCompanies: []
          }
        ]
      })
    );
    await page.route('**/api/network/benchmark/skills', route =>
      route.fulfill({ json: { skills: [], threshold: 5, sharing: true } })
    );
    await page.route('**/api/network/members/claire_d/follow', route => {
      if (route.request().method() === 'PUT') {
        followedHandle = 'claire_d';
        return route.fulfill({ json: { followed: true, requested: false } });
      }
      return route.fallback();
    });

    await page.goto('/network');
    const suggestion = page.locator('[data-suggestion="claire_d"]');
    await expect(suggestion).toBeVisible();
    await suggestion.locator('[data-suggestion-follow]').click();
    await expect.poll(() => followedHandle).toBe('claire_d');
    await expect(suggestion).toHaveCount(0);
  });

  test('8. Network Rate Benchmark filters by skill, seniority and region', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const queries: string[] = [];
    await page.route('**/api/network/feed?*', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
    await page.route('**/api/network/feed', route => route.fulfill({ json: { posts: [], page: 0, more: false } }));
    await page.route('**/api/network/suggestions*', route => route.fulfill({ json: [] }));
    await page.route('**/api/network/benchmark/skills', route =>
      route.fulfill({
        json: {
          skills: [
            { skill: 'Java', freelancers: 14 },
            { skill: 'Angular', freelancers: 9 }
          ],
          threshold: 5,
          sharing: true
        }
      })
    );
    await page.route('**/api/network/benchmark?*', route => {
      const url = new URL(route.request().url());
      queries.push(url.search);
      const skill = url.searchParams.get('skill') ?? 'Java';
      const seniority = url.searchParams.get('seniority');
      const region = url.searchParams.get('region');
      const median = skill === 'Angular' && seniority === 'SENIOR' && region === 'ILE_DE_FRANCE' ? 740 : 650;
      return route.fulfill({
        json: {
          skill,
          seniority,
          region,
          freelancers: 8,
          threshold: 5,
          median,
          low: median - 60,
          high: median + 80,
          sharing: true
        }
      });
    });

    await page.goto('/network');
    await expect(page.locator('[data-rate-benchmark]')).toBeVisible();
    await expect(page.locator('[data-benchmark-median]')).toContainText('650');

    await page.locator('[data-benchmark-skill]').click();
    await page.locator('mat-option', { hasText: 'Angular' }).click();
    await expect(page.locator('mat-option')).toHaveCount(0);

    await page.locator('[data-benchmark-seniority]').focus();
    await page.keyboard.press('Space');
    await page.locator('mat-option', { hasText: 'Senior (8 to 14)' }).click();
    await expect(page.locator('mat-option')).toHaveCount(0);

    await page.locator('[data-benchmark-region]').focus();
    await page.keyboard.press('Space');
    await page.locator('mat-option', { hasText: 'Île-de-France' }).click();
    await expect(page.locator('mat-option')).toHaveCount(0);

    await expect(page.locator('[data-benchmark-median]')).toContainText('740');
    expect(queries.some(q => q.includes('skill=Angular') && q.includes('seniority=SENIOR') && q.includes('region=ILE_DE_FRANCE'))).toBe(true);
  });

  test('9. Project Detail AI Chat sends a question and keeps the AI reply as a journal note', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let keptNote: string | null = null;
    await page.route('**/api/ai/status', route =>
      route.fulfill({ json: { available: true, configured: true, remaining: 50, limit: 100 } })
    );
    await page.route('**/api/ai/chat/42', route => {
      if (route.request().method() === 'GET') {
        return route.fulfill({ json: [] });
      }
      if (route.request().method() === 'POST') {
        return route.fulfill({
          json: [
            { id: 1, fromMember: true, text: 'What rate should I ask?', createdAt: '2027-01-02T09:00:00Z' },
            { id: 2, fromMember: false, text: 'Aim for 750 EUR/day given your Staff Java profile.', createdAt: '2027-01-02T09:00:01Z' }
          ]
        });
      }
      return route.fallback();
    });
    await page.route('**/api/projects/42/notes', route => {
      if (route.request().method() === 'POST') {
        const body = route.request().postDataJSON() as { content?: string };
        keptNote = body.content ?? '';
        return route.fulfill({ status: 201, json: { id: 77, content: keptNote, createdAt: '2027-01-02T09:01:00Z' } });
      }
      return route.fulfill({ json: [] });
    });

    await page.goto('/projects/42');
    await expect(page.locator('[data-ai-chat]')).toBeVisible();
    await page.locator('[data-ai-chat-open]').click();
    await page.locator('[data-ai-chat-question]').fill('What rate should I ask?');
    await page.locator('[data-ai-chat-ask]').click();

    await expect(page.locator('[data-ai-chat-turn="ai"]')).toContainText('Aim for 750 EUR/day');
    await page.locator('[data-ai-chat-keep]').click();
    await expect.poll(() => keptNote).toContain('Aim for 750 EUR/day');
  });

  test('10. Project Detail AI Fit Dialog weighs fit and applies the suggested daily rate', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    let appliedRate: number | null = null;
    await page.route('**/api/ai/status', route =>
      route.fulfill({ json: { available: true, configured: true, remaining: 50, limit: 100 } })
    );
    await page.route('**/api/ai/fit', route =>
      route.fulfill({
        json: {
          score: 88,
          verdict: 'Strong Java & Angular architectural fit.',
          pros: ['Strong Java 25 stack match'],
          cons: ['Hybrid 2 days/week'],
          softCriteria: ['Autonomy on architecture'],
          questions: ['Team size and deployment cadence?'],
          rateAdvice: 'Client budget supports senior Staff rates.',
          suggestedRate: 780
        }
      })
    );
    await page.route('**/api/projects/42', async route => {
      if (route.request().method() === 'PUT') {
        const payload = route.request().postDataJSON() as { askedDailyRate?: number };
        appliedRate = payload.askedDailyRate ?? null;
        return route.fulfill({ json: { ...payload, id: 42, version: 2 } });
      }
      return route.fallback();
    });

    await page.goto('/projects/42');
    await expect(page.locator('[data-ai-fit-open]')).toBeVisible();
    await page.locator('[data-ai-fit-open]').click();

    await page.locator('[data-ai-fit-weigh]').click();
    await expect(page.locator('[data-ai-fit-score]')).toContainText('88');
    await expect(page.locator('[data-ai-fit-apply-rate]')).toBeVisible();
    await page.locator('[data-ai-fit-apply-rate]').click();
    await expect.poll(() => appliedRate).toBe(780);
    await expect(page.locator('[data-ai-fit-apply-rate]')).toBeDisabled();
  });

  test('11. Client Detail Client Reviews dismisses nudge, filters by track and verified-only, and re-sorts', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');
    await mockNetworkBaseline(page);

    const reviewQueries: string[] = [];
    const buildCompanyReviews = (track: string | null, verifiedOnly: boolean, sort: string) => ({
      companyKey: 'siren:123456789',
      companyName: 'Acme',
      kind: 'CLIENT',
      count: 2,
      paymentAverage: 5,
      processAverage: 4,
      rateAverage: 4.5,
      missionCount: 1,
      interviewCount: 1,
      verifiedBillingCount: 1,
      missionAverages: { overall: 4.5, payment: 5, process: 4, rate: 4.5, wouldWorkAgainPercent: 100 },
      interviewAverages: { overall: 3.5, processSpeed: 3, communication: 4, rateTransparency: 3.5, technicalRelevance: 3.5, tagCounts: {} },
      trend: { direction: 'STABLE', recentAverage: 4.5, olderAverage: 4.5 },
      tjmBrackets: [],
      reviews: [
        {
          id: 1,
          track: track ?? 'INTERVIEW',
          own: false,
          verifiedBilling: verifiedOnly,
          processRating: 4,
          rateRating: 4,
          communicationRating: 4,
          technicalRelevanceRating: 4,
          text: `Filtered review (${track ?? 'ALL'} / ${verifiedOnly ? 'verified' : 'any'} / ${sort})`,
          pros: null,
          cons: null,
          advice: null,
          processTags: [],
          helpfulCount: 3,
          helpfulByMe: false,
          updatedAt: '2026-12-10T10:00:00Z'
        }
      ],
      canReview: false,
      canReviewInterview: true,
      mine: null,
      mineInterview: null
    });

    await page.route('**/api/network/reviews/client/3*', route => {
      const url = new URL(route.request().url());
      reviewQueries.push(url.search);
      return route.fulfill({
        json: buildCompanyReviews(
          url.searchParams.get('track'),
          url.searchParams.get('verifiedOnly') === 'true',
          url.searchParams.get('sort') ?? 'NEWEST'
        )
      });
    });

    await page.goto('/clients/3');
    await expect(page.locator('[data-nudge-dismiss]')).toBeVisible();
    await page.locator('[data-nudge-dismiss]').click();
    await expect(page.locator('[data-nudge-dismiss]')).toHaveCount(0);

    await page.locator('[data-track-filter] mat-button-toggle[value="INTERVIEW"] button').click();
    await page.locator('[data-verified-only] input[type="checkbox"]').click();
    await page.locator('[data-reviews-sort]').click();
    await page.locator('mat-option').nth(1).click();

    await expect.poll(() =>
      reviewQueries.some(q => q.includes('track=INTERVIEW') && q.includes('verifiedOnly=true') && q.includes('sort=HELPFUL'))
    ).toBe(true);
  });

  test('12. Public Shared CV toggles inline PDF preview and downloads PDF', async ({ page }) => {
    const tokenHeaders: string[] = [];
    const requests: string[] = [];

    await page.route('**/api/public/cv-shares', route => {
      tokenHeaders.push(route.request().headers()['x-cv-token'] ?? '');
      return route.fulfill({
        json: {
          name: 'Java Backend Architect',
          headline: '12 years Java / Kubernetes',
          layout: 'NAMED',
          language: 'EN',
          expiresAt: '2027-02-01T12:00:00Z'
        }
      });
    });
    await page.route('**/api/public/cv-shares/dossier*', route => {
      const url = new URL(route.request().url());
      requests.push(url.search || '?download');
      tokenHeaders.push(route.request().headers()['x-cv-token'] ?? '');
      return route.fulfill({
        status: 200,
        contentType: 'application/pdf',
        body: Buffer.from('%PDF-1.4\n1 0 obj<<>>endobj\n%%EOF')
      });
    });

    await page.goto('/shared-cv#pass19-tok');
    await expect(page.locator('[data-shared-cv-name]')).toHaveText('Java Backend Architect');
    await expect(page.locator('[data-shared-cv-preview]')).toHaveAttribute('aria-expanded', 'false');

    await page.locator('[data-shared-cv-preview]').click();
    await expect(page.locator('[data-shared-cv-iframe]')).toBeVisible();
    await expect(page.locator('[data-shared-cv-preview]')).toHaveAttribute('aria-expanded', 'true');

    await page.locator('[data-shared-cv-preview]').click();
    await expect(page.locator('[data-shared-cv-iframe]')).toHaveCount(0);

    await page.locator('[data-shared-cv-pdf]').click();
    await expect.poll(() => requests.includes('?download')).toBe(true);
    expect(requests.some(q => q.includes('preview=true'))).toBe(true);
    expect(tokenHeaders.every(h => h === 'pass19-tok')).toBe(true);
  });
});
