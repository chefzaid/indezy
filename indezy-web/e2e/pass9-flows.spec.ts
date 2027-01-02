import { expect, test } from './fixtures';
import { offer } from './helpers/offer-feed';
import { mockWorkspaceSession } from './helpers/workspace';
import { mockWorkspaceData } from './helpers/workspace-data';

test.describe('Pass 9 extended end-to-end flows', () => {
  test('Contact edit routes hydrate and save updates from both /clients/:id/contacts/:contactId/edit and /contacts/:contactId/edit', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const contact: Record<string, unknown> = {
      id: 2,
      firstName: 'Alice',
      lastName: 'Martin',
      jobTitle: 'Tech Lead',
      email: 'alice@acme.example',
      phone: '+33601020304',
      clientId: 3,
      clientName: 'Acme',
      freelanceId: 1,
      legalBasis: 'LEGITIMATE_INTEREST',
      version: 1
    };
    const putPayloads: Record<string, unknown>[] = [];
    await page.route('**/api/contacts/2', async route => {
      if (route.request().method() === 'PUT') {
        const body = route.request().postDataJSON() as Record<string, unknown>;
        putPayloads.push(body);
        Object.assign(contact, body, { version: Number(contact['version']) + 1 });
        await route.fulfill({ json: contact });
      } else {
        await route.fulfill({ json: contact });
      }
    });

    // 1. Nested under client
    await page.goto('/clients/3/contacts/2/edit');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('input[formcontrolname="firstName"]')).toHaveValue('Alice');
    await page.locator('input[formcontrolname="jobTitle"]').fill('VP Engineering');
    await page.locator('button[type="submit"]').click();
    await expect.poll(() => putPayloads.length).toBe(1);
    expect(putPayloads[0]['jobTitle']).toBe('VP Engineering');

    // 2. Top-level contact edit route
    await page.goto('/contacts/2/edit');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('input[formcontrolname="jobTitle"]')).toHaveValue('VP Engineering');
    await page.locator('input[formcontrolname="lastName"]').fill('Martin-Durand');
    await page.locator('button[type="submit"]').click();
    await expect.poll(() => putPayloads.length).toBe(2);
    expect(putPayloads[1]['lastName']).toBe('Martin-Durand');
  });

  test('Offer cluster dialog compares intermediaries and highlights doublon pipeline warning', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const clusteredOffer = {
      ...offer(1),
      id: 10,
      title: 'Principal Java Architect',
      company: 'Alpha ESN',
      dailyRate: 700,
      clusterSummary: {
        clusterId: 500,
        publisherCount: 3,
        minDailyRate: 650,
        maxDailyRate: 750,
        rateSpread: 100,
        alreadyInPipelineCompany: 'Beta ESN',
        alreadyInPipelineProjectId: 42
      }
    };
    let clusterFetched = false;
    await page.route('**/api/offers?**', route => route.fulfill({
      json: { content: [clusteredOffer], page: 0, size: 20, totalElements: 1, totalPages: 1, distanceAvailable: false, matchAvailable: false }
    }));
    await page.route('**/api/offers', route => route.fulfill({
      json: { content: [clusteredOffer], page: 0, size: 20, totalElements: 1, totalPages: 1, distanceAvailable: false, matchAvailable: false }
    }));
    await page.route('**/api/offers/10/cluster', async route => {
      clusterFetched = true;
      await route.fulfill({
        json: {
          clusterId: 500,
          publisherCount: 2,
          minDailyRate: 650,
          maxDailyRate: 750,
          rateSpread: 100,
          alreadyInPipelineCompany: 'Beta ESN',
          alreadyInPipelineProjectId: 42,
          siblings: [
            { id: 10, company: 'Alpha ESN', siteName: 'Free-Work', dailyRate: 700, workMode: 'HYBRID', publishedAt: '2026-11-01T10:00:00', current: true, scorecardOfferRate: 42 },
            { id: 11, company: 'Beta ESN', siteName: 'Malt', dailyRate: 750, workMode: 'REMOTE', publishedAt: '2026-11-02T10:00:00', current: false, importedProjectId: 42, scorecardOfferRate: 58 }
          ]
        }
      });
    });

    await page.goto('/offers');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-offer-cluster-pill]')).toBeVisible();
    await page.locator('[data-offer-cluster-pill]').click();

    await expect.poll(() => clusterFetched).toBe(true);
    await expect(page.locator('[data-offer-cluster-dialog]')).toBeVisible();
    await expect(page.locator('[data-cluster-doublon-banner]')).toContainText('Beta ESN');
    await expect(page.locator('[data-offer-cluster-dialog]')).toContainText('Alpha ESN');
    await expect(page.locator('[data-offer-cluster-dialog]')).toContainText('58%');
  });

  test('Profile career section creates an education entry via EducationDialogComponent', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const educations: Record<string, unknown>[] = [];
    let createdPayload: Record<string, unknown> | null = null;
    await page.route('**/api/users/experiences', route => route.fulfill({ json: [] }));
    await page.route('**/api/users/educations', async route => {
      if (route.request().method() === 'POST') {
        createdPayload = route.request().postDataJSON() as Record<string, unknown>;
        const created = { id: 81, version: 0, ...createdPayload };
        educations.push(created);
        await route.fulfill({ status: 201, json: created });
      } else {
        await route.fulfill({ json: educations });
      }
    });

    await page.goto('/profile');
    await page.waitForLoadState('networkidle');
    await page.locator('[data-add-education]').click();
    await expect(page.locator('[data-education-school]')).toBeFocused();
    await page.locator('[data-education-school]').fill('INSA Lyon');
    await page.locator('[data-education-degree]').fill('MSc Computer Science');
    await page.locator('[data-education-start]').fill('2012');
    await page.locator('[data-education-end]').fill('2017');
    await page.locator('[data-education-save]').click();

    await expect.poll(() => createdPayload?.['school']).toBe('INSA Lyon');
    await expect(page.locator('[data-education="81"]')).toContainText('MSc Computer Science · INSA Lyon');
  });

  test('Expenses page exports monthly and annual CSV spreadsheets', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const now = new Date();
    const y = now.getFullYear();
    const m = String(now.getMonth() + 1).padStart(2, '0');
    const csvUrls: string[] = [];

    await page.route(/\/api\/expenses\/summary\/\d+/, route => route.fulfill({
      json: {
        year: y, total: 1200, vat: 200, deductible: 1000, netCost: 700,
        rebilled: 0, toRebill: 0, legalForm: 'SASU', treatment: 'DEDUCTIBLE', reversionRate: 70,
        months: Array.from({ length: 12 }, (_, idx) => idx === now.getMonth() ? 1200 : 0),
        categories: [{ category: 'SOFTWARE', amount: 1200 }]
      }
    }));
    await page.route('**/api/expenses/recurring', route => route.fulfill({ json: [] }));
    await page.route('**/api/expenses/forwarding-address', route => route.fulfill({ json: { enabled: false, address: null } }));
    await page.route('**/api/expenses/forwarded', route => route.fulfill({ json: [] }));
    await page.route('**/api/expenses/export/csv*', async route => {
      csvUrls.push(route.request().url());
      await route.fulfill({
        status: 200,
        contentType: 'text/csv; charset=utf-8',
        body: 'Date;Label;Amount\n2026-12-01;JetBrains;1200.00\n'
      });
    });
    await page.route('**/api/expenses?*', route => route.fulfill({
      json: [{ id: 1, label: 'JetBrains', category: 'SOFTWARE', amount: 1200, vat: 200, spentOn: `${y}-${m}-01`, version: 0 }]
    }));
    await page.route('**/api/expenses', route => route.fulfill({
      json: [{ id: 1, label: 'JetBrains', category: 'SOFTWARE', amount: 1200, vat: 200, spentOn: `${y}-${m}-01`, version: 0 }]
    }));

    await page.goto('/expenses');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-expense-csv]')).toBeVisible();

    await page.locator('[data-expense-csv]').click();
    await page.locator('[data-expense-csv-month]').click();
    await expect.poll(() => csvUrls.length).toBe(1);
    expect(csvUrls[0]).toContain(`year=${y}`);
    expect(csvUrls[0]).toContain(`month=${now.getMonth() + 1}`);

    await page.locator('[data-expense-csv]').click();
    await page.locator('[data-expense-csv-year]').click();
    await expect.poll(() => csvUrls.length).toBe(2);
    expect(csvUrls[1]).toContain(`year=${y}`);
    expect(csvUrls[1]).not.toContain('month=');
  });

  test('Community post pin/unpin, link preview refresh, and poll vote retraction work end-to-end', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const meCard = {
      handle: 'workspace', firstName: 'Workspace', lastName: 'Test', avatar: null, headline: 'Java Architect',
      stack: ['Java'], city: 'Lyon', remote: true, availability: 'AVAILABLE', availabilityDate: null, languages: ['French'], verified: true
    };
    const peerCard = {
      handle: 'claire_d', firstName: 'Claire', lastName: 'Dupont', avatar: null, headline: 'Staff Kotlin',
      stack: ['Kotlin'], city: 'Paris', remote: true, availability: 'AVAILABLE', availabilityDate: null, languages: ['French'], verified: true
    };
    await page.route('**/api/users/capabilities', route => route.fulfill({ json: { admin: false, features: { SOCIAL_NETWORK: true } } }));
    await page.route('**/api/network/membership', route => route.fulfill({
      json: { joined: true, handle: 'workspace', fields: { photo: true, headline: true, stack: true, location: true, availability: true, languages: true, remote: true },
        availability: { mode: 'AUTO', date: null }, card: meCard, privateCard: false, esnSuggestions: false, contactSuggestions: true }
    }));
    await page.route('**/api/network/notifications/unread', route => route.fulfill({ json: { count: 0 } }));

    let pinnedPostId: number | null = null;
    let pinPutCalled = false;
    let pinDeleteCalled = false;
    let previewRefreshed = false;
    let pollRetracted = false;

    const ownPost: Record<string, unknown> = {
      id: 101,
      author: meCard,
      kind: 'POST',
      text: 'Check https://spring.io/blog for the release notes',
      createdAt: '2026-12-20T10:00:00',
      own: true,
      likes: 0,
      comments: 0,
      reposts: 0,
      liked: false,
      saved: false,
      edited: false,
      version: 1,
      preview: { url: 'https://spring.io/blog', site: 'spring.io', title: 'Old Spring Post', description: 'Stale summary' }
    };
    const pollPost: Record<string, unknown> = {
      id: 102,
      author: peerCard,
      kind: 'POST',
      text: 'Which JVM version do you run in production?',
      createdAt: '2026-12-21T10:00:00',
      own: false,
      likes: 0,
      comments: 0,
      reposts: 0,
      liked: false,
      saved: false,
      edited: false,
      version: 0,
      poll: {
        choices: [{ text: 'Java 25', votes: 3 }, { text: 'Java 21', votes: 1 }],
        total: 4,
        myChoice: 0,
        closed: false,
        endsAt: '2027-01-10T10:00:00'
      }
    };

    const communityPage = () => ({
      community: {
        slug: 'java-lyon', name: 'Java Lyon', description: 'JVM freelancers in Lyon',
        privateCommunity: false, members: 12, joined: true, requested: false, moderator: true, version: 1
      },
      creator: true,
      moderators: [meCard],
      pinnedPostId
    });

    await page.route('**/api/network/communities/java-lyon', route => route.fulfill({ json: communityPage() }));
    await page.route('**/api/network/communities/java-lyon/posts*', route => route.fulfill({
      json: { posts: [ownPost, pollPost], page: 0, more: false }
    }));
    await page.route(/\/api\/network\/communities\/java-lyon\/pin(\/\d+)?(\?|$)/, async route => {
      if (route.request().method() === 'PUT') {
        pinPutCalled = true;
        pinnedPostId = 101;
        await route.fulfill({ json: communityPage() });
      } else if (route.request().method() === 'DELETE') {
        pinDeleteCalled = true;
        pinnedPostId = null;
        await route.fulfill({ json: communityPage() });
      } else {
        await route.continue();
      }
    });
    await page.route('**/api/network/posts/101/preview/refresh*', async route => {
      previewRefreshed = true;
      ownPost['preview'] = { url: 'https://spring.io/blog', site: 'spring.io', title: 'Refreshed Spring Boot 4 Notes', description: 'Fresh summary' };
      await route.fulfill({ json: ownPost });
    });
    await page.route('**/api/network/posts/102/vote', async route => {
      if (route.request().method() === 'DELETE') {
        pollRetracted = true;
        pollPost['poll'] = {
          choices: [{ text: 'Java 25', votes: null }, { text: 'Java 21', votes: null }],
          total: null, myChoice: null, closed: false, endsAt: '2027-01-10T10:00:00'
        };
        await route.fulfill({ json: pollPost });
      } else {
        await route.continue();
      }
    });

    await page.goto('/network/communities/java-lyon');
    await page.waitForLoadState('networkidle');

    // 1. Pin then unpin post
    await page.locator('[data-community-pin-post="101"]').click();
    await expect.poll(() => pinPutCalled).toBe(true);
    await expect(page.locator('[data-community-pinned]')).toBeVisible();

    await page.locator('[data-community-pin-post="101"]').click();
    await expect.poll(() => pinDeleteCalled).toBe(true);
    await expect(page.locator('[data-community-pinned]')).toHaveCount(0);

    // 2. Refresh link preview
    await expect(page.locator('[data-post-preview]')).toContainText('Old Spring Post');
    await page.locator('[data-preview-refresh]').click();
    await expect.poll(() => previewRefreshed).toBe(true);
    await expect(page.locator('[data-post-preview]')).toContainText('Refreshed Spring Boot 4 Notes');

    // 3. Retract poll vote
    await expect(page.locator('[data-poll-retract]')).toBeVisible();
    await page.locator('[data-poll-retract]').click();
    await expect.poll(() => pollRetracted).toBe(true);
    await expect(page.locator('[data-poll-vote="0"]')).toBeVisible();
  });

  test('Profile Network tab manages sent invitations (list/resend/cancel) and Project Journal edits notes inline', async ({ page }) => {
    await mockWorkspaceSession(page, 'en');
    await mockWorkspaceData(page, 'en');

    const meCard = {
      handle: 'workspace', firstName: 'Workspace', lastName: 'Test', avatar: null, headline: 'Java Architect',
      stack: ['Java'], city: 'Lyon', remote: true, availability: 'AVAILABLE', availabilityDate: null, languages: ['French'], verified: true
    };
    await page.route('**/api/users/capabilities', route => route.fulfill({ json: { admin: false, features: { SOCIAL_NETWORK: true } } }));
    await page.route('**/api/network/membership', route => route.fulfill({
      json: { joined: true, handle: 'workspace', fields: { photo: true, headline: true, stack: true, location: true, availability: true, languages: true, remote: true },
        availability: { mode: 'AUTO', date: null }, card: meCard, privateCard: false, esnSuggestions: false, contactSuggestions: true }
    }));
    await page.route('**/api/network/restrictions', route => route.fulfill({ json: { muted: [], blocked: [] } }));
    await page.route('**/api/network/membership/about', route => route.fulfill({ json: { about: '', showMissions: false } }));
    await page.route('**/api/network/messages/settings', route => route.fulfill({ json: { readReceipts: true, typing: true } }));
    await page.route('**/api/network/notifications/settings', route => route.fulfill({ json: { off: [], emailed: [] } }));

    let invitationResent = false;
    let invitationCancelled = false;
    const invitations: Record<string, unknown>[] = [
      { id: 71, contactId: 2, contactName: 'Alice Martin', companyName: 'Acme', invitedAt: '2026-12-01T09:00:00', resentAt: null, joinedAt: null, declined: false, canResend: true }
    ];
    await page.route('**/api/network/invitations', route => route.fulfill({ json: invitations }));
    await page.route('**/api/network/invitations/71/resend', async route => {
      invitationResent = true;
      invitations[0] = { ...invitations[0], resentAt: '2026-12-30T10:00:00', canResend: false };
      await route.fulfill({ json: invitations[0] });
    });
    await page.route('**/api/network/invitations/71', async route => {
      if (route.request().method() === 'DELETE') {
        invitationCancelled = true;
        invitations.length = 0;
        await route.fulfill({ status: 204, body: '' });
      } else {
        await route.continue();
      }
    });

    // 1. Sent invitations resend & cancel
    await page.goto('/profile');
    await page.waitForLoadState('networkidle');
    await page.getByRole('tab', { name: 'Network' }).click();
    await expect(page.locator('[data-sent-invitation="71"]')).toContainText('Alice Martin');
    await page.locator('[data-sent-invitation="71"] [data-invitation-resend]').click();
    await expect.poll(() => invitationResent).toBe(true);

    await page.locator('[data-sent-invitation="71"] [data-invitation-cancel]').click();
    const confirmDialog = page.getByRole('dialog');
    await expect(confirmDialog).toBeVisible();
    await confirmDialog.getByRole('button').last().click();
    await expect.poll(() => invitationCancelled).toBe(true);
    await expect(page.locator('[data-sent-invitation="71"]')).toHaveCount(0);

    // 2. Project Journal inline note edit
    let editedNotePayload: Record<string, unknown> | null = null;
    await page.route('**/api/projects/42/notes/5', async route => {
      if (route.request().method() === 'PUT') {
        editedNotePayload = route.request().postDataJSON() as Record<string, unknown>;
        await route.fulfill({ json: { id: 5, projectId: 42, content: editedNotePayload['content'], createdAt: '2026-10-21T09:30:00', version: 2 } });
      } else {
        await route.continue();
      }
    });

    await page.goto('/projects/42');
    await page.waitForLoadState('networkidle');
    await expect(page.locator('[data-journal-note="5"]')).toBeVisible();
    await page.locator('[data-journal-note="5"] [data-journal-note-edit]').click();
    await page.locator('#journal-note-edit-5').fill('Updated **screening** summary');
    await page.locator('[data-journal-note-save]').click();

    await expect.poll(() => editedNotePayload?.['content']).toBe('Updated **screening** summary');
    await expect(page.locator('[data-journal-note="5"]')).toContainText('Updated screening summary');
  });
});
